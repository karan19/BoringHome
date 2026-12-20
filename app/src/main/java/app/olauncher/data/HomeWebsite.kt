package app.olauncher.data

import java.net.URI

/** One grid value, never a package name or an exemption for the browser. */
internal class HomeWebsite private constructor(val title: String, val url: String, val chromeOnly: Boolean) {
    fun encode() = (if (chromeOnly) BROWSER else PREFIX) + "$title\n$url"

    companion object {
        const val CHROME = "com.android.chrome"
        private const val BROWSER = "web-chrome:"
        private const val PREFIX = "web:"

        fun create(name: String, address: String, chromeOnly: Boolean = false): HomeWebsite? {
            val input = address.trim()
            if (input.isEmpty() || input.length > 4096 || input.startsWith("//")) return null
            val uri = runCatching { URI(if ("://" in input) input else "https://$input") }.getOrNull() ?: return null
            val host = uri.host ?: return null
            if (uri.scheme.lowercase() !in setOf("http","https") || uri.rawUserInfo != null ||
                uri.port !in -1..65535 || uri.port == 0 || uri.rawAuthority.endsWith(':')) return null
            val title = name.trim().ifEmpty { host }
            if (title.length > 255 || title.any { it.isISOControl() }) return null
            return HomeWebsite(title, uri.scheme.lowercase() + ":" + uri.toASCIIString().substringAfter(':'), chromeOnly)
        }

        fun decode(value: String?): HomeWebsite? {
            if (value == null || (!value.startsWith(PREFIX) && !value.startsWith(BROWSER)) || '\n' !in value) return null
            return create(value.substringAfter(':').substringBefore('\n'), value.substringAfter('\n'), value.startsWith(BROWSER))
        }
    }
}
