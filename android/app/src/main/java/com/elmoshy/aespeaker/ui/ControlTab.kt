package com.elmoshy.aespeaker.ui

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.elmoshy.aespeaker.StreamService
import com.elmoshy.aespeaker.core.AppState
import org.json.JSONObject

class ControlTab(private val ctx: Context) {
    val root: ScrollView
    private val volLabel: TextView
    private val volValue: TextView
    private val volSlider: AeSlider
    private val muteSwitch: AeSwitch

    init {
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(ctx, 14)
            setPadding(p, p, p, p)
        }

        val volCard = Ui.card(ctx)
        val volHeader = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        volLabel = Ui.label(ctx, "صوت الويندوز", 15f, Ui.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        volValue = Ui.label(ctx, "", 22f, Ui.TEXT, bold = true).apply {
            minWidth = Ui.dp(ctx, 56)
            gravity = Gravity.END
        }
        volHeader.addView(volLabel)
        volHeader.addView(volValue)
        volCard.addView(volHeader)
        volCard.addView(Ui.spacer(ctx, 4))
        volSlider = AeSlider(
            ctx = ctx,
            initialValue = (AppState.pcVolume * 100).toInt().coerceIn(0, 100),
            onValueChange = { p, fromUser ->
                if (fromUser) {
                    StreamService.instance?.sendControl(JSONObject().apply {
                        put("t", "pc_volume")
                        put("level", p / 100.0)
                    })
                }
            },
            onValueCommit = { p ->
                StreamService.instance?.sendControl(JSONObject().apply {
                    put("t", "pc_volume")
                    put("level", p / 100.0)
                })
            },
        )
        volSlider.onValueDisplay = { p -> updateVolValue(p) }
        updateVolValue((AppState.pcVolume * 100).toInt().coerceIn(0, 100))
        volCard.addView(volSlider)
        val divider = View(ctx).apply {
            setBackgroundColor(Ui.DIVIDER)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 1))
        }
        volCard.addView(divider)
        muteSwitch = AeSwitch(ctx, "كتم صوت الويندوز", AppState.pcMuted) { next ->
            AppState.pcMuted = next
            StreamService.instance?.sendControl(JSONObject().apply {
                put("t", "pc_mute")
                put("muted", next)
            })
            render()
        }
        volCard.addView(muteSwitch)
        body.addView(volCard)

        val mediaCard = Ui.card(ctx)
        mediaCard.addView(Ui.label(ctx, "التحكم في الميديا", 15f, Ui.TEXT, bold = true))
        mediaCard.addView(Ui.spacer(ctx, 10))
        val mediaRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val prevBtn = Ui.button(ctx, "السابق") { sendMedia("prev") }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = Ui.dp(ctx, 6) }
        }
        val playBtn = Ui.button(ctx, "تشغيل / إيقاف", primary = true) { sendMedia("play_pause") }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f).apply { marginEnd = Ui.dp(ctx, 6) }
        }
        val nextBtn = Ui.button(ctx, "التالي") { sendMedia("next") }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        mediaRow.addView(prevBtn)
        mediaRow.addView(playBtn)
        mediaRow.addView(nextBtn)
        mediaCard.addView(mediaRow)
        body.addView(mediaCard)

        val powerCard = Ui.card(ctx)
        powerCard.addView(Ui.label(ctx, "تحكم سريع في اللاب", 15f, Ui.TEXT, bold = true))
        powerCard.addView(Ui.spacer(ctx, 10))
        powerCard.addView(Ui.button(ctx, "قفل الشاشة (Lock)") { sendPower("lock") })
        powerCard.addView(Ui.spacer(ctx, 8))
        powerCard.addView(Ui.button(ctx, "إطفاء الشاشة فقط") { sendPower("screen_off") })
        powerCard.addView(Ui.spacer(ctx, 8))
        powerCard.addView(Ui.button(ctx, "سكون (Sleep)", danger = true) { sendPower("sleep") })
        body.addView(powerCard)

        root = ScrollView(ctx).apply {
            setBackgroundColor(Ui.BG)
            addView(body)
        }
    }

    private fun updateVolValue(pct: Int) {
        val txt = "$pct%"
        val sp = SpannableString(txt)
        sp.setSpan(RelativeSizeSpan(0.55f), txt.length - 1, txt.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sp.setSpan(ForegroundColorSpan(Ui.MUTED), txt.length - 1, txt.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        volValue.text = sp
    }

    private fun sendMedia(action: String) {
        StreamService.instance?.sendControl(JSONObject().apply {
            put("t", "media")
            put("action", action)
        })
    }

    private fun sendPower(action: String) {
        StreamService.instance?.sendControl(JSONObject().apply {
            put("t", "power")
            put("action", action)
        })
    }

    fun render() {
        val pct = (AppState.pcVolume * 100).toInt().coerceIn(0, 100)
        volLabel.text = "صوت الويندوز${if (AppState.pcMuted) " (مكتوم)" else ""}"
        if (!volSlider.isDragging && volSlider.value != pct) volSlider.value = pct
        if (!volSlider.isDragging) updateVolValue(pct)
        if (muteSwitch.checked != AppState.pcMuted) muteSwitch.checked = AppState.pcMuted
    }
}
