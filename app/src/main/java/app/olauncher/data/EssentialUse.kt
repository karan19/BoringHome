package app.olauncher.data

// Scoring only. This never changes suspension rules, app limits, or device management.
internal fun excludedFromScore(dialer: String?, additional: Set<String> = emptySet()): Set<String> =
    (setOfNotNull(
        HOME, OTHER, "com.android.systemui", "android", "com.sec.android.app.launcher",
        "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        dialer, "com.samsung.android.dialer", "com.samsung.android.incallui",
        "com.android.dialer", "com.android.incallui", "com.google.android.dialer",
        "com.sec.android.app.camera", "com.android.camera2", "com.google.android.GoogleCamera",
        TrialApps.WHATSAPP
    ) + additional) - entertainment
