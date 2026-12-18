package app.olauncher.data

import android.content.Context
import androidx.annotation.Keep
import androidx.work.*
import java.io.StringReader
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

internal fun parseNews(xml: String, source: String): List<BreakRead> {
    require(!xml.contains("<!DOCTYPE", true))
    val result = mutableListOf<BreakRead>()
    val handler = object : DefaultHandler() {
        var item = false
        var field = ""
        val fields = mutableMapOf<String,StringBuilder>()
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
        override fun startElement(uri: String?, local: String?, name: String, attrs: Attributes?) {
            if (name == "item") {
                fields.clear()
                item = true
            }
            field = name
        }
        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (item && (field == "title" || field == "pubDate" || field == "description"))
                fields.getOrPut(field) { StringBuilder() }.append(ch,start,length)
        }
        fun clean(key: String) = fields[key]?.toString().orEmpty().take(2000)
            .replace(Regex("<[^>]*>"), " ").replace("&amp;", "&")
            .replace(Regex("[\\s\\p{Cc}\\p{Cf}]+"), " ").trim()
        override fun endElement(uri: String?, local: String?, name: String) {
            field = ""
            if (name != "item") return
            item = false
            val title = clean("title")
            val date = runCatching { ZonedDateTime.parse(clean("pubDate"),
                DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() ?: return
            if (title.length in 12..110) result.add(BreakRead(title, source, date, clean("description").take(500)))
        }
    }
    SAXParserFactory.newInstance().newSAXParser().parse(InputSource(StringReader(xml)), handler)
    return result
}

@Keep
class BreakNewsWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private fun fetch(index: Int, source: String): List<BreakRead> {
        val uri = android.net.Uri.parse("content://app.boring.news/$index")
        val feed = applicationContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        return parseNews(requireNotNull(feed), source)
    }

    override fun doWork(): Result {
        val pm = applicationContext.packageManager
        if (pm.checkSignatures(applicationContext.packageName, "app.boring.news") !=
            android.content.pm.PackageManager.SIGNATURE_MATCH) return Result.success()
        val feeds = listOf("BBC Tech", "NASA", "BBC Science", "BBC World")
        val stories = feeds.mapIndexed { index, source ->
            runCatching { freshStories(fetch(index,source), System.currentTimeMillis(), emptySet())
                .sortedByDescending { it.published } }.onFailure {
                android.util.Log.w("BreakNews", "$source unavailable: ${it.javaClass.simpleName}")
            }.getOrDefault(emptyList())
        }
        val mixed = (0 until 20).flatMap { i -> stories.mapNotNull { it.getOrNull(i) } }
        android.util.Log.i("BreakNews", "Fresh stories: ${mixed.size}")
        if (mixed.isEmpty()) return if (runAttemptCount < 2) Result.retry() else Result.success()
        BreakReads.update(applicationContext, mixed)
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<BreakNewsWorker>(6,TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES).build()
            val work = WorkManager.getInstance(context)
            work.cancelUniqueWork("break-news")
            work.enqueueUniquePeriodicWork("public-break-news", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
