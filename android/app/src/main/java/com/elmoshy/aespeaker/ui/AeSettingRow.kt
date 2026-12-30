package com.elmoshy.aespeaker.ui

import com.elmoshy.aespeaker.core.Lang

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.elmoshy.aespeaker.R

class AeSettingRow(
    ctx: Context,
    private val titleText: String,
    initialExpanded: Boolean,
    private val onToggle: (Boolean) -> Unit,
) : LinearLayout(ctx) {

    var expanded: Boolean = initialExpanded
        private set

    private val header: LinearLayout
    private val summaryView: TextView
    private val chevron: ImageView
    val body: LinearLayout
    private var heightAnim: ValueAnimator? = null

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)

        val ripple = RippleDrawable(
            ColorStateList.valueOf(Color.argb(31, 182, 255, 59)),
            null,
            Ui.rounded(Color.WHITE, Color.TRANSPARENT, 10, ctx),
        )
        header = LinearLayout(ctx).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = ripple
            setPaddingRelative(Ui.dp(ctx, 14), 0, Ui.dp(ctx, 14), 0)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(ctx, 52))
        }

        val titleView = TextView(ctx).apply {
            text = titleText
            textSize = 12f
            setTextColor(Ui.MUTED)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        }

        summaryView = TextView(ctx).apply {
            textSize = 13f
            setTextColor(Ui.TEXT)
            typeface = Ui.semibold(ctx)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.END
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = Ui.dp(ctx, 10)
            }
        }

        chevron = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_chevron_down)
            setColorFilter(Ui.MUTED)
            rotation = if (expanded) 180f else 0f
            layoutParams = LayoutParams(Ui.dp(ctx, 16), Ui.dp(ctx, 16)).apply {
                marginStart = Ui.dp(ctx, 6)
            }
        }

        header.addView(titleView)
        header.addView(summaryView)
        header.addView(chevron)
        header.setOnClickListener { toggle() }

        val divider = View(ctx).apply {
            setBackgroundColor(Ui.DIVIDER)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(ctx, 1))
        }

        body = LinearLayout(ctx).apply {
            orientation = VERTICAL
            setPaddingRelative(0, Ui.dp(ctx, 8), 0, Ui.dp(ctx, 10))
            visibility = if (expanded) View.VISIBLE else View.GONE
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        addView(header)
        addView(divider)
        addView(body)
        updateDescription()
    }

    fun setSummary(text: String) {
        summaryView.text = text
        updateDescription()
    }

    private fun updateDescription() {
        val base = titleText + Lang.t("، ") + summaryView.text
        header.contentDescription = if (expanded) base + Lang.t("، مفتوح") else base
    }

    private fun toggle() {
        expanded = !expanded
        onToggle(expanded)
        updateDescription()
        chevron.animate().rotation(if (expanded) 180f else 0f).setDuration(Ui.DUR_NAV).start()
        heightAnim?.cancel()

        if (expanded) {
            body.visibility = View.VISIBLE
            val wSpec = MeasureSpec.makeMeasureSpec(width.coerceAtLeast(Ui.dp(context, 280)), MeasureSpec.EXACTLY)
            val hSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            body.measure(wSpec, hSpec)
            val targetH = body.measuredHeight.coerceAtLeast(1)
            body.layoutParams.height = 0
            heightAnim = ValueAnimator.ofInt(0, targetH).apply {
                duration = Ui.DUR_BASE
                interpolator = DecelerateInterpolator(1.5f)
                addUpdateListener {
                    body.layoutParams.height = it.animatedValue as Int
                    body.requestLayout()
                    if (it.animatedFraction >= 1f) {
                        body.layoutParams.height = LayoutParams.WRAP_CONTENT
                        body.requestLayout()
                    }
                }
                start()
            }
        } else {
            val startH = body.height
            heightAnim = ValueAnimator.ofInt(startH, 0).apply {
                duration = Ui.DUR_BASE
                interpolator = DecelerateInterpolator(1.5f)
                addUpdateListener {
                    val v = it.animatedValue as Int
                    body.layoutParams.height = v
                    body.requestLayout()
                    if (v == 0) {
                        body.visibility = View.GONE
                        body.layoutParams.height = LayoutParams.WRAP_CONTENT
                    }
                }
                start()
            }
        }
    }
}
