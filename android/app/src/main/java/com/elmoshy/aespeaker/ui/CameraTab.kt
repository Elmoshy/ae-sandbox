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
        heroCard.addView(Ui.label(ctx, Lang.t("كاميرا فورية ← صور اللاب"), 16f, Ui.TEXT, bold = true))
        heroCard.addView(Ui.spacer(ctx, 4))
        statusLabel = Ui.label(ctx, Lang.t("جاهز للتصوير والارسال المباشر"), 12f, Ui.MUTED)
        heroCard.addView(statusLabel)
        heroCard.addView(Ui.spacer(ctx, 12))

        val previewWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, Ui.RADIUS_CONTROL, ctx)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 260),
            )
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

        metaLabel = Ui.label(ctx, "", 11f, Ui.MUTED).apply {
            visibility = View.GONE
        }
        heroCard.addView(metaLabel)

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

        captureBtn = Ui.button(ctx, Lang.t("التقاط صورة"), primary = true) {
            if (!uploading) onTakePhoto()
        }
        heroCard.addView(captureBtn)
        heroCard.addView(Ui.spacer(ctx, 8))

        sendBtn = Ui.button(ctx, Lang.t("تاكيد وارسال للاب الان")) {
            sendPending()
        }.apply {
            visibility = View.GONE
            background = Ui.rounded(Ui.LIME_DIM, Ui.LIME, Ui.RADIUS_CONTROL, ctx)
            setTextColor(Ui.LIME)
        }
        heroCard.addView(sendBtn)
        heroCard.addView(Ui.spacer(ctx, 6))

        discardBtn = Ui.button(ctx, Lang.t("مسح الصورة")) {
            if (!uploading) clearPending(deleteFile = true)
        }.apply {
            visibility = View.GONE
            background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, Ui.RADIUS_CONTROL, ctx)
            setTextColor(Ui.DANGER)
        }
        heroCard.addView(discardBtn)
        heroCard.addView(Ui.spacer(ctx, 8))

        lastSavedLabel = Ui.label(ctx, "", 11f, Ui.MUTED)
        heroCard.addView(lastSavedLabel)
        body.addView(heroCard)

        val settingsCard = Ui.card(ctx)
        settingsCard.addView(Ui.label(ctx, Lang.t("اعدادات الحفظ على اللاب"), 15f, Ui.TEXT, bold = true))
        settingsCard.addView(Ui.spacer(ctx, 6))
        settingsCard.addView(Ui.label(ctx, Lang.t("اسم الفولدر جوه Pictures (لو مش موجود بيتعمل لوحده)"), 12f, Ui.MUTED))
        settingsCard.addView(Ui.spacer(ctx, 8))

        folderInput = EditText(ctx).apply {
            hint = "Æ SANDBOX"
            setText(AppState.photoFolder)
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
            background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, Ui.RADIUS_CONTROL, ctx)
            val p = Ui.dp(ctx, 12)
            setPadding(p, p, p, p)
            setSingleLine(true)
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
        settingsCard.addView(Ui.spacer(ctx, 8))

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
        metaLabel.text = Lang.t("الحجم") + ": ${formatSize(file.length())}"
        metaLabel.visibility = View.VISIBLE
        sendBtn.visibility = View.VISIBLE
        sendBtn.text = Lang.t("تاكيد وارسال للاب الان")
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
