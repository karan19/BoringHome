from datetime import timedelta
from urllib.parse import urlsplit
from django.conf import settings
from django.core.mail import send_mail
from django.core.management.base import BaseCommand, CommandError
from django.db import transaction
from django.db.models import Q
from django.utils import timezone
from inbox.models import ManagerNotification

class Command(BaseCommand):
    help = "Deliver queued manager alerts. Schedule this command once per minute."

    def handle(self, *args, **options):
        address = urlsplit(settings.MANAGER_INBOX_URL)
        if address.scheme != "https" or not address.hostname or address.username or not settings.DEFAULT_FROM_EMAIL:
            raise CommandError("Configure an HTTPS manager inbox URL and sender first.")
        now = timezone.now()
        ready = ManagerNotification.objects.filter(sent=None, request__status="pending",
            request__rule__device__manager__is_active=True).exclude(request__rule__device__manager__email="")
        ready = ready.filter(Q(attempted=None) | Q(attempted__lt=now - timedelta(minutes=5)))
        failures = 0
        for pk in list(ready.order_by("-request__urgent", "pk").values_list("pk", flat=True)[:100]):
            with transaction.atomic():
                if ready.filter(pk=pk).update(attempted=now) != 1:
                    continue
            alert = ManagerNotification.objects.select_related("request__rule__device__manager").get(pk=pk)
            manager = alert.request.rule.device.manager
            try:
                count = send_mail("Urgent app request" if alert.request.urgent else "App request",
                    f"You have a device access request. Sign in to review it:\n\n{settings.MANAGER_INBOX_URL}",
                    settings.DEFAULT_FROM_EMAIL, [manager.email])
            except (OSError, ValueError):
                count = 0
            if count:
                ManagerNotification.objects.filter(pk=pk).update(sent=timezone.now())
            else:
                failures += 1
        if failures:
            raise CommandError(f"{failures} notifications await retry.")
