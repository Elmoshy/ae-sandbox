package com.elmoshy.aespeaker.ui

import android.content.Context
import com.elmoshy.aespeaker.R
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

object Ui {
    val BG = Color.parseColor("#000000")
    val CARD = Color.parseColor("#111315")
    val CARD_ALT = Color.parseColor("#191D20")
    val BORDER = Color.parseColor("#262B30")
    val DIVIDER = Color.parseColor("#1A1E22")
    val TRACK_OFF = Color.parseColor("#262B30")
    val LIME = Color.parseColor("#B6FF3B")
    val LIME_DIM = Color.parseColor("#1E2B0A")
    val TEXT = Color.parseColor("#F5F7F8")
    val MUTED = Color.parseColor("#8D96A0")
    val DANGER = Color.parseColor("#FF5C5C")

    const val RADIUS_CARD = 18
    const val RADIUS_CONTROL = 14
    const val TOUCH_MIN = 56
    const val DUR_FAST = 120L
    const val DUR_NAV = 150L
    const val DUR_BASE = 180L

    private val fontCache = HashMap<Int, Typeface>()

    fun font(ctx: Context, resId: Int): Typeface {
        fontCache[resId]?.let { return it }
        val face = try {
            ctx.resources.getFont(resId)
        } catch (_: Throwable) {
            Typeface.DEFAULT
        }
        fontCache[resId] = face
        return face
    }

    fun regular(ctx: Context): Typeface = font(ctx, R.font.plex_regular)

    fun semibold(ctx: Context): Typeface = font(ctx, R.font.plex_semibold)

    fun bold(ctx: Context): Typeface = font(ctx, R.font.plex_bold)

    fun display(ctx: Context): Typeface = font(ctx, R.font.space_grotesk)

    fun pressFeedback(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate()
                    .scaleX(0.975f)
                    .scaleY(0.975f)
                    .setDuration(80)
                    .start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(120)
                    .start()
            }
            false
        }
    }

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()
    fun dpf(ctx: Context, v: Float): Float = v * ctx.resources.displayMetrics.density

    fun rounded(fill: Int, stroke: Int = Color.TRANSPARENT, radiusDp: Int = RADIUS_CONTROL, ctx: Context): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(ctx, radiusDp).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(ctx, 1), stroke)
        }
    }

    fun card(ctx: Context): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(CARD, BORDER, RADIUS_CARD, ctx)
            val p = dp(ctx, 14)
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 12) }
        }
    }

    fun label(ctx: Context, text: String, sizeSp: Float = 13f, color: Int = MUTED, bold: Boolean = false): TextView {
        return TextView(ctx).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            typeface = if (bold) Ui.bold(ctx) else Ui.regular(ctx)
        }
    }

    fun button(
        ctx: Context,
        text: String,
        primary: Boolean = false,
        danger: Boolean = false,
        onClick: () -> Unit,
    ): TextView {
        val fill = when {
            danger -> Color.parseColor("#301414")
            primary -> LIME
            else -> CARD_ALT
        }
        val fg = when {
            danger -> DANGER
            primary -> Color.BLACK
            else -> TEXT
        }
        val stroke = when {
            danger -> Color.parseColor("#5C2323")
            primary -> LIME
            else -> BORDER
        }
        return TextView(ctx).apply {
            this.text = text
            textSize = 15f
            setTextColor(fg)
            typeface = Ui.bold(ctx)
            gravity = Gravity.CENTER
            minHeight = dp(ctx, TOUCH_MIN)
            background = rounded(fill, stroke, RADIUS_CONTROL, ctx)
            val hp = dp(ctx, 14)
            val vp = dp(ctx, 12)
            setPadding(hp, vp, hp, vp)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            pressFeedback(this)
        }
    }

    fun keyChip(ctx: Context, text: String, onClick: () -> Unit): TextView {
        return TextView(ctx).apply {
            this.text = text
            textSize = 13f
            setTextColor(TEXT)
            typeface = Ui.semibold(ctx)
            gravity = Gravity.CENTER
            background = rounded(CARD_ALT, BORDER, 10, ctx)
            val hp = dp(ctx, 12)
            val vp = dp(ctx, 9)
            setPadding(hp, vp, hp, vp)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(ctx, 6) }
            isClickable = true
            setOnClickListener { onClick() }
            pressFeedback(this)
        }
    }

    fun optionChip(ctx: Context, text: String, selected: Boolean, onClick: () -> Unit): TextView {
        return TextView(ctx).apply {
            this.text = text
            textSize = 13f
            setTextColor(if (selected) Ui.LIME else Ui.TEXT)
            typeface = Ui.semibold(ctx)
            gravity = Gravity.CENTER
            background = rounded(if (selected) LIME_DIM else CARD_ALT, if (selected) LIME else BORDER, 10, ctx)
            val hp = dp(ctx, 10)
            val vp = dp(ctx, 7)
            setPadding(hp, vp, hp, vp)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(ctx, 6) }
            isClickable = true
            setOnClickListener { onClick() }
            pressFeedback(this)
        }
    }

    fun spacer(ctx: Context, hDp: Int): View {
        return View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(ctx, hDp)
            )
        }
    }
}
