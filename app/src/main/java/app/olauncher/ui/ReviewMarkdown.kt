package app.olauncher.ui

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.style.ClickableSpan
import io.noties.markwon.Markwon

/** Native text spans only. No browser, remote images or actionable URLs. */
internal class ReviewMarkdown(context: Context) {
    private val renderer = Markwon.create(context.applicationContext)

    fun render(source: String): CharSequence {
        val result = SpannableStringBuilder(renderer.toMarkdown(source))
        result.getSpans(0, result.length, ClickableSpan::class.java).forEach { result.removeSpan(it) }
        return result
    }
}

internal fun reviewMarkup(raw: String): String = raw.lineSequence().map { line ->
    when {
        line == "Yesterday" || line.startsWith("Yesterday ·") ||
            line == "Yesterday’s suggestion" || line == "Today’s target" ||
            line == "Gemini Nano · On device" -> "### $line"
        line.startsWith("Check running") || line.startsWith("Check finished") ||
            line.startsWith("Target met") || line.startsWith("Target missed") ||
            line.contains(" paused until ") -> "**$line**"
        else -> line
    }
}.joinToString("  \n")

/** Signal a shown suggestion from the text's own draw pass, independent of AlertDialog internals. */
internal class ReviewText(context: Context) : androidx.appcompat.widget.AppCompatTextView(context) {
    var onVisible: (() -> Unit)? = null

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) invalidate()
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        if (onVisible == null || !hasWindowFocus() || !isShown) return
        val drawn = text.toString()
        val rect = android.graphics.Rect()
        if (!getLocalVisibleRect(rect) || rect.top > totalPaddingTop ||
            rect.bottom < totalPaddingTop + lineHeight) return
        post {
            if (isShown && hasWindowFocus() && text.toString() == drawn) onVisible?.invoke()
        }
    }
}
