package app.olauncher.management

import android.content.Context

/** AOSP device owners can suspend an installed package. They have no per-package install veto. */
internal class InstallPolicy(@Suppress("UNUSED_PARAMETER") context: Context) {
    val available = false
    fun configureLicense(@Suppress("UNUSED_PARAMETER") key: String) = Unit
    fun setAllowed(@Suppress("UNUSED_PARAMETER") pkg: String, @Suppress("UNUSED_PARAMETER") allowed: Boolean) = false
}
