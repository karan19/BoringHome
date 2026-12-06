"""Exercise the production Django settings and Gunicorn over loopback with disposable credentials."""
import http.cookiejar
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import ssl
import subprocess
import sys
import tempfile
import time
from urllib.parse import urlencode
from urllib.request import build_opener, HTTPCookieProcessor, HTTPSHandler, Request
from urllib.error import URLError
from uuid import uuid4

SERVICE = Path(__file__).resolve().parents[1] / "approvals"


def exercise(root, origin, env):
    ca = ssl.create_default_context(cafile=str(root / "cert.pem"))
    cookies = http.cookiejar.CookieJar()
    manager = build_opener(HTTPSHandler(context=ca), HTTPCookieProcessor(cookies))
    device = build_opener(HTTPSHandler(context=ca))
    login = origin + "/login/"
    for _ in range(40):
        try:
            manager.open(login, timeout=2).close()
            break
        except URLError:
            time.sleep(.15)
    else:
        raise RuntimeError("Local HTTPS manager did not become ready")

    def form(path, fields):
        csrf = next(c.value for c in cookies if c.name == "csrftoken")
        data = urlencode(dict(fields, csrfmiddlewaretoken=csrf)).encode()
        request = Request(origin + path, data, {"Referer": login})
        with manager.open(request, timeout=5) as response:
            return response.read().decode()

    token = json.loads((root / "device.json").read_text())["device_token"]

    def api(path, body):
        headers = {"Authorization": "Bearer " + token, "Content-Type": "application/json"}
        req = Request(origin + path, json.dumps(body).encode(), headers)
        with device.open(req, timeout=5) as response:
            return json.load(response)

    receipt = api("/device/requests/", {"package": "example.tasks", "reason": "Test the manager inbox",
                                        "client_id": str(uuid4()), "urgent": True})
    assert receipt["status"] == "pending"
    inbox = form("/login/", {"username": "test-manager", "password": env["DJANGO_SUPERUSER_PASSWORD"]})
    assert "Test the manager inbox" in inbox and "Urgent" in inbox
    assert all(c.secure for c in cookies if c.name in ("sessionid", "csrftoken"))
    route = "/requests/" + receipt["id"] + "/decision/"
    assert route in inbox
    assert "Approved" in form(route, {"decision": "approved"})
    decision = api("/device/requests/" + receipt["id"] + "/activate/", {})
    assert decision["status"] == "approved" and decision["remaining_seconds"] == 900
    assert re.fullmatch(r"[a-zA-Z0-9_-]+", token)


def main():
    with tempfile.TemporaryDirectory() as name:
        root = Path(name)
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        origin = f"https://localhost:{port}"
        env = dict(os.environ, BORING_LOCAL_DEMO="0", BORING_TRUST_TLS_PROXY="0",
                   BORING_SERVER_SECRET=secrets.token_urlsafe(64), BORING_DATABASE=str(root / "qa.sqlite3"),
                   BORING_HOSTS="localhost", DJANGO_SUPERUSER_PASSWORD=secrets.token_urlsafe(32))
        def manage(*args):
            subprocess.run([sys.executable, "manage.py", *args], cwd=SERVICE, env=env,
                           check=True, stdout=subprocess.DEVNULL)
        manage("migrate", "--noinput")
        manage("createsuperuser", "--noinput", "--username", "test-manager", "--email", "qa@example.invalid")
        manage("enroll_device", "--manager", "test-manager", "--device", "Loopback",
               "--credential-file", str(root / "device.json"), "--app", "example.tasks=Tasks")
        subprocess.run([shutil.which("openssl") or "openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes",
                        "-keyout", "key.pem", "-out", "cert.pem", "-days", "1", "-subj", "/CN=localhost",
                        "-addext", "subjectAltName=DNS:localhost"], cwd=root, check=True, stderr=subprocess.DEVNULL)
        server = subprocess.Popen([sys.executable, "-m", "gunicorn", "--bind", f"127.0.0.1:{port}",
                                   "--keyfile", str(root / "key.pem"), "--certfile", str(root / "cert.pem"),
                                   "--workers", "1", "--threads", "4", "wsgi:application"], env=env, cwd=SERVICE,
                                  stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            exercise(root, origin, env)
        finally:
            server.terminate()
            server.wait(timeout=15)
        print("Local HTTPS passed: device request, manager sign-in, secure cookies, approval and timed activation.")


if __name__ == "__main__":
    main()
