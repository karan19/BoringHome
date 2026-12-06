import hashlib
import json
import os
import re
import secrets
from django.contrib.auth import get_user_model
from django.core.management.base import BaseCommand, CommandError
from django.db import transaction
from inbox.models import AppRule, Device

class Command(BaseCommand):
    help = "Create a device credential file for administrator provisioning."

    def add_arguments(self, parser):
        parser.add_argument("--manager", required=True)
        parser.add_argument("--device", required=True)
        parser.add_argument("--credential-file", required=True)
        parser.add_argument("--recovery-file", help="Separate private file retained by the manager")
        parser.add_argument("--app", action="append", required=True, help="package=display name")

    def handle(self, *args, **options):
        manager = get_user_model().objects.filter(username=options["manager"], is_active=True).first()
        if manager is None:
            raise CommandError("Create the manager account first.")
        rules = {}
        for spec in options["app"]:
            pkg, _, label = spec.partition("=")
            if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+", pkg) or not label.strip():
                raise CommandError("Each app must have a package and display name.")
            rules[pkg] = label
        path = options["credential_file"]
        token = secrets.token_urlsafe(32)
        recovery_path = options.get("recovery_file") or path + ".manager-recovery"
        recovery = secrets.token_urlsafe(32)
        recovery_digest = hashlib.sha256(recovery.encode()).hexdigest()
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        recovery_written = False
        try:
            with os.fdopen(fd, "w") as file, transaction.atomic():
                device = Device.objects.create(manager=manager, label=options["device"],
                    token_digest=hashlib.sha256(token.encode()).hexdigest())
                for pkg, label in rules.items():
                    AppRule.objects.create(device=device, package=pkg, label=label)
                recovery_fd = os.open(recovery_path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                recovery_written = True
                with os.fdopen(recovery_fd, "w") as private_file:
                    private_file.write(recovery + "\n")
                    private_file.flush()
                    os.fsync(private_file.fileno())
                json.dump({"device_token": token, "recovery_digest": recovery_digest}, file)
                file.flush()
                os.fsync(file.fileno())
        except BaseException:
            os.unlink(path)
            if recovery_written:
                os.unlink(recovery_path)
            raise
        self.stdout.write("Device enrolled. The private provisioning file is ready.")
