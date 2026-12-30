package com.elmoshy.aespeaker.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

class AeMeter(ctx: Context, private val bars: Int = 34) : View(ctx) {
    private val litPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.LIME
        style = Paint.Style.FILL
    }
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.TRACK_OFF
        style = Paint.Style.FILL
    }
    private val rect = RectF()
    private val heights = floatArrayOf(
        0.34f, 0.46f, 0.58f, 0.74f, 0.92f, 1f, 0.84f, 0.66f, 0.5f, 0.38f,
        0.56f, 0.78f, 0.94f, 1f, 0.88f, 0.66f, 0.44f, 0.34f, 0.5f, 0.66f,
        0.84f, 0.94f, 1f, 0.88f, 0.72f, 0.56f, 0.4f, 0.5f, 0.66f, 0.78f,
        0.88f, 0.72f, 0.56f, 0.4f,
    )

    var level: Float = 0.7f
        set(v) {
            val clamped = v.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, Ui.dp(context, 18))
    }

    override fun onDraw(canvas: Canvas) {
        val gap = Ui.dpf(context, 2f)
        val barW = Ui.dpf(context, 3f)
        val h = height.toFloat()
        val lit = (level * bars).toInt().coerceIn(0, bars)
        var x = if (layoutDirection == LAYOUT_DIRECTION_RTL) width - barW else 0f
        for (i in 0 until bars) {
            val frac = heights[i % heights.size]
            val barH = h * frac
            rect.set(x, h - barH, x + barW, h)
            canvas.drawRoundRect(rect, barW / 2f, barW / 2f, if (i < lit) litPaint else dimPaint)
            x += if (layoutDirection == LAYOUT_DIRECTION_RTL) -(barW + gap) else barW + gap
            if (x < -barW || x > width) break
        }
    }

    override fun onRtlPropertiesChanged(layoutDirection: Int) {
        super.onRtlPropertiesChanged(layoutDirection)
        invalidate()
    }

    init {
        setWillNotDraw(false)
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        isClickable = false
    }
}
