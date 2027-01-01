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
import com.elmoshy.aespeaker.R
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
    private val shotMeta: TextView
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
        volLabel = Ui.label(ctx, Lang.t("صوت الويندوز"), 14.5f, Ui.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
        }
        volValue = Ui.mono(ctx, "0%", 19f, Ui.TEXT).apply {
            minWidth = Ui.dp(ctx, 56)
            gravity = Gravity.END
        }
        volHeader.addView(volLabel)
        volHeader.addView(volValue)
        volCard.addView(volHeader)
        volCard.addView(Ui.spacer(ctx, 6))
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
        val divider = Ui.hairline(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 1),
            ).apply {
                topMargin = Ui.dp(ctx, 12)
                bottomMargin = Ui.dp(ctx, 2)
            }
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
        mediaCard.addView(Ui.label(ctx, Lang.t("التحكم في الميديا"), 14.5f, Ui.TEXT, bold = true))
        val mediaRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 38),
            ).apply { topMargin = Ui.dp(ctx, 11) }
        }
        val prevBtn = Ui.smallButton(ctx, Lang.t("السابق"), hDp = 38) { sendMedia("prev") }.apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 38), 1f).apply { marginEnd = Ui.dp(ctx, 7) }
        }
        val playBtn = Ui.smallButton(ctx, Lang.t("تشغيل / إيقاف"), lime = true, hDp = 38) { sendMedia("play_pause") }.apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 38), 1.35f).apply { marginEnd = Ui.dp(ctx, 7) }
        }
        val nextBtn = Ui.smallButton(ctx, Lang.t("التالي"), hDp = 38) { sendMedia("next") }.apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 38), 1f)
        }
        mediaRow.addView(prevBtn)
        mediaRow.addView(playBtn)
        mediaRow.addView(nextBtn)
        mediaCard.addView(mediaRow)
        body.addView(mediaCard)

        val powerCard = Ui.card(ctx)
        powerCard.addView(Ui.label(ctx, Lang.t("تحكم سريع في اللاب"), 14.5f, Ui.TEXT, bold = true))
        val powerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 11) }
        }
        powerRow.addView(powerTile(Lang.t("قفل الشاشة"), false) { sendPower("lock") }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = Ui.dp(ctx, 7)
            }
        })
        powerRow.addView(powerTile(Lang.t("إطفاء الشاشة"), false) { sendPower("screen_off") }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = Ui.dp(ctx, 7)
            }
        })
        powerRow.addView(powerTile(Lang.t("سكون"), true) { sendPower("sleep") }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        powerCard.addView(powerRow)

        val shotRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = Ui.rounded(Ui.LIME, Ui.LIME, Ui.RADIUS_CONTROL, ctx)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 46),
            ).apply { topMargin = Ui.dp(ctx, 10) }
            isClickable = true
            isFocusable = true
            setOnClickListener { takeScreenshot() }
            Ui.pressFeedback(this)
        }
        shotRow.addView(Ui.iconView(ctx, R.drawable.ic_screenshot, 17, android.graphics.Color.BLACK).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 17), Ui.dp(ctx, 17)).apply {
                marginEnd = Ui.dp(ctx, 8)
            }
        })
        shotRow.addView(Ui.label(ctx, Lang.t("سكرين شوت شاشة اللاب"), 14f, android.graphics.Color.BLACK, bold = true))
        powerCard.addView(shotRow)

        val shotInfo = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 10) }
        }
        val shotCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        shotStatus = Ui.label(ctx, Lang.t("الشاشة الأساسية للكمبيوتر"), 11.5f, Ui.TEXT, bold = true)
        shotMeta = Ui.mono(ctx, "", 9.5f, Ui.MUTED).apply {
            setPadding(0, Ui.dp(ctx, 2), 0, 0)
        }
        shotCol.addView(shotStatus)
        shotCol.addView(shotMeta)
        shotInfo.addView(shotCol)
        shotImage = ImageView(ctx).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, 8, ctx)
            layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 58), Ui.dp(ctx, 34))
        }
        shotInfo.addView(shotImage)
        powerCard.addView(shotInfo)
        body.addView(powerCard)

        root = ScrollView(ctx).apply {
            setBackgroundColor(Ui.BG)
            addView(body)
        }
    }

    private fun powerTile(text: String, danger: Boolean, onClick: () -> Unit): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = Ui.rounded(
                if (danger) android.graphics.Color.parseColor("#2A1213") else Ui.CARD_ALT,
                if (danger) android.graphics.Color.parseColor("#4A1E20") else Ui.BORDER,
                12,
                ctx,
            )
            val vp = Ui.dp(ctx, 11)
            val hp = Ui.dp(ctx, 6)
            setPadding(hp, vp, hp, vp)
            addView(Ui.label(ctx, text, 11.5f, if (danger) Ui.DANGER else Ui.TEXT, bold = true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
            })
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            Ui.pressFeedback(this)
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
        shotMeta.text = ""
        thread(name = "ae-shot", isDaemon = true) {
            val res = PhotoClient.screenshot(host)
            Handler(Looper.getMainLooper()).post {
                shotBusy = false
                val bmp = res.bitmap
                if (bmp != null) {
                    shotImage.setImageBitmap(bmp)
                    shotImage.visibility = View.VISIBLE
                    val saved = saveToGallery(bmp)
                    val stamp = SimpleDateFormat("HH:mm", Locale.US).format(Date())
                    shotStatus.text = Lang.t("آخر سكرين شوت") + " " + stamp
                    shotMeta.text = "${bmp.width}×${bmp.height}" +
                        if (saved.isNotBlank()) " · " + Lang.t("اتحفظت في الجاليري") else ""
                } else {
                    shotStatus.text = res.error
                    shotMeta.text = ""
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

    private fun enableAll(v: View, on: Boolean) {
        v.isEnabled = on
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) enableAll(v.getChildAt(i), on)
        }
    }

    fun render() {
        enableAll(root, AppState.connected)
        root.alpha = if (AppState.connected) 1f else 0.4f
        val pct = (AppState.pcVolume * 100).toInt().coerceIn(0, 100)
        volLabel.text = Lang.t("صوت الويندوز") + (if (AppState.pcMuted) " (" + Lang.t("مكتوم") + ")" else "")
        if (!volSlider.isDragging && volSlider.value != pct) volSlider.value = pct
        if (!volSlider.isDragging) updateVolValue(pct)
        if (muteSwitch.checked != AppState.pcMuted) muteSwitch.checked = AppState.pcMuted
    }
}
