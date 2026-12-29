package com.elmoshy.aespeaker.ui

import android.content.Context
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.elmoshy.aespeaker.StreamService
import com.elmoshy.aespeaker.core.AppState
import org.json.JSONObject

class ControlTab(private val ctx: Context) {
    val root: ScrollView
    private val volLabel: TextView
    private val volSeek: SeekBar
    private val muteBtn: TextView

    init {
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(ctx, 14)
            setPadding(p, p, p, p)
        }

        // Volume card
        val volCard = Ui.card(ctx)
        volLabel = Ui.label(ctx, "صوت الويندوز: 70%", 15f, Ui.TEXT, bold = true)
        volCard.addView(volLabel)
        volCard.addView(Ui.spacer(ctx, 10))
        volSeek = SeekBar(ctx).apply {
            max = 100
            progress = (AppState.pcVolume * 100).toInt().coerceIn(0, 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        volLabel.text = "صوت الويندوز: $p%"
                        StreamService.instance?.sendControl(JSONObject().apply {
                            put("t", "pc_volume")
                            put("level", p / 100.0)
                        })
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        volCard.addView(volSeek)
        volCard.addView(Ui.spacer(ctx, 10))
        muteBtn = Ui.button(ctx, "كتم صوت الويندوز") {
            val next = !AppState.pcMuted
            AppState.pcMuted = next
            StreamService.instance?.sendControl(JSONObject().apply {
                put("t", "pc_mute")
                put("muted", next)
            })
            render()
        }
        volCard.addView(muteBtn)
        body.addView(volCard)

        // Media card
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

        // Power / Session card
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
        volLabel.text = "صوت الويندوز: $pct%${if (AppState.pcMuted) " (مكتوم)" else ""}"
        if (volSeek.progress != pct && !volSeek.isPressed) volSeek.progress = pct
        muteBtn.text = if (AppState.pcMuted) "إلغاء كتم الويندوز" else "كتم صوت الويندوز"
    }
}
