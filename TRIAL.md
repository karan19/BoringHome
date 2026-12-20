# Boring Home — personal trial

This is a modified Olauncher fork based on upstream commit `480d897`, on local branch `boring-phone`. Original copyright notices and the GPL-3.0 license are retained. Modified files are recorded by Git; this document describes the purpose of the changes.

## Current employee launcher

Home has eight configurable Essentials slots. Hold an app until the row turns white, drag it up or down within its section, and release to save. Hold and release without moving to change or clear a slot. Boring Home stays pinned in Other apps. Other apps sits at the bottom and expands into Boring Home and four secondary slots. Empty slots display a plus. Swipe left to view NexusNote Counters and the launcher widgets, then swipe right to return. The Boring Home panel shows today’s unlocks and unlocked screen time. The plus beside Time goal opens the installed app picker. Tap an app row to edit its daily target.

With Usage Access, the launcher automatically counts confirmed minutes when the phone is locked and its screen is off. Focus lives on the lock screen. Each locked, screen-off minute fills one square. The newest square shows its minute and the final square marks 120. Waking the display preserves progress until the next unlock resets it. Choose Focus lock screen wallpaper in Boring Home and apply it to the lock screen in the system picker. Samsung controls its clock, shortcuts and unlock gestures. Under Other apps → Boring Home, pause away tracking or resume with a fresh session. The launcher reads Android's recorded events when it is opened. This feature schedules no background service, polling job or wake-up alarm.

On the Android 16 emulator, NexusNote selection and its three-hour daily target survived a launcher restart. Both swipe directions worked. A screen wake followed by one actual unlock added one unlock. A timed ten-minute NexusNote session advanced its goal by ten minutes. The morning, office, and evening schedule can be configured under Controls; a selected schedule applies when launching through Boring Home.

The manager inbox is a separate service. The device exchanges requests and decisions with it using a unique credential; app time and note contents stay on the phone. A licensed Galaxy build has an additional Samsung-specific integration for per-package installation policy. The standard emulator verifies use restrictions for installed apps. Passing an installed-app test does not verify Samsung store installation policy. See [manager setup and enrollment](approvals/README.md).

## Verified on December 5, 2026

The Galaxy S25+ accepted the regular trial update (version code 118) and opened the new Home screen. Both essential app packages and the previously saved NexusNote Counters widget binding were present. At installation, Samsung One UI Home held the Home role. The device had no device owner.

On Android 16, a session migrated with 11 squares, retained its exact earned time through WhatsApp use, added a square after another locked minute, and kept 12 squares across a launcher restart. The two-hour completion boundary also passed in the accounting tests. The Galaxy web preview passed simulated start, pause, full-grid and restart checks.

The emulator's At a Glance widget completed Android binding and provider configuration, displayed date and weather, survived a launcher restart, and could be removed. During a configured evening window, WhatsApp opened immediately. Clock stayed closed after cancellation and required the 30-second wait, a purpose and the evening confirmation before opening.

On the fully managed emulator, the manager's denial kept an installed test app suspended. Approval allowed it to open. It was suspended again after the lease expired without a connection to the manager. Android refused to uninstall the managed launcher. Offline recovery rejected a wrong manager code and a wrong time answer. Correct recovery restored the managed app, released ownership, and allowed launcher removal. A local HTTPS test exercised manager sign-in, secure cookies, device requests and activation against the production web server. Samsung installation policy and external email delivery still require verification.

## Earlier trial experience


- Fixed text-only home screen: NexusNote, WhatsApp, Phone, Tools, and Controls.
- Trial 2 can embed NexusNote's existing Counters widget below NexusNote. Choose **Add NexusNote counters** and approve Android's widget-binding prompt. Counter display, increment/decrement actions, and account sync are provided by NexusNote itself. Boring Home does not create a second counter database or access NexusNote credentials.
- **Controls → Remove counters widget** deletes only this launcher widget instance, preserving the actual counters. The host ID and bound widget ID persist across launcher restarts; cancelled additions release their allocated IDs.
- NexusNote and WhatsApp open directly. If missing, a clearly labeled setup action offers to open their Google Play listing; installation never happens automatically.
- Tools starts with installed camera, clock, authenticator, and Google Play packages. Choose tools persists an explicit selection, including an empty list.
- All apps remains available under Tools during the trial. Search never automatically launches a result or opens the keyboard.
- Controls provides Android's home chooser, a switch-back route, phone settings, optional notification settings, and attribution.
- Returning from an app or pressing Home returns to Essentials. No wallpaper changes, review requests, sharing prompts, badges, usage counters, or promotional prompts are presented.
- The status bar is hidden on the home surface, with normal transient system-bar access by swiping. This does not silence notifications or change system notification settings. Trial copy is English-only.

