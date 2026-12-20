package app.olauncher.ui

import androidx.core.view.doOnPreDraw
import app.olauncher.data.RealityHistory
import android.app.admin.DeviceAdminInfo
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import app.olauncher.MainActivity
import app.olauncher.R
import app.olauncher.management.BoringDeviceAdmin
import app.olauncher.data.PhoneInactivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A separate, disposable task. Home and the system call UI always remain available. */
class RealityActivity : AppCompatActivity() {
    private var pool = PromptComments.REALITY
    private var displayedComment = -1
    private var ready = false
    private val history by lazy { RealityHistory(this) }
    private var activeMessage: String? = null

    private val timer get() = (application as app.olauncher.management.BoringApplication).realityTimer

    private fun continueUse() {
        if (!ready) return
        ready = false
        if (getSystemService(AudioManager::class.java).mode == AudioManager.MODE_NORMAL) {
            activeMessage?.let {
                history.continued(it)
                timer.continued()
            }
        }
        activeMessage = null
        finish()
    }

    private fun rememberLock(moment: Long = System.currentTimeMillis()) {
        if (getSystemService(AudioManager::class.java).mode == AudioManager.MODE_NORMAL)
            activeMessage?.let { history.putAway(it, moment) }
        activeMessage = null
    }

    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val screen = PhoneInactivity(this)
        val audio = getSystemService(AudioManager::class.java)
        if (!screen.interactive || screen.locked || audio.mode != AudioManager.MODE_NORMAL) {
            finish()
            return
        }
        val messages = resources.getStringArray(R.array.reality_comments)
        val app = intent.getStringExtra("app").orEmpty()
        val minutes = intent.getLongExtra("minutes", 0)
        val preview = app.isBlank()
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.BLACK)
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            panel.setPadding(bars.left + dp(28), bars.top + dp(28), bars.right + dp(28), bars.bottom + dp(28))
            insets
        }
        scroll.addView(panel)
        fun space() = panel.addView(Space(this), LinearLayout.LayoutParams(1,dp(24),1f))
        fun line(label: String, size: Float, color: Int) = TextView(this).apply {
            text = label
            textSize = size
            gravity = Gravity.CENTER
            setTextColor(color)
            setPadding(dp(6), dp(8), dp(6), dp(8))
            panel.addView(this, LinearLayout.LayoutParams(-1,-2))
        }
        space()
        if (preview) pool = PromptComments.PREVIEW
        val restored = state?.getInt("real_message", -1) ?: -1
        displayedComment = when {
            preview -> pool.select(panel, state, messages.size)
            restored in messages.indices -> restored
            else -> history.choose(messages)
        }
        val message = messages[displayedComment]
        if (!preview) panel.doOnPreDraw {
            if (!isFinishing) {
                if (restored !in messages.indices) history.shown(message)
                activeMessage = message
            }
        }
        line(message.substringBefore(' '), 64f, Color.WHITE)
        line(message.substringAfter(' '), 29f, Color.WHITE).typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        line(when {
            preview -> getString(R.string.reality_preview)
            minutes > 0 -> getString(R.string.reality_time, minutes, app)
            else -> app
        }, 16f, Color.LTGRAY)
        space()
        val worked = history.stats(message).worked
        line(resources.getQuantityString(R.plurals.reality_worked, worked, worked), 12f, 0xff999999.toInt())
        fun button(label: String, primary: Boolean) = Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 18f
            setTextColor(if (primary) Color.BLACK else Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(if (primary) Color.WHITE else Color.TRANSPARENT)
            }
            panel.addView(this, LinearLayout.LayoutParams(dp(288).coerceAtMost(
                resources.displayMetrics.widthPixels - dp(64)), dp(56)).apply { topMargin = dp(8) })
        }
        val canLock = canLock(this)
        button(getString(when {
            preview -> R.string.reality_close_preview
            canLock -> R.string.reality_lock
            else -> R.string.reality_home
        }), true).setOnClickListener {
            fun home() = startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (!preview && !canLock) home()
            else if (!preview) {
                try {
                    val moment = System.currentTimeMillis()
                    getSystemService(DevicePolicyManager::class.java).lockNow()
                    rememberLock(moment)
                }
                catch (_: SecurityException) {
                    home()
                    Toast.makeText(this, R.string.reality_lock_failed, Toast.LENGTH_LONG).show()
                }
            }
            finish()
        }
        val resume = button("", false).apply {
            isEnabled = false
            alpha = 0.55f
            setOnClickListener { continueUse() }
        }
        setContentView(scroll)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { continueUse() }
        })
        lifecycleScope.launch {
            val deadline = SystemClock.elapsedRealtime() + 5000
            var seconds = 5
            while (!isFinishing) {
                if (audio.mode != AudioManager.MODE_NORMAL || screen.locked || !screen.interactive) {
                    if (screen.locked || !screen.interactive) rememberLock()
                    else activeMessage = null
                    finish()
                    return@launch
                }
                val left = ((deadline - SystemClock.elapsedRealtime() + 999) / 1000).toInt().coerceAtLeast(0)
                if (!ready && (seconds != left || resume.text.isEmpty())) {
                    seconds = left
                    ready = left == 0
                    resume.isEnabled = ready
                    resume.alpha = if (ready) 1f else 0.55f
                    resume.text = if (ready) getString(R.string.reality_continue)
                        else getString(R.string.reality_countdown, left)
                }
                delay(250)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (pool == PromptComments.PREVIEW) pool.save(outState, displayedComment)
        else if (activeMessage != null) outState.putInt("real_message", displayedComment)
    }

    override fun onStop() {
        if (!isChangingConfigurations && activeMessage != null) {
            timer.dismissed()
            val screen = PhoneInactivity(this)
            if (!screen.interactive || screen.locked) rememberLock()
            activeMessage = null
        }
        super.onStop()
        if (!isChangingConfigurations && !isFinishing) finish()
    }

    companion object {
        fun canLock(context: Context) = context.getSystemService(DevicePolicyManager::class.java)
            .hasGrantedPolicy(ComponentName(context, BoringDeviceAdmin::class.java), DeviceAdminInfo.USES_POLICY_FORCE_LOCK)

        fun intent(context: Context, app: String = "", minutes: Long = 0) =
            Intent(context, RealityActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY)
                putExtra("app", app)
                putExtra("minutes", minutes)
            }
    }
}
