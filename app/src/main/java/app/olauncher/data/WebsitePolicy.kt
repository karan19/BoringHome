package app.olauncher.data

import java.net.URI

internal object WebsitePolicy {
    enum class Navigation { VIEW, CHROME, DENY }

    private fun parse(url: String): URI? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        return uri.takeIf { it.scheme?.lowercase() in setOf("http","https") && it.host != null &&
            it.rawUserInfo == null && it.port in -1..65535 && it.port != 0 && !it.rawAuthority.endsWith(':') }
    }

    fun origin(url: String): String? {
        val uri = parse(url) ?: return null
        if (!uri.scheme.equals("https",true)) return null
        val port = if (uri.port == -1 || uri.port == 443) "" else ":${uri.port}"
        return "https://${uri.host.lowercase()}$port"
    }

    fun navigate(origin: String, url: String): Navigation = when {
        parse(url) == null -> Navigation.DENY
        origin(url) == origin -> Navigation.VIEW
        else -> Navigation.CHROME
    }

    // Discover icons only from the public root. Never resolve relative to the saved page.
    private val link = Regex("""<link\b[^>]{1,2048}>""",RegexOption.IGNORE_CASE)
    private val attr = Regex("""\s(rel|href)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""",RegexOption.IGNORE_CASE)
    fun iconUrls(origin: String, html: String): List<String> {
        val root = URI("$origin/")
        return link.findAll(html).mapNotNull { tag ->
            val attrs = attr.findAll(tag.value).associate { m ->
                m.groupValues[1].lowercase() to m.groupValues.drop(2).firstOrNull { it.isNotBlank() }
            }
            val rel = attrs["rel"]?.lowercase()?.split(Regex("\\s+")) ?: return@mapNotNull null
            if ("icon" !in rel && "apple-touch-icon" !in rel) return@mapNotNull null
            val path = attrs["href"]?.substringBefore('#')?.substringBefore('?') ?: return@mapNotNull null
            val uri = runCatching { root.resolve(path) }.getOrNull() ?: return@mapNotNull null
            uri.toASCIIString().takeIf { origin(it) == origin && !uri.path.isNullOrBlank() &&
                uri.path != "/" && !uri.path.endsWith(".svg", true) }
        }.distinct().take(3).toList()
    }

    enum class Backdrop { NONE, LIGHT, EMPTY }

    fun backdrop(pixels: IntArray): Backdrop {
        var visible = 0
        var bright = 0
        for (pixel in pixels) {
            val alpha = pixel ushr 24
            if (alpha < 32) continue
            visible++
            val luma = 21 * (pixel shr 16 and 255) + 72 * (pixel shr 8 and 255) + 7 * (pixel and 255)
            if (luma * alpha >= 100 * 100 * 255) bright++
        }
        return when {
            visible == 0 -> Backdrop.EMPTY
            visible < pixels.size && bright * 3 < visible -> Backdrop.LIGHT
            else -> Backdrop.NONE
        }
    }

    fun usagePackage(pkg: String?, activity: String?, home: String): String? =
        if (pkg == home && activity == "app.olauncher.ui.WebsiteActivity") HomeWebsite.CHROME else pkg
}
