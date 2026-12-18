package app.olauncher.data

import java.net.URI
import java.net.URLDecoder

internal object PlayStorePackage {
    val suggestions = mapOf(
        "com.google.android.apps.youtube.music" to "YouTube Music",
        "com.instagram.android" to "Instagram",
        "com.instagram.lite" to "Instagram Lite",
        "com.facebook.katana" to "Facebook",
        "com.reddit.frontpage" to "Reddit",
        "com.snapchat.android" to "Snapchat",
        "com.zhiliaoapp.musically" to "TikTok",
        "com.twitter.android" to "X (Twitter)",
    )
    private val packageName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

    fun parse(value: String): String? {
        val input = value.trim()
        if (packageName.matches(input)) return input
        val uri = try { URI(input) } catch (_: java.net.URISyntaxException) { return null }
        if (uri.scheme != "https" || uri.rawAuthority != "play.google.com" || uri.path != "/store/apps/details") return null
        val id = uri.rawQuery.orEmpty().split('&').singleOrNull { it.startsWith("id=") } ?: return null
        return URLDecoder.decode(id.removePrefix("id="), "UTF-8").takeIf(packageName::matches)
    }
}
