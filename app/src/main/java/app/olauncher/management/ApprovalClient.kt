package app.olauncher.management

import android.content.Context
import app.olauncher.BuildConfig
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** The enrollment credential is injected by the administrator during managed provisioning. */
internal class ApprovalClient(context: Context) {
    private val prefs = context.getSharedPreferences("boring_enrollment", Context.MODE_PRIVATE)

    fun configure(base: String, token: String, recoveryDigest: String): Boolean {
        if (!validOrigin(base) || token.length !in 32..128 || !token.matches(Regex("[A-Za-z0-9_-]+"))) return false
        if (!recoveryDigest.matches(Regex("[0-9a-f]{64}"))) return false
        return prefs.edit().putString("recovery_digest", recoveryDigest).putString("origin", base.trimEnd('/')).putString("token", token).commit()
    }

    val configured get() = prefs.contains("origin") && prefs.contains("token")

    val managerRulesPage: String? get() = prefs.getString("origin", null)
        ?.takeIf { configured && validOrigin(it) }?.let { "$it/apps/" }

    fun call(path: String, body: JSONObject? = null): JSONObject {
        val origin = prefs.getString("origin", null) ?: throw IOException("Device enrollment is missing.")
        require(validOrigin(origin) && path.startsWith("/device/") && !path.contains(".."))
        val connection = URI(origin + path).toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.setRequestProperty("Authorization", "Bearer " + prefs.getString("token", ""))
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            if (connection.responseCode !in 200..299) throw IOException("Manager service unavailable.")
            return connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        } finally {
            connection.disconnect()
        }
    }

    private fun validOrigin(value: String): Boolean = try {
        val uri = URI(value)
        !uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.query == null && uri.fragment == null &&
            uri.path.orEmpty() in listOf("", "/") &&
            (uri.scheme == "https" || (BuildConfig.DEBUG && uri.scheme == "http" && uri.host == "127.0.0.1"))
    } catch (_: Exception) { false }
}
