package com.elmoshy.aespeaker.ui

import com.elmoshy.aespeaker.core.Lang

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.elmoshy.aespeaker.core.AppState
import com.elmoshy.aespeaker.net.PhotoClient
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.max

class CameraTab(
    private val ctx: Context,
    private val onTakePhoto: () -> Unit,
) {
    val root: ScrollView
    private val main = Handler(Looper.getMainLooper())
    private val statusLabel: TextView
    private val metaLabel: TextView
    private val previewImage: ImageView
    private val emptyPreview: TextView
    private val progressBar: ProgressBar
    private val sendBtn: TextView
    private val discardBtn: TextView
    private val captureBtn: TextView
    private val autoSwitch: AeSwitch
    private val folderInput: EditText
    private val lastSavedLabel: TextView

    private var pendingFile: File? = null
    private var uploading = false

    init {
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(ctx, 14)
            setPadding(p, p, p, p)
        }

        val heroCard = Ui.card(ctx)
        val heroTop = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroTop.addView(Ui.label(ctx, Lang.t("كاميرا فورية ← صور اللاب"), 16.5f, Ui.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
        })
        metaLabel = Ui.mono(ctx, "", 9.5f, Ui.MUTED)
        heroTop.addView(metaLabel)
        heroCard.addView(heroTop)
        statusLabel = Ui.label(ctx, Lang.t("جاهز للتصوير والارسال المباشر"), 11.5f, Ui.MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 5) }
        }
        heroCard.addView(statusLabel)

        val previewWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, Ui.RADIUS_CONTROL, ctx)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 206),
            ).apply { topMargin = Ui.dp(ctx, 11) }
        }
        emptyPreview = Ui.label(ctx, Lang.t("الصورة هتظهر هنا للمعاينة قبل الارسال"), 13f, Ui.MUTED).apply {
            gravity = Gravity.CENTER
            val p = Ui.dp(ctx, 16)
            setPadding(p, p, p, p)
        }
        previewImage = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT,
            )
        }
        previewWrap.addView(emptyPreview)
        previewWrap.addView(previewImage)
        heroCard.addView(previewWrap)
        heroCard.addView(Ui.spacer(ctx, 8))

        progressBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 6),
            ).apply {
                topMargin = Ui.dp(ctx, 6)
                bottomMargin = Ui.dp(ctx, 4)
            }
        }
        heroCard.addView(progressBar)
        heroCard.addView(Ui.spacer(ctx, 8))

        val actionRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 44),
            ).apply { topMargin = Ui.dp(ctx, 10) }
        }
        captureBtn = Ui.bigButton(ctx, Lang.t("التقاط صورة"), primary = true, hDp = 44) {
            if (!uploading) onTakePhoto()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 44), 1.1f).apply { marginEnd = Ui.dp(ctx, 7) }
        }
        actionRow.addView(captureBtn)

        sendBtn = Ui.bigButton(ctx, Lang.t("تاكيد وارسال"), lime = true, hDp = 44) {
            sendPending()
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 44), 1f).apply { marginEnd = Ui.dp(ctx, 7) }
        }
        actionRow.addView(sendBtn)

        discardBtn = Ui.bigButton(ctx, Lang.t("مسح"), danger = true, hDp = 44) {
            if (!uploading) clearPending(deleteFile = true)
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                Ui.dp(ctx, 44),
            )
            minWidth = Ui.dp(ctx, 62)
        }
        actionRow.addView(discardBtn)
        heroCard.addView(actionRow)

        lastSavedLabel = Ui.mono(ctx, "", 9.5f, Ui.MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 9) }
            maxLines = 1
        }
        heroCard.addView(lastSavedLabel)
        body.addView(heroCard)

        val settingsCard = Ui.card(ctx)
        settingsCard.addView(Ui.label(ctx, Lang.t("اعدادات الحفظ على اللاب"), 14.5f, Ui.TEXT, bold = true))
        val folderRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 10) }
        }
        folderRow.addView(Ui.pill(ctx, "Pictures/"))
        folderRow.addView(LinearLayout(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        folderRow.addView(Ui.label(ctx, Lang.t("اسم الفولدر جوه Pictures (لو مش موجود بيتعمل لوحده)"), 9.5f, Ui.MUTED).apply {
            maxLines = 1
        })
        settingsCard.addView(folderRow)

        folderInput = EditText(ctx).apply {
            hint = "Æ SANDBOX"
            setText(AppState.photoFolder)
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
            textSize = 13f
            background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, Ui.RADIUS_CONTROL, ctx)
            val p = Ui.dp(ctx, 12)
            setPadding(p, p, p, p)
            setSingleLine(true)
            textDirection = android.view.View.TEXT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 8) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val v = s?.toString()?.trim().orEmpty()
                    AppState.photoFolder = v.ifBlank { "Æ SANDBOX" }
                    AppState.savePrefs(ctx)
                }
            })
        }
        settingsCard.addView(folderInput)
        settingsCard.addView(Ui.hairline(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 1),
            ).apply { topMargin = Ui.dp(ctx, 11) }
        })

        autoSwitch = AeSwitch(ctx, Lang.t("ارسال تلقائي فور التصوير"), AppState.photoAutoSend) { on ->
            AppState.photoAutoSend = on
            AppState.savePrefs(ctx)
        }
        settingsCard.addView(autoSwitch)
        body.addView(settingsCard)

        root = ScrollView(ctx).apply {
            setBackgroundColor(Ui.BG)
            addView(body)
        }
    }

    private fun decodePreview(file: File): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val maxDim = max(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (maxDim / sample > 1280) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            val orient = try {
                ExifInterface(file.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } catch (_: Throwable) {
                ExifInterface.ORIENTATION_NORMAL
            }
            val deg = when (orient) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (deg == 0f) {
                raw
            } else {
                val m = Matrix().apply { postRotate(deg) }
                val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
                if (rotated !== raw) raw.recycle()
                rotated
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun formatSize(bytes: Long): String {
        return when {
            bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format(Locale.US, "%d KB", bytes / 1024L)
            else -> "$bytes B"
        }
    }

    private fun clearPending(deleteFile: Boolean) {
        val old = pendingFile
        pendingFile = null
        if (deleteFile && old != null) {
            try { old.delete() } catch (_: Throwable) {}
        }
        previewImage.setImageBitmap(null)
        previewImage.visibility = View.GONE
        emptyPreview.visibility = View.VISIBLE
        metaLabel.visibility = View.GONE
        progressBar.visibility = View.GONE
        progressBar.progress = 0
        sendBtn.visibility = View.GONE
        discardBtn.visibility = View.GONE
        captureBtn.text = Lang.t("التقاط صورة")
        captureBtn.background = Ui.rounded(Ui.LIME, Ui.LIME, Ui.RADIUS_CONTROL, ctx)
        captureBtn.setTextColor(Color.BLACK)
        statusLabel.text = Lang.t("جاهز للتصوير والارسال المباشر")
        statusLabel.setTextColor(Ui.MUTED)
    }

    fun onPhotoCaptured(file: File) {
        pendingFile = file
        metaLabel.text = formatSize(file.length())
        metaLabel.visibility = View.VISIBLE
        sendBtn.visibility = View.VISIBLE
        sendBtn.text = Lang.t("تاكيد وارسال")
        discardBtn.visibility = View.VISIBLE
        captureBtn.text = Lang.t("اعادة تصوير")
        captureBtn.background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, Ui.RADIUS_CONTROL, ctx)
        captureBtn.setTextColor(Ui.TEXT)
        thread(name = "ae-photo-preview", isDaemon = true) {
            val bmp = decodePreview(file)
            main.post {
                if (pendingFile == file && bmp != null) {
                    previewImage.setImageBitmap(bmp)
                    previewImage.visibility = View.VISIBLE
                    emptyPreview.visibility = View.GONE
                }
            }
        }
        if (AppState.photoAutoSend) {
            sendPending()
        } else {
            statusLabel.text = Lang.t("الصورة جاهزة اضغط تاكيد للارسال")
            statusLabel.setTextColor(Ui.LIME)
        }
    }

    private fun sendPending() {
        val file = pendingFile ?: return
        if (uploading) return
        val host = AppState.pcHost.trim()
        if (host.isEmpty()) {
            AppState.showNotice(Lang.t("اتصل بالكمبيوتر اولا من تاب الصوت"))
            statusLabel.text = Lang.t("مفيش IP للكمبيوتر متصل حاليا")
            statusLabel.setTextColor(Ui.DANGER)
            return
        }
        uploading = true
        sendBtn.isEnabled = false
        discardBtn.isEnabled = false
        captureBtn.isEnabled = false
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0
        sendBtn.text = Lang.t("جاري الارسال...")
        statusLabel.text = Lang.t("جاري نقل الصورة للاب...")
        statusLabel.setTextColor(Ui.MUTED)

        val folder = AppState.photoFolder.ifBlank { "Æ SANDBOX" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val filename = "SANDBOX_$stamp.jpg"

        thread(name = "ae-photo-tx", isDaemon = true) {
            var lastPct = -1
            val res = PhotoClient.upload(host, file, folder, filename) { sent, total ->
                val pct = if (total > 0L) ((sent * 100L) / total).toInt().coerceIn(0, 100) else 0
                if (pct != lastPct) {
                    lastPct = pct
                    main.post {
                        progressBar.progress = pct
                        sendBtn.text = Lang.t("جاري الارسال") + " $pct%"
                    }
                }
            }
            main.post {
                uploading = false
                sendBtn.isEnabled = true
                discardBtn.isEnabled = true
                captureBtn.isEnabled = true
                if (res.ok) {
                    val savedFolder = res.folder.ifBlank { folder }
                    try { file.delete() } catch (_: Throwable) {}
                    pendingFile = null
                    progressBar.progress = 100
                    progressBar.visibility = View.GONE
                    statusLabel.text = "تم الارسال والحفظ في Pictures\\$savedFolder"
                    statusLabel.setTextColor(Ui.LIME)
                    lastSavedLabel.text = Lang.t("اخر صورة") + ": ${res.filename}"
                    sendBtn.visibility = View.GONE
                    discardBtn.visibility = View.GONE
                    captureBtn.text = Lang.t("التقاط صورة جديدة")
                    captureBtn.background = Ui.rounded(Ui.LIME, Ui.LIME, Ui.RADIUS_CONTROL, ctx)
                    captureBtn.setTextColor(Color.BLACK)
                    AppState.showNotice(Lang.t("اتحفظت الصورة على اللاب") + ": ${res.filename}")
                } else {
                    progressBar.visibility = View.GONE
                    statusLabel.text = Lang.t("فشل الارسال") + ": ${res.error}"
                    statusLabel.setTextColor(Ui.DANGER)
                    sendBtn.text = Lang.t("اعادة المحاولة")
                }
            }
        }
    }

    fun render() {
        if (autoSwitch.checked != AppState.photoAutoSend) {
            autoSwitch.checked = AppState.photoAutoSend
        }
        if (!uploading && pendingFile == null) {
            if (AppState.pcHost.isBlank()) {
                statusLabel.text = Lang.t("اتصل باللاب الاول عشان الصور توصل")
                statusLabel.setTextColor(Ui.MUTED)
            } else if (statusLabel.text == Lang.t("اتصل باللاب الاول عشان الصور توصل")) {
                statusLabel.text = Lang.t("جاهز للتصوير والارسال المباشر")
                statusLabel.setTextColor(Ui.MUTED)
            }
        }
    }
}
