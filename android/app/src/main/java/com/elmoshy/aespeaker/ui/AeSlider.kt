package com.elmoshy.aespeaker.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo

class AeSlider(
    ctx: Context,
    initialValue: Int = 70,
    var onValueChange: (value: Int, fromUser: Boolean) -> Unit = { _, _ -> },
    var onValueCommit: (value: Int) -> Unit = {},
) : View(ctx) {

    var value: Int = initialValue.coerceIn(0, 100)
        set(v) {
            val clamped = v.coerceIn(0, 100)
            if (field != clamped) {
                field = clamped
                contentDescription = "$clamped%"
                invalidate()
            }
        }

    var isDragging: Boolean = false
        private set

    private val density = ctx.resources.displayMetrics.density
    private val sp = ctx.resources.displayMetrics.scaledDensity
    private val totalH = 72f * density
    private val trackH = 10f * density
    private val thumbRestR = 15f * density
    private val thumbDragR = 17f * density
    private var currentThumbR = thumbRestR
    private val chipW = 44f * density
    private val chipH = 26f * density
    private val padStart = 18f * density
    private val readoutReserve = 66f * density

    private var showChip = false
    private var lastDispatchMs = 0L
    private var lastTickDecade = initialValue / 10
    private var thumbAnim: ValueAnimator? = null
    private val hideChipRunnable = Runnable {
        showChip = false
        invalidate()
    }

    private val trackRect = RectF()
    private val activeRect = RectF()
    private val chipRect = RectF()

    private val trackOffPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.TRACK_OFF }
    private val trackOnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.LIME }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.BORDER
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(102, Color.red(Ui.MUTED), Color.green(Ui.MUTED), Color.blue(Ui.MUTED))
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val thumbRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.BG }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.TEXT
        setShadowLayer(2f * density, 0f, 1f * density, Color.argb(120, 0, 0, 0))
    }
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.CARD_ALT }
    private val chipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.TEXT
        textSize = 12f * sp
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val readoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.TEXT
        textSize = 28f * sp
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
    }
    private val pctPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.MUTED
        textSize = 13f * sp
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        textAlign = Paint.Align.RIGHT
    }

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "$value%"
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = totalH.toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    private fun trackLeft() = padStart
    private fun trackRight() = (width - readoutReserve).coerceAtLeast(padStart + 40f * density)
    private fun trackWidth() = (trackRight() - trackLeft()).coerceAtLeast(1f)
    private fun thumbX() = trackLeft() + trackWidth() * (value / 100f)

    override fun onDraw(canvas: Canvas) {
        val cy = height * 0.56f
        val left = trackLeft()
        val right = trackRight()
        val tw = right - left
        val halfTrack = trackH / 2f
        val alphaFactor = if (isEnabled) 255 else 76

        trackOffPaint.alpha = alphaFactor
        trackOnPaint.alpha = alphaFactor
        borderPaint.alpha = alphaFactor
        readoutPaint.color = if (isEnabled) Ui.TEXT else Ui.MUTED

        trackRect.set(left, cy - halfTrack, right, cy + halfTrack)
        canvas.drawRoundRect(trackRect, halfTrack, halfTrack, trackOffPaint)

        val tx = left + tw * (value / 100f)
        if (value > 0) {
            activeRect.set(left, cy - halfTrack, tx, cy + halfTrack)
            canvas.drawRoundRect(activeRect, halfTrack, halfTrack, trackOnPaint)
        }
        canvas.drawRoundRect(trackRect, halfTrack, halfTrack, borderPaint)

        val tickTop = cy + halfTrack + 6f * density
        val tickBot = tickTop + 7f * density
        for (i in 0..4) {
            val tickX = left + tw * (i / 4f)
            canvas.drawLine(tickX, tickTop, tickX, tickBot, tickPaint)
        }

        if (isEnabled) {
            val ringR = currentThumbR + 3f * density
            canvas.drawCircle(tx, cy, ringR, thumbRingPaint)
            canvas.drawCircle(tx, cy, currentThumbR, thumbPaint)
        }

        if (showChip && isEnabled) {
            val cx = tx.coerceIn(chipW / 2f + 2f * density, (right - chipW / 2f).coerceAtLeast(chipW / 2f))
            val chipTop = (cy - currentThumbR - chipH - 8f * density).coerceAtLeast(2f * density)
            chipRect.set(cx - chipW / 2f, chipTop, cx + chipW / 2f, chipTop + chipH)
            canvas.drawRoundRect(chipRect, 8f * density, 8f * density, chipPaint)
            canvas.drawRoundRect(chipRect, 8f * density, 8f * density, borderPaint)
            val textY = chipRect.centerY() - (chipTextPaint.descent() + chipTextPaint.ascent()) / 2f
            canvas.drawText("$value%", cx, textY, chipTextPaint)
        }

        val numStr = "$value"
        val rx = width - 16f * density
        val ry = cy + 9f * density
        canvas.drawText("%", width - 2f * density, ry - 1f * density, pctPaint)
        canvas.drawText(numStr, rx, ry, readoutPaint)
    }

    private fun animateThumb(target: Float) {
        thumbAnim?.cancel()
        thumbAnim = ValueAnimator.ofFloat(currentThumbR, target).apply {
            duration = Ui.DUR_FAST
            addUpdateListener {
                currentThumbR = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                removeCallbacks(hideChipRunnable)
                isDragging = true
                showChip = true
                animateThumb(thumbDragR)
                updateFromTouch(event.x, force = true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateFromTouch(event.x, force = false)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                isDragging = false
                animateThumb(thumbRestR)
                onValueCommit(value)
                postDelayed(hideChipRunnable, 800L)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(x: Float, force: Boolean) {
        val ratio = ((x - trackLeft()) / trackWidth()).coerceIn(0f, 1f)
        val next = (ratio * 100f).toInt()
        val decade = next / 10
        if (decade != lastTickDecade) {
            lastTickDecade = decade
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        value = next
        val now = System.currentTimeMillis()
        if (force || now - lastDispatchMs >= 60L) {
            lastDispatchMs = now
            onValueChange(next, true)
        }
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
        if (action == android.R.id.accessibilityActionSetProgress && arguments != null) {
            val target = arguments.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value.toFloat())
            value = target.toInt()
            onValueChange(value, true)
            onValueCommit(value)
            return true
        }
        return super.performAccessibilityAction(action, arguments)
    }
}
