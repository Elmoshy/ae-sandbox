package com.elmoshy.aespeaker.ui

import com.elmoshy.aespeaker.core.Lang

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.widget.EditText
import android.widget.GridLayout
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
        val infoRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        infoRow.addView(Ui.pill(ctx, "HID LIVE", lime = true))
        infoRow.addView(LinearLayout(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        infoRow.addView(Ui.label(ctx, Lang.t("الكيبورد المباشر (Live)"), 14.5f, Ui.TEXT, bold = true).apply {
            maxLines = 1
        })
        info.addView(infoRow)
        statusLine = Ui.label(ctx, Lang.t("غير متصل"), 11f, Ui.MUTED, bold = true).apply {
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 7) }
        }
        info.addView(statusLine)
        root.addView(info)

        val chipCard = Ui.card(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = Ui.dp(ctx, 12) }
        }
        val keys = listOf(
            "Enter" to { StreamService.instance?.sendNamedKey("enter") },
            "⌫" to { StreamService.instance?.sendKeyBack(1) },
            "Tab" to { StreamService.instance?.sendNamedKey("tab") },
            "Esc" to { StreamService.instance?.sendNamedKey("esc") },
            "Space" to { StreamService.instance?.sendNamedKey("space") },
            "Ctrl+A" to { StreamService.instance?.sendCombo("ctrl+a") },
            "Ctrl+C" to { StreamService.instance?.sendCombo("ctrl+c") },
            "Ctrl+V" to { StreamService.instance?.sendCombo("ctrl+v") },
            "Ctrl+Z" to { StreamService.instance?.sendCombo("ctrl+z") },
            "Alt+Tab" to { StreamService.instance?.sendCombo("alt+tab") },
            "←" to { StreamService.instance?.sendNamedKey("left") },
            "↑" to { StreamService.instance?.sendNamedKey("up") },
            "↓" to { StreamService.instance?.sendNamedKey("down") },
            "→" to { StreamService.instance?.sendNamedKey("right") },
        )
        val grid = GridLayout(ctx).apply {
            columnCount = 5
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        val gap = Ui.dp(ctx, 6)
        keys.forEachIndexed { idx, pair ->
            val chip = Ui.keyChip(ctx, pair.first) { pair.second() }
            val cell = GridLayout.LayoutParams().apply {
                width = 0
                height = Ui.dp(ctx, 34)
                columnSpec = GridLayout.spec(idx % 5, 1f)
                rowSpec = GridLayout.spec(idx / 5)
                setMargins(gap / 2, gap / 2, gap / 2, gap / 2)
            }
            chip.layoutParams = cell
            chip.gravity = Gravity.CENTER
            grid.addView(chip)
        }
        chipCard.addView(grid)
        root.addView(chipCard)

        input = EditText(ctx).apply {
            hint = Lang.t("اكتب هنا... كل حرف وكل Backspace هيروح للكمبيوتر فورا")
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
            textSize = 13f
            gravity = Gravity.TOP or Gravity.START
            background = Ui.rounded(Ui.CARD, Ui.BORDER, 12, ctx)
            val p = Ui.dp(ctx, 12)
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
        root.addView(LinearLayout(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, Ui.dp(ctx, 10)) })

        val clearBtn = Ui.bigButton(ctx, Lang.t("مسح الخانة محليا"), hDp = 44) {
            suppressWatcher = true
            previousText = ""
            input.setText("")
            suppressWatcher = false
        }
        root.addView(clearBtn)
    }

    private fun enableAll(v: View, on: Boolean) {
        v.isEnabled = on
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) enableAll(v.getChildAt(i), on)
        }
    }

    fun render() {
        enableAll(root, AppState.connected)
        root.alpha = if (AppState.connected) 1f else 0.4f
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
