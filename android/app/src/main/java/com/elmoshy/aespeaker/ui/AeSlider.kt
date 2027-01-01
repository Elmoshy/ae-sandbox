package com.elmoshy.aespeaker.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo

class AeSlider(
    ctx: Context,
    initialValue: Int = 70,
    private val onValueChange: (Int, Boolean) -> Unit = { _, _ -> },
    private val onValueCommit: (Int) -> Unit = {},
) : View(ctx) {

    var onValueDisplay: ((Int) -> Unit)? = null

    var value: Int = initialValue.coerceIn(0, 100)
        set(v) {
            val clamped = v.coerceIn(0, 100)
            if (field == clamped) return
            field = clamped
            contentDescription = "$clamped%"
            onValueDisplay?.invoke(clamped)
            invalidate()
        }

    var isDragging: Boolean = false
        private set

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.TRACK_OFF
        style = Paint.Style.FILL
    }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.LIME
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.BORDER
        style = Paint.Style.STROKE
        strokeWidth = Ui.dpf(ctx, 1f)
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(102, 141, 150, 160)
        style = Paint.Style.FILL
    }
    private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.TEXT
        style = Paint.Style.FILL
    }
    private val thumbRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.BG
        style = Paint.Style.STROKE
        strokeWidth = Ui.dpf(ctx, 2f)
    }

    private val trackRect = RectF()
    private val activeRect = RectF()

    private val insetPx = Ui.dpf(ctx, 24f)
    private val trackH = Ui.dpf(ctx, 8f)
    private val thumbRestR = Ui.dpf(ctx, 10f)
    private val thumbDragR = Ui.dpf(ctx, 12f)
    private val tickW = Ui.dpf(ctx, 2f)
    private val tickH = Ui.dpf(ctx, 6f)
    private val tickGap = Ui.dpf(ctx, 4f)
    private val ticks = intArrayOf(0, 25, 50, 75, 100)

    private var currentThumbR = thumbRestR
    private var lastDispatchMs = 0L
    private var lastHapticBucket = initialValue / 10
    private var thumbAnim: ValueAnimator? = null

    init {
        minimumHeight = Ui.dp(ctx, 56)
        isClickable = true
        isFocusable = true
        contentDescription = "$value%"
        post { onValueDisplay?.invoke(value) }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = Ui.dp(context, 56)
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = resolveSize(desiredH, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    private fun trackLeft(): Float = insetPx
    private fun trackRight(): Float = (width - insetPx).coerceAtLeast(trackLeft() + 1f)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cy = height / 2f
        val left = trackLeft()
        val right = trackRight()
        val r = trackH / 2f

        val trackAlpha = if (isEnabled) 255 else 77
        trackPaint.alpha = trackAlpha
        borderPaint.alpha = trackAlpha
        activePaint.alpha = trackAlpha

        trackRect.set(left, cy - r, right, cy + r)
        canvas.drawRoundRect(trackRect, r, r, trackPaint)
        canvas.drawRoundRect(trackRect, r, r, borderPaint)

        val ratio = value / 100f
        val tx = left + (right - left) * ratio
        if (value > 0) {
            activeRect.set(left, cy - r, tx.coerceAtLeast(left + r), cy + r)
            canvas.drawRoundRect(activeRect, r, r, activePaint)
        }

        val tickTop = cy + r + tickGap
        for (i in ticks.indices) {
            val x = left + (right - left) * (ticks[i] / 100f)
            canvas.drawRect(x - tickW / 2f, tickTop, x + tickW / 2f, tickTop + tickH, tickPaint)
        }

        if (isEnabled) {
            canvas.drawCircle(tx, cy, currentThumbR, thumbFillPaint)
            canvas.drawCircle(tx, cy, currentThumbR, thumbRingPaint)
        }
    }

    private fun animateThumb(toR: Float) {
        thumbAnim?.cancel()
        thumbAnim = ValueAnimator.ofFloat(currentThumbR, toR).apply {
            duration = Ui.DUR_FAST
            addUpdateListener {
                currentThumbR = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun updateFromX(x: Float, forceDispatch: Boolean) {
        val left = trackLeft()
        val right = trackRight()
        val ratio = ((x - left) / (right - left)).coerceIn(0f, 1f)
        val next = (ratio * 100f).toInt().coerceIn(0, 100)
        val changed = next != value
        if (changed) {
            value = next
            val bucket = next / 10
            if (bucket != lastHapticBucket) {
                lastHapticBucket = bucket
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
        val now = System.currentTimeMillis()
        if (forceDispatch || (changed && now - lastDispatchMs >= 60L)) {
            lastDispatchMs = now
            onValueChange(value, true)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                isDragging = true
                animateThumb(thumbDragR)
                updateFromX(event.x, true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateFromX(event.x, false)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                animateThumb(thumbRestR)
                updateFromX(event.x, true)
                onValueCommit(value)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(
            AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,
            0f,
            100f,
            value.toFloat(),
        )
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id && arguments != null) {
            val target = arguments.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value.toFloat())
            value = target.toInt().coerceIn(0, 100)
            onValueChange(value, true)
            onValueCommit(value)
            return true
        }
        return super.performAccessibilityAction(action, arguments)
    }
}
