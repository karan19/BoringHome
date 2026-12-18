package app.olauncher.data

import java.security.MessageDigest
import java.util.Locale

internal object MusicQuota {
    const val PACKAGE = "com.google.android.apps.youtube.music"
    const val LIMIT = 10
    const val VIDEOS = 5
    enum class Decision { REPLAY, ADD, BLOCK }

    fun decide(seen: Set<String>, id: String, locked: Boolean, limit: Int = LIMIT): Decision = when {
        locked -> Decision.BLOCK
        match(seen, id) != null -> Decision.REPLAY
        seen.size >= limit -> Decision.BLOCK
        else -> Decision.ADD
    }

    private val spaces = Regex("[\\s\\p{Z}]+")
    private fun String?.clean() = this.orEmpty().replace(spaces, " ").trim().lowercase(Locale.ROOT)
    private fun digest(day: Int, value: String) = MessageDigest.getInstance("SHA-256")
        .digest("$day|$value".toByteArray()).joinToString("") { "%02x".format(it) }

    // The player may populate fields in separate callbacks or change a queue ID on replay.
    // Keep only daily digests. Never use an empty field as a match.
    fun fingerprint(day: Int, title: String?, artist: String?, mediaId: String?, duration: Long = 0): String? {
        val name = title.clean()
        val performer = artist.clean().removeSuffix(" - topic")
        val media = mediaId.orEmpty().trim().takeUnless { it in setOf("0", "-1", "unknown") }.orEmpty()
        if (name.isEmpty() && media.isEmpty()) return null
        fun hash(value: String) = if (value.isEmpty()) "" else digest(day, value)
        val timed = if (name.isNotEmpty() && duration > 0) digest(day, "$name|${duration / 1000}") else ""
        return listOf(hash(name), hash(performer), hash(media), timed).joinToString(":")
    }

    fun match(seen: Set<String>, id: String): String? {
        val next = id.split(':')
        if (next.size != 4) return seen.firstOrNull { it == id }
        return seen.firstOrNull { prior ->
            val old = prior.split(':')
            if (old.size != 4) return@firstOrNull false
            fun same(i: Int) = next[i].isNotEmpty() && next[i] == old[i]
            same(2) || same(3) || (same(0) && (same(1) || old[1].isEmpty() || next[1].isEmpty()))
        }
    }

    fun enrich(previous: String, current: String): String {
        val old = previous.split(':')
        val next = current.split(':')
        return old.mapIndexed { index, value -> value.ifEmpty { next[index] } }.joinToString(":")
    }
}

internal class StableSong {
    private var candidate: String? = null
    private var since = 0L
    fun ready(id: String?, now: Long): Boolean {
        if (id != candidate) {
            candidate = id
            since = now
        }
        return id != null && now - since >= 1500L
    }
}
