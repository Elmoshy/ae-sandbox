package com.elmoshy.aespeaker.ui

import com.elmoshy.aespeaker.core.Lang

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.BaseInputConnection
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.elmoshy.aespeaker.StreamService
import com.elmoshy.aespeaker.core.AppState
import com.elmoshy.aespeaker.core.DiffEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class KeyboardTab(private val ctx: Context) {
    val root: LinearLayout
    private val statusLine: TextView
    private val input: EditText
    private var previousText = ""
    private var suppressWatcher = false
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    init {
        root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            val p = Ui.dp(ctx, 14)
            setPadding(p, p, p, p)
        }

        val info = Ui.card(ctx)
        info.addView(Ui.label(ctx, Lang.t("الكيبورد المباشر (Live)"), 15f, Ui.TEXT, bold = true))
        info.addView(Ui.spacer(ctx, 4))
        statusLine = Ui.label(ctx, Lang.t("غير متصل"), 12f, Ui.MUTED)
        info.addView(statusLine)
        root.addView(info)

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
            hint = Lang.t("اكتب هنا... كل حرف وكل Backspace هيروح للكمبيوتر فورا")
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
            gravity = Gravity.TOP or Gravity.START
            background = Ui.rounded(Ui.CARD, Ui.BORDER, Ui.RADIUS_CONTROL, ctx)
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
                    if (suppressWatcher || s == null) return
                    if (BaseInputConnection.getComposingSpanStart(s) >= 0) return
                    val current = s.toString()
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

        val clearBtn = Ui.button(ctx, Lang.t("مسح الخانة محليا")) {
            suppressWatcher = true
            previousText = ""
            input.setText("")
            suppressWatcher = false
        }
        root.addView(clearBtn)
    }

    fun render() {
        val err = AppState.lastKeyError
        when {
            !err.isNullOrBlank() -> {
                statusLine.text = err
                statusLine.setTextColor(Ui.DANGER)
            }
            AppState.reconnecting -> {
                statusLine.text = Lang.t("غير متصل — جاري إعادة المحاولة")
                statusLine.setTextColor(Ui.MUTED)
            }
            AppState.connected && AppState.lastKeyAckMs > 0L -> {
                val ts = timeFmt.format(Date(AppState.lastKeyAckMs))
                statusLine.text = Lang.t("متصل") + " · " + Lang.t("آخر إرسال") + " $ts"
                statusLine.setTextColor(Ui.LIME)
            }
            AppState.connected -> {
                statusLine.text = Lang.t("متصل")
                statusLine.setTextColor(Ui.LIME)
            }
            else -> {
                statusLine.text = Lang.t("غير متصل")
                statusLine.setTextColor(Ui.MUTED)
            }
        }
    }
}
