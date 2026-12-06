import uuid
from django.conf import settings
from django.db import models

class Device(models.Model):
    manager = models.ForeignKey(settings.AUTH_USER_MODEL, on_delete=models.PROTECT)
    label = models.CharField(max_length=100)
    token_digest = models.CharField(max_length=64, unique=True)

class AppRule(models.Model):
    device = models.ForeignKey(Device, on_delete=models.CASCADE)
    package = models.CharField(max_length=240)
    label = models.CharField(max_length=100)

    device_status = models.CharField(max_length=32, default="awaiting_sync")
    reported_at = models.DateTimeField(null=True)

    @property
    def status_label(self):
        return {
            "awaiting_sync": "Awaiting device sync",
            "install_blocked": "Device confirmed installation block",
            "use_blocked": "Installed app suspended; install blocking unavailable",
            "install_unsupported": "Device cannot enforce this installation block",
            "protected_app": "Essential or system app excluded",
            "temporary_access": "Temporary approval active at last sync",
            "failed": "Device could not apply policy",
        }.get(self.device_status, "Unknown")

    class Meta:
        constraints = [models.UniqueConstraint(fields=["device", "package"], name="unique_device_app")]

class AccessRequest(models.Model):
    id = models.UUIDField(primary_key=True, default=uuid.uuid4)
    rule = models.ForeignKey(AppRule, on_delete=models.PROTECT)
    client_id = models.UUIDField()
    reason = models.CharField(max_length=500)
    urgent = models.BooleanField(default=False)
    status = models.CharField(max_length=16, default="pending")
    requested = models.DateTimeField(auto_now_add=True)
    decided = models.DateTimeField(null=True)
    activated = models.DateTimeField(null=True)
    expires = models.DateTimeField(null=True)

    class Meta:
        constraints = [models.UniqueConstraint(fields=["rule", "client_id"], name="request_retry_key")]

class ManagerNotification(models.Model):
    request = models.OneToOneField(AccessRequest, on_delete=models.CASCADE)
    attempted = models.DateTimeField(null=True)
    sent = models.DateTimeField(null=True)