This trial does not suspend apps, restrict installations or deletion, configure device management, alter notifications, throttle traffic, request usage access, or register an accessibility service. No internet permission is requested. Android's widget-binding permission is declared and requested through its normal confirmation UI. App networking continues to work independently of the launcher. Only personal-profile launcher activities are listed in this first trial; work profiles, Private Space, pinned shortcuts, and upstream appearance settings are not exposed.

The foreground UI is a new `TrialHomeFragment` within Olauncher's existing activity and navigation setup. Upstream home/settings/drawer sources remain for reference but are not destinations from the trial UI. The application ID is `app.boring.olauncher` (`.debug` for a debug build), so it installs beside upstream Olauncher and the earlier standalone Boring prototype. The visible name is **Boring Home**.

## Build and check

Requires JDK 17, SDK platform 36, and the Gradle wrapper. Put `sdk.dir=...` in ignored `local.properties`, then run:

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug
```

On this Mac, SDK dependencies and build outputs use `/Volumes/NexusNoteAndroid/boring-olauncher` to preserve space on the main disk. An external Gradle init script redirects build directories; no machine-specific build paths are committed. The SDK is `/Volumes/NexusNoteAndroid/sdk`.

Validation: `assembleDebug`, all 14 unit tests, and `lintDebug` passed. `app/lint-baseline.xml` records 20 pre-existing API-level/translation errors from byte-identical upstream files; it does not suppress new trial errors. Existing upstream warnings remain. New home/tool classification tests cover missing apps, excluded essentials, a missing dialer, removed packages, and explicit empty selections.

Android 16 emulator smoke checks passed for empty tool selection, persistence, restoring tools, full app access, explicit search without auto-launch, returning Home, default-home status, the missing-app setup dialog, and opening Android's actual home chooser with another launcher available. Samsung installation and default-home selection were verified through ADB. The phone's lock screen prevented completing the same visual checks there; normal NexusNote use and WhatsApp delivery/calls still need a hands-on trial.

Trial 2 validation: build, 14 unit tests, and lint passed with the same upstream baseline. Eight widget-host checks passed using the real NexusNote APK on an isolated signed-out Android 16 emulator: cancellation, pending-ID cleanup, rendering, saving the bound ID, restart persistence, removal UI, clearing the bound ID, and removing the view. On the Samsung, the user approved binding and the real two-row Counters widget was visually verified below NexusNote, including paging and increment/decrement controls. No counter values were adjusted during verification. Account synchronization remains NexusNote's responsibility; this change does not add automatic points, streaks, or usage tracking.

## Trial on the Samsung

The previous Home app observed before installation was upstream `app.olauncher/.MainActivity`. The trial has been installed as `app.boring.olauncher.debug` and selected as the Samsung's default Home app. Use **Controls → Switch home screen** to return to Olauncher or One UI Home. No reset or admin enrollment was performed; the phone reports no device owner. WhatsApp was not installed during setup; NexusNote was installed.

Before stronger restrictions, verify NexusNote opens and returns Home correctly; install/setup WhatsApp if desired; check delivery, calls, sync, and attachments through normal use; try Tools selection and search; and confirm the switch-back route. This launcher does not inspect message or note contents.

## Trial 3 — forest focus barrier (superseded by Trial 4)

**Start focus** offers 25, 45, or 60 minutes, with 25 selected initially. While active, a still forest occupies the home screen. The screen shows a finish time, NexusNote, WhatsApp, Phone, and an **End focus session** action. Tools, All apps, Controls, and the Counters widget are hidden behind the session. Missing essential apps cannot open Google Play during focus. Ending early requires confirmation and preserves all previously earned trees.

Finishing a session adds one tree, reconciled on returning Home or otherwise interacting with the launcher. The completed forest is shown with one acknowledgement. There is no live growth, numerical score, countdown, alarm, completion notification, or polling loop. The underlying session uses elapsed time so changing the wall clock cannot complete it early; a reboot cancels an unfinished session without awarding a tree. State and the existing forest survive launcher process restarts.

This is a home-screen barrier and a session-completion game, not usage enforcement. Essential-app use continues the session. The launcher does not measure actual locked time, inspect app contents, or prevent access through recents, notifications, or Android settings. No new usage-access or admin permission is requested. The NexusNote widget is preserved and returns on the regular home screen after focus. Forest progress is separate from NexusNote counters.

Trial 3 verification: all 20 unit tests passed, including early/at-boundary completion, exactly-once awards, early stopping, reboot/clock rollback, and essential-app session continuity. Sixteen Android 16 emulator checks passed for the default duration, static barrier, essential shortcuts, hidden other routes and widget, missing-app setup guard, restart persistence, early-end confirmation, and completion/acknowledgement. Expiry was simulated in the isolated emulator's own preferences to exercise the completion UI; no 25-minute real-world phone-away test is claimed. Android lint passed using the existing upstream baseline.

The forest trial is installed on the Samsung. It remains the default Home app, the existing Counters widget binding was preserved, and the phone still reports no device owner. No session was started automatically. To try it, press Home, choose **Start focus**, select a duration, and choose **Begin**.


## Trial 4 — confirmed phone-away growth

This replaces Trial 3's elapsed timer. A tree requires a total of 25, 45, or 60 minutes with **both the keyguard shown and the display non-interactive**. Using any app pauses progress, including NexusNote, WhatsApp, and calls with an interactive screen. Previously confirmed progress resumes on the next eligible interval. Physical placement is not measured; background audio or calls with the phone locked and inactive are not separately excluded.

The foreground screen says **Growth is paused** and asks you to lock the phone and let its screen go inactive. It shows a still forest, essential shortcuts, and an early-end action; there is no finish clock or live countdown. Completed trees are reconciled when returning Home. NexusNote, WhatsApp, and Phone remain available, and the existing Counters widget binding is preserved for regular Home. WhatsApp still requires installation if absent.

Android Usage Access is required, granted by the user in Android Settings. Before granting access, Start focus explains the permission and opens its system setting rather than starting an untracked session. The reader requests only screen, keyguard, and device startup/shutdown events on Android 15 and later. On Android 9–14 it filters the returned stream immediately; no app names, message contents, or note contents are retained or transmitted. Only numeric progress and screen/lock state are persisted locally. Android versions before 9 retain ordinary launcher functionality without phone-away tracking.

Accounting uses closed event intervals, never extrapolating an open inactive interval. It replays history after process restarts and waits briefly after returning Home for screen events to settle. Permission loss, unavailable history, reboot, detected wall-clock changes, inconsistent event history, or a gap over 24 hours preserve confirmed progress and discard unverified time. Such gaps cannot award free trees, but may undercount time away. A running Trial 3 timer ends during migration without awarding another tree; existing completed trees remain.

Validation: debug build, all 25 JVM tests, and Android lint passed with the existing upstream baseline. Eleven accounting tests cover locked/inactive intersection, active-use pauses, resume, duplicate replay, unknown states, exactly-once rewards, early ending, permission gaps, reboot, clock changes, long gaps, and invalid event history. Android 16 emulator testing confirmed the permission explanation, a normal 25-minute target, paused foreground UI, and zero credit when the lock screen was disabled. With the lock screen enabled, a 10-second inactive interval credited 9,557 ms, subsequent active use left that unchanged, and another 7-second inactive interval raised it to 16,050 ms. These are real screen/keyguard events; differences reflect lock activation time. No full 25-minute physical phone-away test is claimed.

The isolated emulator also completed a tree from a real locked/inactive interval after the launcher process was force-stopped, and reopening Home awarded exactly one tree. Only the emulator target was temporarily shortened to exercise this boundary; the shipped duration choices remain 25/45/60 minutes.

Deployment status: the Samsung disconnected from ADB before the Trial 4 install. Trial 4 is built and ready; installation, the user's Usage Access grant, and real Samsung lock timing remain pending. No Samsung focus progress or NexusNote counter values were changed during Trial 4 verification.

Essential-route checks confirmed NexusNote opens during focus (its first cold startup exceeded the initial two-second assertion; a four-second recheck confirmed the actual MainActivity), and Phone opens the dialer. Missing WhatsApp cannot open a store from focus. Revoking Usage Access paused tracking, an inactive interval without access earned nothing, and restoring access retained confirmed progress. Installed WhatsApp behavior and real call/message delivery still require the handset trial.
