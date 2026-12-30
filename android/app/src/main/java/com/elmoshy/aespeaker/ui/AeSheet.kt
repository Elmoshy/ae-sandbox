package com.elmoshy.aespeaker.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

class AeSheet(private val activity: Activity) {

    private var overlay: FrameLayout? = null

    fun show(title: String, onSave: () -> Unit = {}, buildBody: (LinearLayout) -> Unit) {
        dismiss()

        val ctx = activity
        val root = FrameLayout(ctx).apply {
            setBackgroundColor(Color.parseColor("#CC000000"))
            isClickable = true
            setOnClickListener { dismiss() }
        }

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Ui.CARD)
                val r = Ui.dpf(ctx, 22f)
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            val hp = Ui.dp(ctx, 16)
            setPadding(hp, Ui.dp(ctx, 8), hp, Ui.dp(ctx, 16))
            isClickable = true
        }

        val handle = View(ctx).apply {
            background = GradientDrawable().apply {
                setColor(Ui.BORDER)
                cornerRadius = Ui.dpf(ctx, 3f)
            }
            layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 40), Ui.dp(ctx, 4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = Ui.dp(ctx, 4)
                bottomMargin = Ui.dp(ctx, 10)
            }
        }
        panel.addView(handle)

        val titleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(Ui.label(ctx, title, 15f, Ui.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val close = TextView(ctx).apply {
            text = "✕"
            textSize = 15f
            setTextColor(Ui.MUTED)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 30), Ui.dp(ctx, 30))
            isClickable = true
            setOnClickListener { dismiss() }
        }
        titleRow.addView(close)
        panel.addView(titleRow)

        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 6) }
        }
        panel.addView(body)
        buildBody(body)

        val save = Ui.bigButton(ctx, com.elmoshy.aespeaker.core.Lang.t("تم"), primary = true, hDp = 46) {
            onSave()
            dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 46),
            ).apply { topMargin = Ui.dp(ctx, 14) }
        }
        panel.addView(save)

        var startY = 0f
        panel.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    false
                }
                MotionEvent.ACTION_UP -> {
                    if (event.rawY - startY > Ui.dpf(ctx, 90f)) {
                        dismiss()
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }

        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
        ).apply { gravity = Gravity.BOTTOM }
        root.addView(panel, lp)
        activity.addContentView(
            root,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        overlay = root

        panel.translationY = Ui.dpf(ctx, 320f)
        panel.animate().translationY(0f).setDuration(Ui.DUR_BASE).start()
        root.alpha = 0f
        root.animate().alpha(1f).setDuration(Ui.DUR_FAST).start()
    }

    fun dismiss() {
        val current = overlay ?: return
        overlay = null
        current.animate().alpha(0f).setDuration(Ui.DUR_FAST).withEndAction {
            (current.parent as? ViewGroup)?.removeView(current)
        }.start()
    }
}
