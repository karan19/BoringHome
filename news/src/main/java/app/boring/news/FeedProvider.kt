package app.boring.news

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Only fixed public feeds. No caller-supplied URLs, search terms, cookies or account tokens. */
class FeedProvider : ContentProvider() {
    private val feeds = mapOf(
        "0" to "https://feeds.bbci.co.uk/news/technology/rss.xml",
        "1" to "https://www.nasa.gov/feed/",
        "2" to "https://feeds.bbci.co.uk/news/science_and_environment/rss.xml",
        "3" to "https://feeds.bbci.co.uk/news/world/rss.xml"
    )
    override fun onCreate() = true
    override fun getType(uri: Uri) = "application/rss+xml"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        require(mode == "r")
        val url = requireNotNull(feeds[uri.lastPathSegment])
        return openPipeHelper(uri, getType(uri), null, url) { output, _, _, _, endpoint ->
            ParcelFileDescriptor.AutoCloseOutputStream(output).use { stream ->
                try {
                    stream.write(fetch(requireNotNull(endpoint)))
                } catch (e: Exception) {
                    android.util.Log.w("BreakNews", "Download failed: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    private fun fetch(url: String): ByteArray {
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 6000
            connection.readTimeout = 8000
            connection.instanceFollowRedirects = false
            require(connection.responseCode == 200)
            val bytes = ByteArrayOutputStream()
            connection.inputStream.use { stream ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = stream.read(buf)
                    if (n < 0) break
                    require(bytes.size() + n <= 2_000_000)
                    bytes.write(buf,0,n)
                }
            }
            return bytes.toByteArray()
        } finally { connection.disconnect() }
    }

}
