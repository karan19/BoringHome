package app.olauncher.ui

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.graphics.Bitmap
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import android.view.ViewGroup
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.olauncher.data.HomeWebsite
import app.olauncher.data.WebsitePolicy
import app.olauncher.data.WebsitePolicy.Navigation

/** Only opened from an authorized Chrome launch in Home. Web content has no native bridge. */
class WebsiteActivity : AppCompatActivity() {
    private var page: WebView? = null
    private fun permitted() = runCatching { allowed(HomeWebsite.CHROME) }.getOrDefault(false)

    private fun chrome(url: String) {
        if (runCatching { openChrome(url) }.isFailure) {
            Toast.makeText(this, "Chrome unavailable", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val site = HomeWebsite.decode(intent.getStringExtra("website")) ?: return finish()
        val origin = WebsitePolicy.origin(site.url) ?: return finish()
        if (!permitted()) return finish()
        val web = runCatching { WebView(this) }.getOrNull()
        if (web == null) {
            chrome(site.url)
            return finish()
        }
        page = web
        web.settings.apply {
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(true) // No window creation handler. Reject popups.
            setGeolocationEnabled(false)
            domStorageEnabled = true
            javaScriptEnabled = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web,false)
        web.webChromeClient = object : WebChromeClient() {
            override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
                if (icon == null || isFinishing || isDestroyed ||
                    WebsitePolicy.origin(view.url.orEmpty()) != origin ||
                    WebsitePolicy.origin(view.originalUrl.orEmpty()) != origin) return
                val ctx = applicationContext
                lifecycleScope.launch(Dispatchers.IO) { SiteIcons.remember(ctx, origin, icon) }
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (!request.isForMainFrame) return request.url.scheme != "https"
                return when (WebsitePolicy.navigate(origin,url)) {
                    Navigation.VIEW -> false
                    Navigation.CHROME -> {
                        if (hasWindowFocus()) chrome(url)
                        true
                    }
                    Navigation.DENY -> true
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                // POST navigations do not pass through shouldOverrideUrlLoading.
                if (request.isForMainFrame && WebsitePolicy.origin(request.url.toString()) != origin)
                    return WebResourceResponse("text/plain","UTF-8",403,"Blocked",emptyMap(),
                        "Open this site in Chrome to continue.".byteInputStream())
                return null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (WebsitePolicy.origin(url) != origin) {
                    view.stopLoading()
                    finish()
                }
            }
        }
        val frame = FrameLayout(this)
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
            val edges = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(edges.left,edges.top,edges.right,edges.bottom)
            insets
        }
        frame.addView(web, -1, -1)
        setContentView(frame)
        onBackPressedDispatcher.addCallback(this,object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (web.canGoBack()) web.goBack() else finish() }
        })
        web.loadUrl(site.url)
    }

    private val policyChange = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!permitted()) finish()
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, policyChange, IntentFilter(Intent.ACTION_PACKAGES_SUSPENDED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        unregisterReceiver(policyChange)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (!permitted()) finish() else page?.onResume()
    }

    override fun onPause() {
        page?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        page?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            it.stopLoading()
            it.destroy()
        }
        page = null
        super.onDestroy()
    }
}
