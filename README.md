# Boring Home

A minimalist Android launcher by [Karan Kanchetty](https://github.com/karan19). Boring Home is a fork of [Olauncher](https://github.com/tanujnotes/Olauncher), created by [Tanuj](https://github.com/tanujnotes) and the [Olauncher contributors](https://github.com/tanujnotes/Olauncher/graphs/contributors).

## Using the launcher

- **Essentials** has eight shortcuts. Tap a plus to choose an app. Hold an app until its row turns white, then drag up or down to rearrange it. Hold and release without moving to replace or clear it.
- **Other apps** expands at the bottom of Home. Boring Home settings stay pinned above four more reorderable shortcuts.
- **Widgets** are one left swipe away. See NexusNote Counters if available, daily unlocks, screen time and time remaining toward each app goal. Swipe right to return.
- **Focus** is an optional lock-screen wallpaper. Each locked, screen-off minute adds a square toward 120 minutes. Waking the display preserves progress. Unlocking starts a fresh session.

Usage Access enables usage and lock-event tracking. You can pause away tracking in Boring Home. Android handles the lock screen and PIN.

## Build and test

Use JDK 17 and Android SDK 36. Set `ANDROID_HOME` or configure the Android SDK in Android Studio. The minimum supported Android API level is 24.

```sh
./gradlew assembleDebug testDebugUnitTest
```

The debug APK is in `app/build/outputs/apk/debug/`. A regular install lets you try the launcher without device management. The debug and release packages are separate from the original Olauncher.

## Optional device management

Device-owner enrollment can protect the launcher from removal and suspend selected apps. Local administrators can edit the blocked list using their admin code. In locally managed mode, **Other apps → Boring Home → Clear all apps** closes eligible managed app screens and returns to Home. Recents stays disabled. The default dialer is excluded and background services can continue running. Android reports installs asynchronously, so a newly installed app can briefly open before suspension. Standard app suspension does not prevent downloads.

Test enrollment and recovery on a disposable emulator first. Keep the recovery code, signing keys and provisioning files private. The public build includes no personal enrollment data. The optional manager service and Samsung-specific integration are documented in the [management guide](approvals/README.md).

## Origin and license

Karan Kanchetty modified [Olauncher at 480d897](https://github.com/tanujnotes/Olauncher/commit/480d8973193f3e6d46144fcd57a809b69775aa83) on December 5, 2026. The changes include a new Home layout, drag-to-reorder, widget hosting, usage goals, the Focus wallpaper, schedules, managed navigation and app controls. The original Git history and copyright notices are preserved.

Boring Home is distributed under the [GNU General Public License version 3](LICENSE). Thank you to Tanuj and everyone who built Olauncher.
