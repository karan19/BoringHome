import hashlib
import json
import secrets
import uuid
from datetime import timedelta
from django.contrib.auth import get_user_model
from django.test import Client, TestCase
from django.utils import timezone
from .models import AccessRequest, AppRule, Device

class ApprovalJourney(TestCase):
    def setUp(self):
        self.manager = get_user_model().objects.create_user("manager", password="test-only")
        other = get_user_model().objects.create_user("other", password="test-only")
        self.token = secrets.token_urlsafe(32)
        self.device = Device.objects.create(label="Test phone", manager=self.manager,
            token_digest=hashlib.sha256(self.token.encode()).hexdigest())
        self.rule = AppRule.objects.create(device=self.device, package="example.tasks", label="Tasks")
        self.phone = Client(headers={"authorization": "Bearer " + self.token}, enforce_csrf_checks=True)
        self.manager_client = Client(enforce_csrf_checks=True)
        self.manager_client.force_login(self.manager)
        self.other = Client()
        self.other.force_login(other)

    def submit(self, client_id=None):
        return self.phone.post("/device/requests/", {"client_id": str(client_id or uuid.uuid4()),
            "package": self.rule.package, "reason": "Finish a customer task", "urgent": True},
            content_type="application/json")

    def decide(self, pk, decision):
        response = self.manager_client.get("/")
        self.assertContains(response, self.rule.label)
        token = self.manager_client.cookies["csrftoken"].value
        return self.manager_client.post(f"/requests/{pk}/decision/", {"decision": decision,
            "csrfmiddlewaretoken": token})

    def test_approve_activate_and_expire_once(self):
        key = uuid.uuid4()
        reply = self.submit(key)
        self.assertEqual(reply.status_code, 201)
        pk = reply.json()["id"]
        self.assertEqual(self.submit(key).json()["id"], pk)
        self.assertEqual(self.submit(key).status_code, 200)
        self.assertNotContains(self.other.get("/"), self.rule.label)
        self.assertEqual(self.other.post(f"/requests/{pk}/decision/", {"decision":"approved"}).status_code, 404)
        self.assertEqual(self.manager_client.post(f"/requests/{pk}/decision/", {"decision":"approved"}).status_code, 403)
        activation = f"/device/requests/{pk}/activate/"
        self.assertEqual(self.phone.post(activation).json()["status"], "pending")
        self.assertEqual(self.decide(pk, "approved").status_code, 302)
        self.assertEqual(self.phone.post(activation).json()["remaining_seconds"], 900)
        end = AccessRequest.objects.get(pk=pk).expires
        self.phone.post(activation)
        self.assertEqual(AccessRequest.objects.get(pk=pk).expires, end)
        AccessRequest.objects.filter(pk=pk).update(expires=timezone.now()-timedelta(seconds=1))
        self.assertEqual(self.phone.post(activation).json()["status"], "expired")

    def test_deny_is_terminal_and_stale_approvals_do_not_activate(self):
        pk = self.submit().json()["id"]
        self.decide(pk,"denied")
        self.decide(pk,"approved")
        self.assertEqual(self.phone.post(f"/device/requests/{pk}/activate/").json()["status"],"denied")
        pk = self.submit().json()["id"]
        self.decide(pk,"approved")
        AccessRequest.objects.filter(pk=pk).update(decided=timezone.now()-timedelta(hours=2))
        self.assertEqual(self.phone.post(f"/device/requests/{pk}/activate/").json()["status"],"expired")

    def test_device_scope_and_web_login(self):
        self.assertEqual(Client().get("/").status_code,302)
        self.assertEqual(Client().get("/device/rules/").status_code,401)
        self.assertEqual(self.other.get("/device/rules/").status_code,401)
        key = secrets.token_urlsafe(32)
        Device.objects.create(label="Second phone",manager=self.manager,
            token_digest=hashlib.sha256(key.encode()).hexdigest())
        other_phone = Client(headers={"authorization":"Bearer "+key})
        pk = self.submit().json()["id"]
        self.assertEqual(other_phone.get(f"/device/requests/{pk}/").status_code,404)
        self.assertEqual(other_phone.post(f"/device/requests/{pk}/activate/").status_code,404)

    def test_inbox_email_routes_only_to_device_manager_and_retries_are_deduplicated(self):
        from django.core import mail
        from django.core.management import call_command
        from .models import ManagerNotification
        self.manager.email = "manager@example.invalid"
        self.manager.save()
        key = uuid.uuid4()
        self.submit(key)
        self.submit(key)
        self.assertEqual(ManagerNotification.objects.count(), 1)
        with self.settings(EMAIL_BACKEND="django.core.mail.backends.locmem.EmailBackend",
                           DEFAULT_FROM_EMAIL="launcher@example.invalid", MANAGER_INBOX_URL="https://example.invalid/"):
            call_command("notify_managers")
            call_command("notify_managers")
            self.assertEqual(len(mail.outbox), 1)
            self.assertEqual(mail.outbox[0].to, [self.manager.email])
            self.assertIn("https://example.invalid/",mail.outbox[0].body)
            self.assertNotIn("Finish a customer task",mail.outbox[0].body)

    def test_only_assigned_manager_can_configure_device_rules(self):
        data = {"device": self.device.pk, "label":"Work tickets","package":"example.work.tickets"}
        self.other.post("/apps/",data)
        self.assertFalse(AppRule.objects.filter(package=data["package"]).exists())
        me = Client()
        me.force_login(self.manager)
        self.assertEqual(me.post("/apps/",data).status_code,302)
        self.assertTrue(AppRule.objects.filter(device=self.device, package=data["package"]).exists())
        me.post("/apps/",dict(data,package="com.nexusnote.mobile"))
        self.assertFalse(AppRule.objects.filter(package="com.nexusnote.mobile").exists())

    def test_policy_receipts_are_scoped_and_show_actual_enforcement(self):
        response = self.phone.post("/device/policy-report/", {"reports": {self.rule.package:"use_blocked"}},
                                   content_type="application/json")
        self.assertEqual(response.status_code, 200)
        self.rule.refresh_from_db()
        self.assertEqual(self.rule.device_status,"use_blocked")
        self.assertContains(self.manager_client.get("/apps/"),"install blocking unavailable")
        self.assertEqual(self.phone.post("/device/policy-report/", {"reports": {self.rule.package:"anything"}},
                                        content_type="application/json").status_code,400)

    def test_provisioning_links_the_exact_apk_without_exposing_manager_recovery_code(self):
        import base64
        import tempfile
        from pathlib import Path
        from django.core.management import call_command
        from io import StringIO
        with tempfile.TemporaryDirectory() as path:
            root = Path(path)
            payload = root / "payload.json"
            device_file, recovery_file = root / "device.json", root / "manager.key"
            call_command("enroll_device", manager=self.manager.username, device="QR test",
                credential_file=str(device_file), recovery_file=str(recovery_file),
                app=["example.tasks=Tasks"], stdout=StringIO())
            apk = root / "fixture.apk"
            apk.write_bytes(b"synthetic checksum fixture")
            call_command("write_provisioning", credential_file=str(device_file), apk=str(apk),
                apk_url="https://cdn.example.invalid/home.apk", manager_origin="https://manager.example.invalid",
                output=str(payload), stdout=StringIO())
            data = json.loads(payload.read_text())
            prefix = "android.app.extra.PROVISIONING_"
            checksum = base64.urlsafe_b64encode(hashlib.sha256(apk.read_bytes()).digest()).decode().rstrip("=")
            self.assertEqual(data[prefix+"DEVICE_ADMIN_PACKAGE_CHECKSUM"], checksum)
            code = recovery_file.read_text().strip()
            self.assertNotIn(code, payload.read_text())
            self.assertEqual(data[prefix+"ADMIN_EXTRAS_BUNDLE"]["recovery_digest"],hashlib.sha256(code.encode()).hexdigest())
            self.assertEqual(payload.stat().st_mode & 0o777, 0o600)
