package com.elmoshy.aespeaker.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView

class AeSwitch(
    ctx: Context,
    labelText: String,
    initialChecked: Boolean = false,
    private val compact: Boolean = false,
    var onCheckedChange: (Boolean) -> Unit = {},
) : LinearLayout(ctx) {

    var checked: Boolean = initialChecked
        set(v) {
            if (field != v) {
                field = v
                stateLabel.text = if (v) "ON" else "OFF"
                stateLabel.setTextColor(if (v) Ui.LIME else Ui.MUTED)
                trackView.animateTo(v)
            }
        }

    private val stateLabel: TextView
    private val trackView: SwitchTrackView

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = if (compact) 0 else Ui.dp(ctx, 64)
        val hp = Ui.dp(ctx, 4)
        setPadding(hp, 0, hp, 0)
        isClickable = true
        isFocusable = true

        Ui.pressFeedback(this)

        val titleView = TextView(ctx).apply {
            text = labelText
            textSize = if (compact) 11.5f else 16f
            setTextColor(Ui.TEXT)
            typeface = Ui.semibold(ctx)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        addView(titleView)

        stateLabel = TextView(ctx).apply {
            text = if (initialChecked) "ON" else "OFF"
            textSize = if (compact) 9.5f else 12f
            setTextColor(if (initialChecked) Ui.LIME else Ui.MUTED)
            typeface = Ui.bold(ctx)
            letterSpacing = 0.08f
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = Ui.dp(ctx, if (compact) 7 else 10)
            }
        }
        addView(stateLabel)

        trackView = SwitchTrackView(ctx, initialChecked, compact)
        addView(trackView)

        setOnClickListener {
            if (!isEnabled) return@setOnClickListener
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val next = !checked
            checked = next
            onCheckedChange(next)
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.4f
    }

    private class SwitchTrackView(ctx: Context, initialOn: Boolean, compact: Boolean = false) : View(ctx) {
        private val density = ctx.resources.displayMetrics.density
        private val wPx = ((if (compact) 38f else 56f) * density).toInt()
        private val hPx = ((if (compact) 21f else 32f) * density).toInt()
        private val radius = (if (compact) 10.5f else 16f) * density
        private val thumbR = (if (compact) 8.5f else 12f) * density
        private val pad = (if (compact) 2f else 4f) * density
        private val rect = RectF()
        private val evaluator = ArgbEvaluator()
        private var progress = if (initialOn) 1f else 0f
        private var anim: ValueAnimator? = null

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (initialOn) Ui.LIME else Ui.TRACK_OFF
        }
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (initialOn) Ui.BG else Ui.MUTED
        }

        init {
            layoutParams = LayoutParams(wPx, hPx)
        }

        fun animateTo(on: Boolean) {
            anim?.cancel()
            val end = if (on) 1f else 0f
            anim = ValueAnimator.ofFloat(progress, end).apply {
                duration = Ui.DUR_BASE
                interpolator = OvershootInterpolator(1.2f)
                addUpdateListener {
                    progress = it.animatedValue as Float
                    val clamped = progress.coerceIn(0f, 1f)
                    trackPaint.color = evaluator.evaluate(clamped, Ui.TRACK_OFF, Ui.LIME) as Int
                    thumbPaint.color = evaluator.evaluate(clamped, Ui.MUTED, Ui.BG) as Int
                    invalidate()
                }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            rect.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawRoundRect(rect, radius, radius, trackPaint)
            val startX = pad + thumbR
            val endX = width - pad - thumbR
            val cx = startX + (endX - startX) * progress
            canvas.drawCircle(cx, height / 2f, thumbR, thumbPaint)
        }
    }
}
