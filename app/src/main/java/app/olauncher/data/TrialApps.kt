package app.olauncher.data

/** Personal home-screen defaults. These do not grant, deny, or monitor app access. */
object TrialApps {
    const val ESSENTIAL_SLOTS = 9
    const val NEXUS_NOTE = "com.nexusnote.mobile"
    const val WHATSAPP = "com.whatsapp"
    val essentials = setOf(NEXUS_NOTE, WHATSAPP)

    private val toolDefaults = setOf(
        "com.sec.android.app.camera", "com.android.camera2", "com.google.android.GoogleCamera",
        "com.sec.android.app.clockpackage", "com.google.android.deskclock", "com.android.deskclock",
        "com.azure.authenticator", "com.google.android.apps.authenticator2", "com.android.vending",
    )

    fun initialTools(installed: Set<String>): Set<String> = toolDefaults.intersect(installed)

    fun availableTools(selected: Set<String>, installed: Set<String>, phone: String?): Set<String> =
        selected.intersect(installed) - essentials - setOfNotNull(phone)
}
