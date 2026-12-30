package com.elmoshy.aespeaker.ui

import android.content.Context
import com.elmoshy.aespeaker.R
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

object Ui {
    var BG = Color.parseColor("#000000")
        private set
    var CARD = Color.parseColor("#111315")
        private set
    var CARD_ALT = Color.parseColor("#191D20")
        private set
    var BORDER = Color.parseColor("#262B30")
        private set
    var DIVIDER = Color.parseColor("#1A1E22")
        private set
    var TRACK_OFF = Color.parseColor("#262B30")
        private set

    var hapticsEnabled: Boolean = true

    fun applyTheme(amoled: Boolean) {
        if (amoled) {
            BG = Color.parseColor("#000000")
            CARD = Color.parseColor("#0A0C0D")
            CARD_ALT = Color.parseColor("#14171A")
            BORDER = Color.parseColor("#23282C")
            DIVIDER = Color.parseColor("#171B1E")
            TRACK_OFF = Color.parseColor("#23282C")
        } else {
            BG = Color.parseColor("#0B0D0F")
            CARD = Color.parseColor("#14181B")
            CARD_ALT = Color.parseColor("#1C2126")
            BORDER = Color.parseColor("#2A3138")
            DIVIDER = Color.parseColor("#1E2429")
            TRACK_OFF = Color.parseColor("#2A3138")
        }
    }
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
    private var displayCache: Typeface? = null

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

    fun regular(ctx: Context): Typeface = font(ctx, R.font.almarai_regular)

    fun semibold(ctx: Context): Typeface = font(ctx, R.font.almarai_bold)

    fun bold(ctx: Context): Typeface = font(ctx, R.font.almarai_xbold)

    fun display(ctx: Context): Typeface {
        displayCache?.let { return it }
        val face = try {
            Typeface.Builder(ctx.assets, "fonts/archivo.ttf")
                .setFontVariationSettings("'wdth' 125, 'wght' 700")
                .build()
        } catch (_: Throwable) {
            null
        } ?: bold(ctx)
        displayCache = face
        return face
    }

    fun pressFeedback(view: View) {
        view.setOnTouchListener { v, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN && hapticsEnabled) {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            }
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

    fun hairline(ctx: Context, insetDp: Int = 0): View {
        return View(ctx).apply {
            setBackgroundColor(DIVIDER)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(ctx, 1)
            ).apply {
                if (insetDp != 0) {
                    marginStart = dp(ctx, insetDp)
                    marginEnd = dp(ctx, insetDp)
                }
            }
        }
    }

    fun eyebrow(ctx: Context, text: String): TextView {
        return TextView(ctx).apply {
            this.text = text
            textSize = 8.5f
            letterSpacing = 0.18f
            setTextColor(MUTED)
            typeface = display(ctx)
            maxLines = 1
            includeFontPadding = false
        }
    }

    fun mono(ctx: Context, text: String, sizeSp: Float, color: Int = TEXT): TextView {
        return TextView(ctx).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            typeface = display(ctx)
            includeFontPadding = false
            maxLines = 1
        }
    }

    fun pill(ctx: Context, text: String, lime: Boolean = false): TextView {
        return TextView(ctx).apply {
            this.text = text
            textSize = 9.5f
            letterSpacing = 0.06f
            setTextColor(if (lime) LIME else MUTED)
            typeface = display(ctx)
            gravity = Gravity.CENTER
            background = rounded(
                if (lime) LIME_DIM else CARD_ALT,
                if (lime) Color.parseColor("#2E4410") else BORDER,
                6,
                ctx
            )
            val hp = dp(ctx, 7)
            setPadding(hp, dp(ctx, 3), hp, dp(ctx, 3))
            includeFontPadding = false
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
    }

    fun tile(ctx: Context): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(CARD_ALT, BORDER, 12, ctx)
            val hp = dp(ctx, 10)
            val vp = dp(ctx, 8)
            setPadding(hp, vp, hp, vp)
        }
    }

    fun tileKey(ctx: Context, text: String): TextView {
        return TextView(ctx).apply {
            this.text = text
            textSize = 8.5f
            letterSpacing = 0.1f
            setTextColor(MUTED)
            typeface = display(ctx)
            maxLines = 1
            includeFontPadding = false
        }
    }

    fun tileValue(ctx: Context, text: String, color: Int = TEXT): TextView {
        return TextView(ctx).apply {
            this.text = text
            textSize = 12.5f
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(color)
            typeface = display(ctx)
            maxLines = 1
            includeFontPadding = false
            setPadding(0, dp(ctx, 2), 0, 0)
        }
    }

    fun iconView(ctx: Context, resId: Int, sizeDp: Int, tint: Int = MUTED): ImageView {
        return ImageView(ctx).apply {
            setImageResource(resId)
            setColorFilter(tint)
            layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
        }
    }

    fun iconButton(ctx: Context, resId: Int, wDp: Int = 38, hDp: Int = 34, onClick: () -> Unit): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded(CARD_ALT, BORDER, 11, ctx)
            layoutParams = LinearLayout.LayoutParams(dp(ctx, wDp), dp(ctx, hDp))
            addView(iconView(ctx, resId, 18, MUTED))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            pressFeedback(this)
        }
    }

    fun smallButton(
        ctx: Context,
        text: String,
        lime: Boolean = false,
        danger: Boolean = false,
        hDp: Int = 34,
        onClick: () -> Unit,
    ): TextView {
        val fill = when {
            danger -> Color.parseColor("#2A1213")
            lime -> LIME_DIM
            else -> CARD_ALT
        }
        val stroke = when {
            danger -> Color.parseColor("#4A1E20")
            lime -> LIME
            else -> BORDER
        }
        val fg = when {
            danger -> DANGER
            lime -> LIME
            else -> TEXT
        }
        return TextView(ctx).apply {
            this.text = text
            textSize = 12f
            setTextColor(fg)
            typeface = semibold(ctx)
            gravity = Gravity.CENTER
            maxLines = 1
            background = rounded(fill, stroke, 11, ctx)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(ctx, hDp)
            )
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            pressFeedback(this)
        }
    }

    fun bigButton(
        ctx: Context,
        text: String,
        primary: Boolean = false,
        danger: Boolean = false,
        lime: Boolean = false,
        hDp: Int = 44,
        onClick: () -> Unit,
    ): TextView {
        val fill = when {
            danger -> Color.parseColor("#2A1213")
            primary -> LIME
            lime -> LIME_DIM
            else -> CARD_ALT
        }
        val stroke = when {
            danger -> Color.parseColor("#4A1E20")
            primary -> LIME
            lime -> LIME
            else -> BORDER
        }
        val fg = when {
            danger -> DANGER
            primary -> Color.BLACK
            lime -> LIME
            else -> TEXT
        }
        return TextView(ctx).apply {
            this.text = text
            textSize = if (primary && hDp >= 50) 15f else 13.5f
            setTextColor(fg)
            typeface = bold(ctx)
            gravity = Gravity.CENTER
            maxLines = 1
            background = rounded(fill, stroke, RADIUS_CONTROL, ctx)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(ctx, hDp)
            )
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            pressFeedback(this)
        }
    }

    fun statusDot(ctx: Context, color: Int): View {
        return View(ctx).apply {
            val s = dp(ctx, 7)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = dp(ctx, 7) }
            background = rounded(color, color, 99, ctx)
        }
    }
}
