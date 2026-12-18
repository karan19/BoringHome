package app.olauncher.ui

import android.app.Dialog
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.*
import android.widget.*
import app.olauncher.data.HomeFolder

internal fun Context.homeIcon(app: LauncherActivityInfo?): Drawable =
    app?.let { runCatching { it.getBadgedIcon(resources.displayMetrics.densityDpi) }.getOrNull() }
        ?: packageManager.defaultActivityIcon

internal fun Context.folderIcon(folder: HomeFolder, lookup: (String) -> LauncherActivityInfo?): Drawable {
    val size = (58 * resources.displayMetrics.density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val side = size.toFloat()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f,0f,side,side,0xff383838.toInt(),0xff191919.toInt(),Shader.TileMode.CLAMP)
    }
    canvas.drawRoundRect(0f,0f,side,side,side*.27f,side*.27f,paint)
    val cols = if (folder.packages.size <= 4) 2 else 3
    val pitch = side * .86f / cols
    val inset = pitch * .08f
    folder.packages.forEachIndexed { i, pkg ->
        val left = side * .07f + pitch * (i % cols)
        val top = side * .07f + pitch * (i / cols)
        val icon = homeIcon(lookup(pkg))
        val previous = icon.copyBounds()
        icon.setBounds((left+inset).toInt(),(top+inset).toInt(),(left+pitch-inset).toInt(),(top+pitch-inset).toInt())
        icon.draw(canvas)
        icon.bounds = previous
    }
    return BitmapDrawable(resources, bitmap)
}

/** A transient folder only. All launches go back through Boring Home's normal policy checks. */
internal class FolderPanel(
    private val host: View,
    private val folder: HomeFolder,
    private val lookup: (String) -> LauncherActivityInfo?,
    private val launch: (LauncherActivityInfo) -> Unit,
    private val edit: (String?) -> Unit,
    private val reorder: (HomeFolder) -> Unit,
    private val moveOut: (String) -> Unit
) : Dialog(host.context, android.R.style.Theme_Translucent_NoTitleBar) {
    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    init {
        val ctx = context
        val overlay = FrameLayout(ctx).apply {
            setBackgroundColor(0xba000000.toInt())
            setOnClickListener { dismiss() }
        }
        val column = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            orientation = LinearLayout.VERTICAL
        }
        val width = minOf(dp(330), (ctx.resources.displayMetrics.widthPixels * .8f).toInt())
        val title = TextView(ctx).apply {
            text = folder.title
            setTextColor(Color.WHITE)
            textSize = 27f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 2
            minHeight = dp(52)
            contentDescription = "Edit folder ${folder.title}"
            setOnClickListener { dismiss(); edit(null) }
        }
        column.addView(title, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(12) })
        val columns = if (folder.packages.size <= 4) 2 else 3
        val rows = (folder.packages.size + columns - 1) / columns
        val inset = dp(if (columns == 2) 22 else 14)
        val grid = GridLayout(ctx).apply {
            rowCount = rows
            columnCount = columns
            setPadding(inset,inset,inset,inset)
            background = rounded(0xff1e1e1e.toInt(),40).apply {
                setStroke(dp(1),0xff393939.toInt())
            }
            isClickable = true
        }
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val ghost = ImageView(ctx).apply {
            visibility = View.INVISIBLE
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        }
        val location = IntArray(2)
        val size = dp(56)
        val originalTitle = title.text
        fun outside(index: Int, x: Float, y: Float): Boolean {
            // The grid clips its children. Draw a separate icon above it during a drag out.
            grid.getLocationOnScreen(location)
            val out = x < location[0] || x >= location[0] + grid.width ||
                y < location[1] || y >= location[1] + grid.height
            val wasOut = ghost.visibility == View.VISIBLE
            if (out != wasOut) {
                if (out) {
                    ghost.setImageDrawable(ctx.homeIcon(lookup(folder.packages[index])))
                    grid.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                }
                ghost.visibility = if (out) View.VISIBLE else View.INVISIBLE
                grid.getChildAt(index).alpha = if (out) 0f else .68f
                grid.alpha = if (out) .45f else 1f
                // Keep the drop boundary fixed when a two-line folder name changes.
                title.layoutParams = title.layoutParams.apply { height = if (out) title.height else -2 }
                title.textSize = if (out) 18f else 27f
                title.text = if (out) "Release to move out" else originalTitle
            }
            if (out) {
                overlay.getLocationOnScreen(location)
                ghost.x = (x - location[0] - size / 2f).coerceIn(0f, (overlay.width - size).coerceAtLeast(0).toFloat())
                ghost.y = (y - location[1] - size / 2f).coerceIn(0f, (overlay.height - size).coerceAtLeast(0).toFloat())
            }
            return out
        }
        val drag = HomeReorder(scroll, folder.packages.size, outside = ::outside, endOutside = { index ->
            ghost.visibility = View.INVISIBLE
            grid.alpha = 1f
            title.layoutParams = title.layoutParams.apply { height = -2 }
            title.textSize = 27f
            title.text = originalTitle
            if (index != null) {
                dismiss()
                moveOut(folder.packages[index])
            }
        }) { from,to ->
            dismiss()
            reorder(folder.copy(packages = folder.packages.moved(from,to)))
        }
        val pitch = (width - 2*inset) / columns
        folder.packages.forEachIndexed { i, pkg ->
            val app = lookup(pkg)
            val tile = ImageView(ctx).apply {
                isFocusable = true
                contentDescription = app?.label ?: "$pkg unavailable"
                val pad = ((pitch - dp(if (columns == 2) 66 else 54)) / 2).coerceAtLeast(0)
                setPadding(pad,pad,pad,pad)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageDrawable(ctx.homeIcon(app))
                colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
                setOnClickListener {
                    dismiss()
                    if (app != null) launch(app) else edit(pkg)
                }
            }
            grid.addView(tile, GridLayout.LayoutParams(GridLayout.spec(i / columns),GridLayout.spec(i % columns)).apply {
                this.width = pitch
                height = pitch
            })
            drag.bind(tile,true) { dismiss(); edit(pkg) }
        }
        column.addView(grid,LinearLayout.LayoutParams(width,-2))
        column.addView(TextView(ctx).apply {
            text = "×"
            contentDescription = "Close folder"
            gravity = Gravity.CENTER
            textSize = 26f
            setTextColor(Color.LTGRAY)
            background = rounded(0xff242424.toInt(),24)
            setOnClickListener { dismiss() }
        },LinearLayout.LayoutParams(dp(48),dp(48)).apply { topMargin = dp(22) })
        scroll.addView(column,FrameLayout.LayoutParams(-1,-2))
        overlay.addView(scroll,FrameLayout.LayoutParams(width,-2,Gravity.CENTER))
        overlay.addView(ghost,FrameLayout.LayoutParams(size,size))
        setContentView(overlay)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND or WindowManager.LayoutParams.FLAG_FULLSCREEN)
            setLayout(-1,-1)
        }
        setOnShowListener {
            if (Build.VERSION.SDK_INT >= 31) host.setRenderEffect(
                RenderEffect.createBlurEffect(dp(9).toFloat(),dp(9).toFloat(),Shader.TileMode.CLAMP))
            column.alpha = 0f
            column.scaleX = .8f
            column.scaleY = .8f
            column.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(190).start()
        }
        setOnDismissListener {
            if (Build.VERSION.SDK_INT >= 31) host.setRenderEffect(null)
        }
    }
}
