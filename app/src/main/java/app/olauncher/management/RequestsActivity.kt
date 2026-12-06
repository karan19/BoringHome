package app.olauncher.management

import android.app.admin.DevicePolicyManager
import android.os.Bundle
import android.os.SystemClock
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

class RequestsActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private val client by lazy { ApprovalClient(this) }
    private val leases by lazy { ManagedLease(this) }
    private val requests by lazy { getSharedPreferences("managed_requests", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val inset = (24 * resources.displayMetrics.density).toInt()
            setPadding(inset, inset * 2, inset, inset)
        }
        setContentView(ScrollView(this).apply { addView(content) })
        if (getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(packageName) && client.configured) catalog()
        else screen("Manager enrollment required")
    }

    private fun screen(title: String) {
        content.removeAllViews()
        content.addView(TextView(this).apply { text = title; textSize = 28f })
    }
    private fun note(value: String) { content.addView(TextView(this).apply { text = value; textSize = 17f }) }
    private fun button(label: String, clicked: () -> Unit) {
        content.addView(Button(this).apply { text = label; setOnClickListener { clicked() } })
    }

    private fun fetch(route: String, body: JSONObject? = null, done: (JSONObject) -> Unit) {
        screen("Contacting manager service…")
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { client.call(route, body) }
                done(result)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                screen("Request unavailable")
                note("Check connectivity or ask your manager to check device enrollment.")
                button("Back to requests", ::catalog)
            }
        }
    }

    private fun catalog() = fetch("/device/rules/") { result ->
        screen("App requests")
        val apps = result.getJSONArray("apps")
        if (apps.length() == 0) note("Your manager has listed no apps.")
        for (i in 0 until apps.length()) {
            val rule = apps.getJSONObject(i)
            val pkg = rule.getString("package")
            val name = rule.getString("label")
            leases.track(pkg)
            button(name) {
                val id = requests.getString("request:$pkg", null)
                if (id == null) compose(pkg, name) else status(pkg, name, id)
            }
        }
    }

    private fun compose(pkg: String, name: String) {
        screen("Request " + name)
        note(pkg)
        val reason = EditText(this).apply { hint = "Why do you need this app?"; maxLines = 4 }
        val urgent = CheckBox(this).apply { text = "Urgent" }
        content.addView(reason)
        content.addView(urgent)
        button("Send request") {
            val why = reason.text.toString().trim()
            if (why.length !in 1..500) {
                reason.error = "Enter a reason, up to 500 characters."
            } else {
                val key = "retry:$pkg"
                val clientId = requests.getString(key, null) ?: UUID.randomUUID().toString()
                if (requests.edit().putString(key, clientId).commit()) {
                    val body = JSONObject().put("package",pkg).put("reason",why)
                        .put("urgent",urgent.isChecked).put("client_id",clientId)
                    fetch("/device/requests/",body) { item ->
                        val id = item.getString("id")
                        requests.edit().putString("request:$pkg", id).remove(key).apply()
                        status(pkg, name, id)
                    }
                }
            }
        }
    }

    private fun status(pkg: String, name: String, id: String) {
        fetch("/device/requests/$id/") { item ->
            check(item.getString("package") == pkg)
            screen(name)
            when (item.getString("status")) {
                "pending" -> {
                    note("Waiting for your manager.")
                    button("Refresh decision") { status(pkg, name, id) }
                }
                "approved" -> {
                    note("Your manager approved temporary access.")
                    button("Apply access") { activate(pkg, name, id) }
                }
                "denied", "expired" -> {
                    leases.reconcile(pkg)
                    note(if (item.getString("status") == "denied") "Your manager denied this request." else "The approval expired.")
                    button("New request") {
                        requests.edit().remove("request:$pkg").apply()
                        compose(pkg, name)
                    }
                }
            }
            button("All requests", ::catalog)
        }
    }

    private fun activate(pkg: String, name: String, id: String) {
        if (!leases.canGrant(pkg)) {
            screen(name)
            note("This device cannot grant an installation exception for this app. Your manager can check its installation policy.")
            button("Back to requests", ::catalog)
            return
        }
        val alarms = getSystemService(android.app.AlarmManager::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms()) {
            screen("Allow timed access")
            note("Android needs alarm permission to end access while this phone is offline. Your approval timer starts when you apply access.")
            button("Open alarm settings") {
                val intent = android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    android.net.Uri.parse("package:" + packageName))
                try { startActivity(intent) } catch (_: android.content.ActivityNotFoundException) {
                    note("Ask your administrator to enable Alarms and reminders for Boring Home.")
                }
            }
            button("Try again") { activate(pkg, name, id) }
            return
        }
        val sent = SystemClock.elapsedRealtime()
        fetch("/device/requests/$id/activate/",JSONObject()) { item ->
            check(item.getString("package") == pkg)
            val seconds = item.optInt("remaining_seconds")
            screen(name)
            if (item.getString("status") == "approved" && seconds in 1..900 &&
                leases.grant(pkg, sent + seconds * 1000L)) {
                note("Access is active for the remaining approved time.")
                val launch = packageManager.getLaunchIntentForPackage(pkg)
                if (launch != null) button("Open app") { startActivity(launch) }
                else button("Install from Play Store") {
                    val listing = android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("market://details?id=" + pkg)).setPackage("com.android.vending")
                    try { startActivity(listing) } catch (_: android.content.ActivityNotFoundException) {
                        note("The Play Store is unavailable on this phone.")
                    }
                }
            } else note("Access could not be applied. Verify enrollment, expiry, and alarm permission.")
            button("Back to requests", ::catalog)
        }
    }
}
