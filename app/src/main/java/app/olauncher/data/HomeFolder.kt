package app.olauncher.data

/** Single apps retain their original package value. A folder moves as one preference. */
internal data class HomeFolder(val packages: List<String>, val customName: String = "") {
    init {
        require(packages.size in 2..MAX && packages.distinct() == packages)
        require(packages.all { it.isNotBlank() && ',' !in it && ':' !in it })
    }
    val title: String get() = customName.ifBlank {
        val categories = packages.mapNotNull { pkg ->
            val parts = pkg.lowercase().split('.')
            groups.entries.firstOrNull { (_, words) -> words.any { word -> word in parts } }?.key
        }
        categories.groupingBy { it }.eachCount().maxByOrNull { it.value }
            ?.takeIf { it.value >= 2 }?.key ?: "Apps"
    }
    fun encode() = "folder:" + packages.joinToString(",") + ":" + customName
    fun exchange(pkg: String, replacement: String): HomeFolder? {
        if (pkg !in packages || replacement in packages || members(replacement).size != 1) return null
        return copy(packages = packages.map { if (it == pkg) replacement else it })
    }

    fun without(pkg: String): String {
        val rest = packages - pkg
        return rest.singleOrNull() ?: copy(packages = rest).encode()
    }

    companion object {
        const val MAX = 9
        private val groups = mapOf(
            "Travel" to setOf("uber","ubercab","lyft","maps","waze","lime","limebike","neutron","transit"),
            "Communication" to setOf("whatsapp","dialer","messaging","telegram","signal","contacts","gm","phone"),
            "Work" to setOf("nexusnote","openai","chrome","notion","docs","slack","office","onenote","evernote"),
            "Finance" to setOf("paypal","chase","wallet","walletnfcrel","venmo","bank","cash","robinhood"),
            "Health & fitness" to setOf("shealth","fitbit","health","strava","fitness","garmin"),
            "Music" to setOf("spotify","music","tidal","soundcloud","pandora"),
            "Photos" to setOf("camera","camera2","gallery3d","photos","googlecamera"),
            "Utilities" to setOf("settings","calculator","popupcalculator","clockpackage","deskclock","calendar","weather")
        )
        fun decode(raw: String?): HomeFolder? {
            if (raw == null || !raw.startsWith("folder:")) return null
            val body = raw.removePrefix("folder:")
            return runCatching { HomeFolder(body.substringBefore(':').split(','), body.substringAfter(':', "")) }.getOrNull()
        }

        fun members(raw: String?): List<String> = decode(raw)?.packages
            ?: listOfNotNull(raw?.takeUnless { it.startsWith("folder:") || it.isBlank() })

        fun essentialPackages(get: (String) -> String?) =
            (0 until TrialApps.ESSENTIAL_SLOTS).flatMap { members(get("slot_essential_$it")) }.toSet()

        fun combine(target: String, pkg: String): HomeFolder? {
            val current = members(target)
            if (current.isEmpty() || current.size >= MAX || pkg in current || members(pkg).size != 1) return null
            return HomeFolder(current + pkg, decode(target)?.customName.orEmpty())
        }
    }
}
