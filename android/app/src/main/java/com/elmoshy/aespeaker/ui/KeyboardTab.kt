package com.elmoshy.aespeaker.ui

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.elmoshy.aespeaker.StreamService
import com.elmoshy.aespeaker.core.DiffEngine

/**
 * Real-time keyboard tab: every typed character (Arabic/English) and every
 * backspace fires immediately to the PC over TCP using prefix diffing.
 */
class KeyboardTab(private val ctx: Context) {
    val root: LinearLayout
    private val input: EditText
    private var previousText = ""
    private var suppressWatcher = false

    init {
        root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            val p = Ui.dp(ctx, 14)
            setPadding(p, p, p, p)
        }

        val info = Ui.card(ctx)
        info.addView(Ui.label(ctx, "الكيبورد المباشر (Live)", 15f, Ui.TEXT, bold = true))
        info.addView(Ui.label(ctx, "كل حرف وكل مسح بيسمّع لحظيا داخل النافذة النشطة على الكمبيوتر", 12f, Ui.MUTED))
        root.addView(info)

        // Quick keys strip
        val strip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val keys = listOf(
            "Enter" to { StreamService.instance?.sendNamedKey("enter") },
            "⌫" to { StreamService.instance?.sendKeyBack(1) },
            "Tab" to { StreamService.instance?.sendNamedKey("tab") },
            "Esc" to { StreamService.instance?.sendNamedKey("esc") },
            "Space" to { StreamService.instance?.sendNamedKey("space") },
            "←" to { StreamService.instance?.sendNamedKey("left") },
            "↑" to { StreamService.instance?.sendNamedKey("up") },
            "↓" to { StreamService.instance?.sendNamedKey("down") },
            "→" to { StreamService.instance?.sendNamedKey("right") },
            "Ctrl+A" to { StreamService.instance?.sendCombo("ctrl+a") },
            "Ctrl+C" to { StreamService.instance?.sendCombo("ctrl+c") },
            "Ctrl+V" to { StreamService.instance?.sendCombo("ctrl+v") },
            "Ctrl+Z" to { StreamService.instance?.sendCombo("ctrl+z") },
            "Alt+Tab" to { StreamService.instance?.sendCombo("alt+tab") },
        )
        for ((label, action) in keys) {
            strip.addView(Ui.keyChip(ctx, label) { action() })
        }
        val stripScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
        }
        root.addView(stripScroll)
        root.addView(Ui.spacer(ctx, 10))

        input = EditText(ctx).apply {
            hint = "اكتب هنا... كل حرف وكل Backspace هيروح للكمبيوتر فورا"
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
            gravity = Gravity.TOP or Gravity.START
            background = Ui.rounded(Ui.CARD, Ui.BORDER, 14, ctx)
            val p = Ui.dp(ctx, 14)
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (suppressWatcher) return
                    val current = s?.toString() ?: ""
                    val delta = DiffEngine.diff(previousText, current)
                    previousText = current
                    val svc = StreamService.instance ?: return
                    if (delta.backspaces > 0) svc.sendKeyBack(delta.backspaces)
                    if (delta.inserted.isNotEmpty()) svc.sendKeyText(delta.inserted)
                }
            })
        }
        root.addView(input)
        root.addView(Ui.spacer(ctx, 10))

        val clearBtn = Ui.button(ctx, "مسح الخانة محليا (بدون حذف من الكمبيوتر)") {
            suppressWatcher = true
            previousText = ""
            input.setText("")
            suppressWatcher = false
        }
        root.addView(clearBtn)
    }

    fun render() {
        // Live keyboard stays active without forcing redraws that disturb IME composition.
    }
}
