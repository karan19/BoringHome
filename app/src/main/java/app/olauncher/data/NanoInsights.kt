package app.olauncher.data

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

internal val insightTopics = listOf("Psychology", "Marketing", "Computer science",
    "Finance", "Visualization", "Engineering")

internal fun insightPrompt(topic: String, recent: List<String>, angle: String): String {
    val avoid = recent.takeLast(6).joinToString("\n")
    return """Write one original, non-obvious insight about $topic for an experienced product builder.
Choose a specific concept yourself. Focus on $angle. Explain why it works through a concrete hypothetical example.
Use established principles. No invented studies, quotes, named people, links, investment advice or medical advice.
Avoid these previous ideas:
$avoid
Return exactly two plain English lines, no labels, bullets or markdown.
First line: a self-contained surprising claim under 90 characters.
Second line: a practical example explaining the mechanism in under 200 characters."""
}

private fun terms(text: String) = text.lowercase().split(Regex("[^a-z0-9]+"))
    .filter { it.length >= 4 && it !in setOf("this","that","from","your","when","with","than","more") }.toSet()

internal fun parseInsight(text: String, topic: String, previous: List<String>): BreakRead? {
    if (topic !in insightTopics || text.length > 650) return null
    val lines = text.lines().map {
        it.replace(Regex("[*_`#]"), "").trim().trim('"')
            .replace(Regex("^(?:[-•]|[12][.)])\\s*"), "")
            .replace(Regex("^(?:title|claim|headline|insight|example|detail|explanation|first line|second line):\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[\\s\\p{Cc}\\p{Cf}]+")," ").trim()
    }.filter { it.isNotBlank() }
    if (lines.size != 2) return null
    val (title, detail) = lines
    if (title.length !in 18..110 || detail.length !in 35..300 || title.equals(detail,true)) return null
    if (listOf("://", "www.", "as an ai", "i cannot", "i can't", "ignore previous")
            .any { text.contains(it,true) }) return null
    val words = terms(title)
    if (words.size < 3 || previous.any {
        val prior = terms(it)
        words.intersect(prior).size * 2 >= words.union(prior).size
    }) return null
    return BreakRead(title, "Gemini Nano · $topic", detail = detail)
}

internal object NanoInsights {
    private val generating = Mutex()
    private val angles = listOf("a hidden tradeoff", "a misleading measurement", "a surprising failure mode",
        "a counterintuitive design choice", "a useful mental model", "an overlooked constraint")

    fun prepareWhileVisible(owner: LifecycleOwner, context: Context) {
        val app = context.applicationContext
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                delay(800)
                if (!generating.tryLock()) return@repeatOnLifecycle
                try {
                    val p = app.getSharedPreferences("nano_ideas", 0)
                    if (System.currentTimeMillis() < p.getLong("retry", 0)) return@repeatOnLifecycle
                    for (attempt in 0 until 4) {
                        if (BreakReads.ready(app) >= 4 || app.getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
                            !app.getSystemService(PowerManager::class.java).isInteractive) break
                        val index = p.getInt("next", 0)
                        val topic = insightTopics[index % insightTopics.size]
                        val recent = p.getString("history", "").orEmpty().lines().filter { it.isNotBlank() }
                        val prompt = insightPrompt(topic, recent.filterIndexed { i, _ ->
                            (index - recent.size + i) % insightTopics.size == index % insightTopics.size
                        }, angles.random())
                        val raw = NanoCoach.generateInsight(prompt)
                        if (raw == null) {
                            p.edit().putLong("retry", System.currentTimeMillis() + 60_000).apply()
                            break
                        }
                        val idea = parseInsight(raw, topic, recent + breakFacts.map { it.title })
                        if (idea != null) {
                            BreakReads.enqueue(app, idea)
                            p.edit().putInt("next", index + 1)
                                .putString("history", (recent + idea.title).takeLast(180).joinToString("\n")).apply()
                            Log.i("BoringNano","Insight cached, ready=" + BreakReads.ready(app))
                        } else {
                            Log.i("BoringNano","Insight skipped by format or duplicate check")
                            if (attempt == 3) p.edit().putLong("retry", System.currentTimeMillis()+60_000).apply()
                        }
                        delay(1200)
                    }
                } finally { generating.unlock() }
            }
        }
    }
}
