package app.olauncher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AtomicFile
import app.olauncher.data.WebsitePolicy
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** Called on Dispatchers.IO. No browser cookies, saved paths, redirects or favicon services. */
internal object SiteIcons {
    private val locks = Array(8) { Mutex() }
    private const val DAY = 86_400_000L

    suspend fun get(ctx: Context, address: String): Bitmap? {
        val origin = WebsitePolicy.origin(address) ?: return null
        return withCache(ctx, origin) { file, cached ->
            val age = System.currentTimeMillis() - file.lastModified()
            if (file.isFile && age in 0 until (if (cached == null) DAY else 14 * DAY)) return@withCache cached
            if (!ctx.allowed(app.olauncher.data.HomeWebsite.CHROME)) return@withCache cached
            val image = fetch(origin) ?: cached
            write(file,image)
            image
        }?.let { legible(it) }
    }

    /** The viewer may already have a CDN favicon. Never fetch its URL ourselves. */
    suspend fun remember(ctx: Context, origin: String, icon: Bitmap) {
        if (icon.isRecycled || icon.width !in 8..1024 || icon.height !in 8..1024 ||
            WebsitePolicy.origin(origin) != origin) return
        withCache(ctx,origin) { file, cached ->
            if (cached == null || (icon.width > cached.width && cached.width < 128)) {
                val scale = minOf(1f,256f / maxOf(icon.width,icon.height))
                val image = Bitmap.createScaledBitmap(icon,(icon.width * scale).toInt().coerceAtLeast(1),
                    (icon.height * scale).toInt().coerceAtLeast(1),true)
                write(file,image)
            }
            null
        }
    }

    private suspend fun withCache(ctx: Context, origin: String, use: (File,Bitmap?) -> Bitmap?): Bitmap? {
        val key = MessageDigest.getInstance("SHA-256").digest(origin.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return locks[key.hashCode() and 7].withLock {
            runCatching {
                val file = File(ctx.cacheDir,"site-icons/$key.png")
                val cached = if (file.length() > 0) BitmapFactory.decodeFile(file.path) else null
                use(file,cached)
            }.getOrNull()
        }
    }

    private fun write(file: File, image: Bitmap?) {
        val store = AtomicFile(file)
        val out = store.startWrite()
        try {
            if (image != null) check(image.compress(Bitmap.CompressFormat.PNG,100,out))
            store.finishWrite(out)
        } catch (e: Exception) {
            store.failWrite(out)
        }
    }

    private fun legible(icon: Bitmap): Bitmap? {
        if (!icon.hasAlpha()) return icon
        val pixels = IntArray(icon.width * icon.height)
        icon.getPixels(pixels,0,icon.width,0,0,icon.width,icon.height)
        return when (WebsitePolicy.backdrop(pixels)) {
            WebsitePolicy.Backdrop.EMPTY -> null
            WebsitePolicy.Backdrop.NONE -> icon
            WebsitePolicy.Backdrop.LIGHT -> {
                val tile = Bitmap.createBitmap(192,192,Bitmap.Config.ARGB_8888)
                val canvas = Canvas(tile)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = Color.WHITE }
                canvas.drawRoundRect(0f,0f,192f,192f,48f,48f,paint)
                val scale = 148f / maxOf(icon.width,icon.height)
                val w = icon.width * scale / 2
                val h = icon.height * scale / 2
                canvas.drawBitmap(icon,null,RectF(96-w,96-h,96+w,96+h),paint)
                tile
            }
        }
    }

    private fun fetch(origin: String): Bitmap? {
        val html = read("$origin/",131072,true)?.toString(Charsets.UTF_8).orEmpty()
        val urls = WebsitePolicy.iconUrls(origin,html) + listOf("$origin/apple-touch-icon.png","$origin/favicon.ico")
        for (url in urls.distinct()) {
            val bytes = read(url,524288,false) ?: continue
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
            if (opts.outWidth !in 8..4096 || opts.outHeight !in 8..4096) continue
            opts.inJustDecodeBounds = false
            while (maxOf(opts.outWidth,opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > 256)
                opts.inSampleSize = 2 * opts.inSampleSize.coerceAtLeast(1)
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)?.let { return it }
        }
        return null
    }

    private fun read(url: String, limit: Int, html: Boolean): ByteArray? = runCatching {
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 2500
            connection.readTimeout = 3000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            if (connection.responseCode != 200 || (!html && connection.contentLengthLong > limit)) return null
            connection.inputStream.use { input ->
                val data = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (data.size() < limit) {
                    val n = input.read(buffer,0,minOf(buffer.size,limit-data.size()))
                    if (n < 0) break
                    data.write(buffer,0,n)
                }
                data.toByteArray()
            }
        } finally { connection.disconnect() }
    }.getOrNull()
}
