package app.olauncher.data

import java.net.URI

internal object WebTarget {
    private fun https(url: String): URI? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        return uri.takeIf { it.scheme.equals("https",true) && it.host != null &&
            it.port in listOf(-1,443) && it.rawUserInfo == null }
    }

    fun matches(url: String, start: String): Boolean {
        val source = https(url) ?: return false
        val target = https(start) ?: return false
        if (!source.host.equals(target.host,true)) return false
        // Only a site's root tile may follow a manifest's custom start route.
        return source == target || (source.rawPath.orEmpty() in listOf("", "/") &&
            source.rawQuery == null && source.rawFragment == null)
    }

    fun trustedShell(pkg: String, installer: String?, host: String?) =
        pkg.startsWith("org.chromium.webapk.") &&
            installer in setOf(HomeWebsite.CHROME, "com.android.vending") &&
            host == HomeWebsite.CHROME
}
