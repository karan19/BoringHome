import base64
import hashlib
import json
import os
import re
from pathlib import Path
from urllib.parse import urlsplit
from django.core.management.base import BaseCommand, CommandError

class Command(BaseCommand):
    help = "Write a private Android fully managed setup payload for the exact signed APK."

    def add_arguments(self, parser):
        for name in ("apk", "apk-url", "output"):
            parser.add_argument("--" + name, required=True)
        credentials = parser.add_mutually_exclusive_group(required=True)
        credentials.add_argument("--credential-file")
        credentials.add_argument("--local-admin-code-file", help="Private file containing the local administrator code")
        parser.add_argument("--manager-origin")
        parser.add_argument("--knox-license-file")
        parser.add_argument("--debug-emulator", action="store_true")

    def handle(self, *args, **options):
        apk_url = urlsplit(options["apk_url"])
        if apk_url.scheme != "https" or not apk_url.hostname or apk_url.username or apk_url.password or apk_url.fragment:
            raise CommandError("Use an HTTPS APK URL without credentials or fragments.")
        if options["local_admin_code_file"]:
            if options["manager_origin"] or options["knox_license_file"]:
                raise CommandError("Local app-use rules do not use a manager service or a Knox license.")
            code = Path(options["local_admin_code_file"]).read_text().strip()
            if not code:
                raise CommandError("The administrator code file is empty.")
            extras = {"recovery_digest": hashlib.sha256(code.encode()).hexdigest()}
        else:
            origin = urlsplit(options["manager_origin"] or "")
            if (origin.scheme != "https" or not origin.hostname or origin.username or origin.password
                    or origin.fragment or origin.query or origin.path not in ("", "/")):
                raise CommandError("Use an HTTPS manager origin without credentials, path, or query.")
            credentials = json.loads(Path(options["credential_file"]).read_text())
            token = credentials.get("device_token", "")
            digest = credentials.get("recovery_digest", "")
            if not re.fullmatch(r"[A-Za-z0-9_-]{32,128}", token) or not re.fullmatch(r"[0-9a-f]{64}", digest):
                raise CommandError("Invalid enrollment credentials.")
            extras = {"manager_origin": origin.geturl().rstrip("/"), "device_token": token, "recovery_digest": digest}
        if options["knox_license_file"]:
            key = Path(options["knox_license_file"]).read_text().strip()
            if not key:
                raise CommandError("Knox license file is empty.")
            extras["knox_license"] = key
        pkg = "app.boring.olauncher.debug" if options["debug_emulator"] else "app.boring.olauncher"
        with open(options["apk"], "rb") as file:
            checksum = hashlib.file_digest(file, "sha256").digest()
        payload = {
            "android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME": pkg + "/app.olauncher.management.BoringDeviceAdmin",
            "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION": apk_url.geturl(),
            "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM": base64.urlsafe_b64encode(checksum).rstrip(b"=").decode(),
            "android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE": extras,
        }
        path = options["output"]
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        try:
            with os.fdopen(fd, "w") as output:
                json.dump(payload, output, separators=(",", ":"))
        except BaseException:
            os.unlink(path)
            raise
        self.stdout.write("Private provisioning payload created.")
