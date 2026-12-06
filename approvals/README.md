# Boring Home manager inbox

The employee’s enrolled device sends an authenticated app request. Its assigned manager signs in on a separate device and chooses approval or denial. Approval can be activated within one hour and permits up to fifteen minutes from first activation. Retrying activation uses the original deadline. Android schedules expiry against elapsed time and checks boot identity. The server stores the request reason, urgency, device label, app, and decision. Daily usage and NexusNote counters stay on the phone.

## Local admin code

For a phone handed over with fixed app-use rules, create a provisioning payload with `write_provisioning --local-admin-code-file PRIVATE_CODE_FILE --apk SIGNED_APK --apk-url HTTPS_APK_URL --output PRIVATE_PAYLOAD`. Keep a long, randomly generated code on the administrator’s Mac. The payload includes the code’s SHA-256 digest. This enrollment works offline for policy edits after setup.

In **Boring Home → Blocked apps**, select an app and enter the code to apply each addition or removal. An absent app is recorded for suspension when installed. Android delivers the install event asynchronously, so an immediate launch can briefly succeed. The **Boring Home → About Boring Home → Manager recovery** action requires the same code and the displayed time question to release management and restore blocked apps.

## Hosting

The Compose bundle runs one HTTPS inbox and one notification worker on a Linux host, including an AWS instance with Docker Compose. A persistent database volume holds SQLite data. Point a DNS name at the host, enable HTTP/HTTPS on its firewall and retain the volumes across updates. Test restoration of database backups before production enrollment.

Create a private `.env` next to `compose.yaml` with:

- `BORING_HOST` and `BORING_HOSTS` set to the public DNS name.
- `BORING_INBOX_URL` set to its full HTTPS URL.
- `BORING_SERVER_SECRET` set to a unique cryptographically random secret.
- `BORING_SMTP_HOST`, `BORING_SMTP_PORT`, `BORING_SMTP_USER`, `BORING_SMTP_PASSWORD`, and `BORING_FROM_EMAIL` from the approved TLS mail service.

Start with `docker compose up --build -d`. Run `docker compose exec inbox python manage.py createsuperuser` to bootstrap a manager with a verified work mailbox. In the inbox, each manager can only review requests or configure apps for devices assigned to that account. The notification worker retries pending deliveries and omits the employee’s reason from the message.

## Enrollment materials

Use `manage.py enroll_device --manager NAME --device LABEL --app PACKAGE=LABEL --credential-file PRIVATE_PATH --recovery-file MANAGER_PRIVATE_PATH` in the server environment. Use secure mounted paths when running the command in Docker. It creates two new files with owner-only access. Supply the device token, recovery digest, and HTTPS manager origin as administrator provisioning extras. Keep the recovery code on a separate manager-controlled device. The server persists only the token digest. The launcher’s Manager recovery action requires the original recovery code and a time-arithmetic confirmation.

Production Galaxy enrollment, selective installation through the app stores, public HTTPS deployment, and external email delivery require separate verification. The development emulator connection uses a debug-only loopback exception.

## Galaxy package-install policy and setup

The standard Android build enforces protected Home and suspends eligible installed apps. Selective pre-install blocking on the Galaxy uses Samsung’s Knox application policy integration. Build with `-PknoxSdkJar=/absolute/path/to/knoxsdk.jar` using the official SDK supplied by the administrator. Provision the matching Knox Platform for Enterprise license. The Galaxy build uses Samsung’s package-installation disable/enable APIs and reads back effective installation permission. A missing license or unsupported device is reported as unavailable. This Samsung path requires a real Galaxy test with Google Play, Galaxy Store and an independent installer before rollout. [Samsung installation policy](https://docs.samsungknox.com/dev/knox-sdk/features/mdm-providers/app-management/app-installation/) · [Official SDK download instructions](https://docs.samsungknox.com/dev/knox-sdk/get-started/install-the-sdk/)

Use a release APK signed with the administrator’s retained signing key for physical enrollment. Host the exact APK at an authorized HTTPS location. Run `manage.py write_provisioning` with `--credential-file`, `--apk`, `--apk-url`, `--manager-origin`, `--output` and, for the Galaxy, `--knox-license-file`. The resulting private JSON contains the device credential. Encode it locally as a QR for Android setup. Keep the recovery code separate. Test release, restoration of managed apps, and launcher removal on a disposable managed device before physical enrollment.
