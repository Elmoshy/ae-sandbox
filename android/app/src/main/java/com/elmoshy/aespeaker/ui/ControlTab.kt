package com.elmoshy.aespeaker.ui

import com.elmoshy.aespeaker.core.Lang

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.elmoshy.aespeaker.StreamService
import com.elmoshy.aespeaker.core.AppState
import com.elmoshy.aespeaker.net.PhotoClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject
import kotlin.concurrent.thread

class ControlTab(private val ctx: Context) {
    val root: ScrollView
    private val volLabel: TextView
    private val volValue: TextView
    private val volSlider: AeSlider
    private val muteSwitch: AeSwitch
    private val shotImage: ImageView
    private val shotStatus: TextView
    private var shotBusy = false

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
        volLabel = Ui.label(ctx, Lang.t("صوت الويندوز"), 15f, Ui.TEXT, bold = true).apply {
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
        muteSwitch = AeSwitch(ctx, Lang.t("كتم صوت الويندوز"), AppState.pcMuted) { next ->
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
        mediaCard.addView(Ui.label(ctx, Lang.t("التحكم في الميديا"), 15f, Ui.TEXT, bold = true))
        mediaCard.addView(Ui.spacer(ctx, 10))
        val mediaRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val prevBtn = Ui.button(ctx, Lang.t("السابق")) { sendMedia("prev") }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = Ui.dp(ctx, 6) }
        }
        val playBtn = Ui.button(ctx, Lang.t("تشغيل / إيقاف"), primary = true) { sendMedia("play_pause") }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f).apply { marginEnd = Ui.dp(ctx, 6) }
        }
        val nextBtn = Ui.button(ctx, Lang.t("التالي")) { sendMedia("next") }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        mediaRow.addView(prevBtn)
        mediaRow.addView(playBtn)
        mediaRow.addView(nextBtn)
        mediaCard.addView(mediaRow)
        body.addView(mediaCard)

        val powerCard = Ui.card(ctx)
        powerCard.addView(Ui.label(ctx, Lang.t("تحكم سريع في اللاب"), 15f, Ui.TEXT, bold = true))
        powerCard.addView(Ui.spacer(ctx, 10))
        powerCard.addView(Ui.button(ctx, Lang.t("قفل الشاشة (Lock)")) { sendPower("lock") })
        powerCard.addView(Ui.spacer(ctx, 8))
        powerCard.addView(Ui.button(ctx, Lang.t("إطفاء الشاشة فقط")) { sendPower("screen_off") })
        powerCard.addView(Ui.spacer(ctx, 8))
        powerCard.addView(Ui.button(ctx, Lang.t("سكون (Sleep)"), danger = true) { sendPower("sleep") })
        body.addView(powerCard)

        val shotCard = Ui.card(ctx)
        shotCard.addView(Ui.label(ctx, Lang.t("سكرين شوت شاشة اللاب"), 15f, Ui.TEXT, bold = true))
        shotCard.addView(Ui.spacer(ctx, 8))
        shotImage = ImageView(ctx).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        shotCard.addView(shotImage)
        shotCard.addView(Ui.spacer(ctx, 8))
        shotCard.addView(Ui.button(ctx, "Take Screenshot") { takeScreenshot() })
        shotCard.addView(Ui.spacer(ctx, 6))
        shotStatus = Ui.label(ctx, Lang.t("الشاشة الأساسية للكمبيوتر"), 12f, Ui.MUTED)
        shotCard.addView(shotStatus)
        body.addView(shotCard)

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

    private fun takeScreenshot() {
        val host = AppState.pcHost.trim()
        if (host.isEmpty()) {
            shotStatus.text = Lang.t("اتصل باللاب الأول عشان تاخد سكرين شوت")
            return
        }
        if (shotBusy) return
        shotBusy = true
        shotStatus.text = Lang.t("جاري أخذ السكرين شوت...")
        thread(name = "ae-shot", isDaemon = true) {
            val res = PhotoClient.screenshot(host)
            Handler(Looper.getMainLooper()).post {
                shotBusy = false
                val bmp = res.bitmap
                if (bmp != null) {
                    shotImage.setImageBitmap(bmp)
                    shotImage.visibility = View.VISIBLE
                    val saved = saveToGallery(bmp)
                    shotStatus.text = Lang.t("سكرين شوت") + " ${bmp.width}×${bmp.height}" +
                        if (saved.isNotBlank()) " · " + Lang.t("اتحفظت في الجاليري") else " · " + Lang.t("مش قادر يحفظها في الجاليري")
                } else {
                    shotStatus.text = res.error
                }
            }
        }
    }

    private fun saveToGallery(bitmap: android.graphics.Bitmap): String {
        return try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val name = "SANDBOX_shot_$stamp.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Æ SANDBOX")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = ctx.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return ""
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            } ?: return ""
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
            }
            name
        } catch (_: Throwable) {
            ""
        }
    }

    fun render() {
        val pct = (AppState.pcVolume * 100).toInt().coerceIn(0, 100)
        volLabel.text = Lang.t("صوت الويندوز") + (if (AppState.pcMuted) " (" + Lang.t("مكتوم") + ")" else "")
        if (!volSlider.isDragging && volSlider.value != pct) volSlider.value = pct
        if (!volSlider.isDragging) updateVolValue(pct)
        if (muteSwitch.checked != AppState.pcMuted) muteSwitch.checked = AppState.pcMuted
    }
}
