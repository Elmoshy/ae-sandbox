package com.elmoshy.aespeaker.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

class AeBottomBar(
    ctx: Context,
    private val labels: List<String>,
    private val iconRes: List<Int>,
    private val onSelect: (Int) -> Unit,
) : LinearLayout(ctx) {

    private class NavItem(
        val container: FrameLayout,
        val indicator: View,
        val icon: ImageView,
        val label: TextView,
    )

    private val items = mutableListOf<NavItem>()
    private val argb = ArgbEvaluator()
    private var selectedIndex = -1

    init {
        orientation = VERTICAL
        setBackgroundColor(Ui.CARD)
        layoutDirection = LAYOUT_DIRECTION_LOCALE

        val hairline = View(ctx).apply {
            setBackgroundColor(Ui.DIVIDER)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(ctx, 1))
        }
        addView(hairline)

        val row = LinearLayout(ctx).apply {
            orientation = HORIZONTAL
            layoutDirection = LAYOUT_DIRECTION_LOCALE
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(ctx, 64))
        }

        labels.forEachIndexed { idx, title ->
            val container = FrameLayout(ctx).apply {
                isClickable = true
                isFocusable = true
                setPaddingRelative(Ui.dp(ctx, 2), 0, Ui.dp(ctx, 2), 0)
                background = RippleDrawable(
                    ColorStateList.valueOf(Color.argb(31, 182, 255, 59)),
                    null,
                    Ui.rounded(Color.WHITE, Color.TRANSPARENT, 12, ctx),
                )
                layoutParams = LayoutParams(0, Ui.dp(ctx, 64), 1f)
            }

            val indicator = View(ctx).apply {
                background = GradientDrawable().apply {
                    setColor(Ui.LIME)
                    cornerRadius = Ui.dpf(ctx, 1.5f)
                }
                alpha = 0f
                scaleX = 0.4f
                layoutParams = FrameLayout.LayoutParams(Ui.dp(ctx, 20), Ui.dp(ctx, 3)).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    topMargin = Ui.dp(ctx, 3)
                }
            }

            val content = LinearLayout(ctx).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    topMargin = Ui.dp(ctx, 10)
                }
            }

            val icon = ImageView(ctx).apply {
                setImageResource(iconRes.getOrElse(idx) { iconRes.first() })
                setColorFilter(Ui.MUTED)
                layoutParams = LayoutParams(Ui.dp(ctx, 24), Ui.dp(ctx, 24))
            }

            val label = TextView(ctx).apply {
                text = title
                textSize = 11f
                letterSpacing = 0.02f
                setTextColor(Ui.MUTED)
                gravity = Gravity.CENTER
                maxLines = 1
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = Ui.dp(ctx, 4)
                }
            }

            content.addView(icon)
            content.addView(label)
            container.addView(indicator)
            container.addView(content)
            container.setOnClickListener {
                if (idx != selectedIndex) {
                    setSelected(idx)
                    onSelect(idx)
                }
            }
            items.add(NavItem(container, indicator, icon, label))
            row.addView(container)
        }

        addView(row)
        setSelected(0, animate = false)
    }

    fun setSelected(idx: Int, animate: Boolean = true) {
        if (idx == selectedIndex || idx !in items.indices) return
        val prev = selectedIndex
        selectedIndex = idx

        items.forEachIndexed { i, item ->
            val active = i == idx
            item.container.contentDescription = if (active) "${labels[i]} محدد" else labels[i]
            item.label.setTypeface(
                item.label.typeface,
                if (active) Typeface.BOLD else Typeface.NORMAL,
            )

            if (!animate || (i != idx && i != prev)) {
                val color = if (active) Ui.LIME else Ui.MUTED
                item.label.setTextColor(color)
                item.icon.setColorFilter(color)
                item.indicator.alpha = if (active) 1f else 0f
                item.indicator.scaleX = if (active) 1f else 0.4f
                return@forEachIndexed
            }

            val fromAlpha = if (active) 0f else 1f
            val toAlpha = if (active) 1f else 0f
            val fromScale = if (active) 0.4f else 1f
            val toScale = if (active) 1f else 0.4f
            val fromColor = if (active) Ui.MUTED else Ui.LIME
            val toColor = if (active) Ui.LIME else Ui.MUTED

            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = Ui.DUR_NAV
                interpolator = DecelerateInterpolator(2f)
                addUpdateListener { va ->
                    val t = va.animatedValue as Float
                    item.indicator.alpha = fromAlpha + (toAlpha - fromAlpha) * t
                    item.indicator.scaleX = fromScale + (toScale - fromScale) * t
                    val c = argb.evaluate(t, fromColor, toColor) as Int
                    item.label.setTextColor(c)
                    item.icon.setColorFilter(c)
                }
                start()
            }
        }
    }

    fun setBadge(idx: Int, show: Boolean) {
        val _ignored = idx to show
    }
}
