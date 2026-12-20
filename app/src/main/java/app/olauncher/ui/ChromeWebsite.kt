package app.olauncher.ui

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import app.olauncher.data.HomeWebsite
import app.olauncher.data.HomeWebsite.Companion.CHROME
import app.olauncher.data.WebTarget

private fun Context.links() = getSharedPreferences("chrome_pin_links", Context.MODE_PRIVATE)

internal fun Context.allowed(pkg: String): Boolean {
    val policy = getSystemService(DevicePolicyManager::class.java)
    return packageManager.getApplicationInfo(pkg,0).enabled && !packageManager.isPackageSuspended(pkg) &&
        (!policy.isDeviceOwnerApp(packageName) || policy.isLockTaskPermitted(pkg))
}

/** Rendering uses the Home snapshot. Launch rechecks the current packages and policy. */
@Suppress("DEPRECATION")
internal fun Context.trustedWebApps(site: HomeWebsite, apps: List<LauncherActivityInfo>): Sequence<LauncherActivityInfo> {
    val pm = packageManager
    val prefix = "org.chromium.webapk.shell_apk."
    return apps.asSequence().filter { app ->
        val pkg = app.componentName.packageName
        if (!pkg.startsWith("org.chromium.webapk.")) return@filter false
        runCatching {
            val meta = pm.getApplicationInfo(pkg,PackageManager.GET_META_DATA).metaData
            WebTarget.trustedShell(pkg, pm.getInstallerPackageName(pkg), meta.getString(prefix+"runtimeHost")) &&
                WebTarget.matches(site.url, meta.getString(prefix+"startUrl").orEmpty()) && allowed(pkg)
        }.getOrDefault(false)
    }
}

/** Called only after the normal Chrome launch checks. Never resolve an implicit third-party browser. */
internal fun Context.openWebsite(site: HomeWebsite) {
    check(allowed(CHROME))
    if (site.chromeOnly) return openChrome(site.url)
    val launcher = getSystemService(LauncherApps::class.java)
    val user = Process.myUserHandle()
    for (app in trustedWebApps(site, launcher.getActivityList(null,user))) {
        if (runCatching { launcher.startMainActivity(app.componentName,user,null,null) }.isSuccess) return
    }
    val pin = links().getString(site.url,null)
    if (pin != null && runCatching {
        val query = LauncherApps.ShortcutQuery().setPackage(CHROME).setShortcutIds(listOf(pin))
            .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
        val shortcut = launcher.getShortcuts(query,user)?.singleOrNull() ?: return@runCatching false
        if (!shortcut.isEnabled || !shortcut.isPinned || shortcut.id != pin || shortcut.`package` != CHROME)
            return@runCatching false
        launcher.startShortcut(shortcut,null,null)
        true
    }.getOrDefault(false)) return
    if (app.olauncher.data.WebsitePolicy.origin(site.url) != null) {
        startActivity(Intent(this, WebsiteActivity::class.java).putExtra("website",site.encode()))
    } else openChrome(site.url)
}

internal fun Context.openChrome(url: String) {
    check(allowed(CHROME))
    val target = requireNotNull(HomeWebsite.create("",url))
    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target.url)).setPackage(CHROME)
        .addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Only Android pin requests from Chrome, explicitly linked to an existing website tile. */
class ChromePinActivity : AppCompatActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (runCatching { confirm() }.getOrDefault(false).not()) {
            Toast.makeText(this, "No matching Chrome website tile. Add the website in Boring Home first.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun confirm(): Boolean {
        if (intent.action != LauncherApps.ACTION_CONFIRM_PIN_SHORTCUT) return false
        val launcher = getSystemService(LauncherApps::class.java)
        val request = launcher.getPinItemRequest(intent) ?: return false
        if (request.requestType != LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT || !request.isValid) return false
        val info = request.shortcutInfo ?: return false
        if (info.`package` != CHROME || info.userHandle != Process.myUserHandle() || !allowed(CHROME)) return false
        val label = info.shortLabel?.toString()?.trim() ?: return false
        val prefs = getSharedPreferences("boring_trial", Context.MODE_PRIVATE)
        // Android strips shortcut intents for launchers. Require an unambiguous label
        // and explicit confirmation of the destination when no URL is exposed.
        val target = info.intent?.dataString
        fun match() = prefs.all.filterKeys { it.startsWith("slot_") }.values
            .mapNotNull { HomeWebsite.decode(it as? String) }.distinctBy { it.url }.singleOrNull {
                if (target != null) WebTarget.matches(it.url,target)
                else label.equals(it.title,true) && it.url.startsWith("https://")
            }
        val site = match() ?: return false
        val confirm = AlertDialog.Builder(this).setTitle("Link Chrome shortcut?")
            .setMessage("Use Chrome’s “$label” shortcut for the existing tile at ${site.url}?\n\n" +
                if (target == null) "Android hides the shortcut URL. Confirm only if you just added this site in Chrome." else target)
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton("Link shortcut") { _,_ ->
                val accepted = runCatching {
                    match()?.url == site.url && allowed(CHROME) && request.isValid && request.accept() &&
                        links().edit().putString(site.url,info.id).commit()
                }.getOrDefault(false)
                if (accepted) setResult(Activity.RESULT_OK)
                else Toast.makeText(this,"Could not link shortcut",Toast.LENGTH_LONG).show()
            }.setOnDismissListener { finish() }.show()
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).filterTouchesWhenObscured = true
        return true
    }
}
