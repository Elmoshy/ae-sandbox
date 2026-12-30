package com.elmoshy.aespeaker

import com.elmoshy.aespeaker.core.Lang

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.graphics.Color
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.elmoshy.aespeaker.core.AppState
import com.elmoshy.aespeaker.ui.AeBottomBar
import com.elmoshy.aespeaker.ui.AudioTab
import com.elmoshy.aespeaker.ui.CameraTab
import com.elmoshy.aespeaker.ui.ControlTab
import com.elmoshy.aespeaker.ui.KeyboardTab
import com.elmoshy.aespeaker.ui.Ui
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    companion object {
        private const val REQ_APPS = 101
        private const val REQ_MIC = 102
        private const val REQ_NOTIF = 103
        private const val REQ_APPS_MIC = 104
        private const val REQ_CAMERA = 105
        private const val REQ_CAPTURE = 106
        private const val STATE_PENDING_PHOTO = "pending_photo_path"
        private const val STATE_ACTIVE_TAB = "active_tab"
    }

    private lateinit var audioTab: AudioTab
    private lateinit var controlTab: ControlTab
    private lateinit var keyboardTab: KeyboardTab
    private lateinit var cameraTab: CameraTab
    private lateinit var tabContainer: FrameLayout
    private lateinit var bottomBar: AeBottomBar
    private lateinit var statusDot: View
    private lateinit var statusPillText: TextView
    private var pendingPhotoFile: File? = null
    private var activeTab = 0
    private var lastStatusKind = -1

    private val stateListener: () -> Unit = {
        renderHeaderStatus()
        audioTab.render()
        controlTab.render()
        keyboardTab.render()
        cameraTab.render()
        AppState.lastNotice?.let { msg ->
            AppState.lastNotice = null
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        AppState.loadPrefs(this)
        PhotoProvider.cleanupOld(this)
        val savedPhoto = savedInstanceState?.getString(STATE_PENDING_PHOTO)
            ?: getSharedPreferences("aespeaker_v2", Context.MODE_PRIVATE).getString("pendingPhotoPath", null)
        if (!savedPhoto.isNullOrBlank()) pendingPhotoFile = File(savedPhoto)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }

        val svcIntent = Intent(this, StreamService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svcIntent)
        } else {
            startService(svcIntent)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(
                Ui.dp(this@MainActivity, 16),
                Ui.dp(this@MainActivity, 14),
                Ui.dp(this@MainActivity, 16),
                Ui.dp(this@MainActivity, 10),
            )
        }

        val brandCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        brandCol.addView(Ui.label(this, "Æ SANDBOX", 18f, Ui.TEXT, bold = true))
        brandCol.addView(Ui.label(this, "Audio · Control · Live Camera", 10f, Ui.MUTED))
        header.addView(brandCol)

        val langToggle = Ui.label(this, "Æ", 19f, Ui.LIME, bold = true).apply {
            typeface = Ui.display(this@MainActivity)
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = Ui.dp(this@MainActivity, 10)
                marginEnd = Ui.dp(this@MainActivity, 10)
            }
            isClickable = true
            contentDescription = "Æ language"
            setOnClickListener { toggleLanguage() }
        }
        header.addView(langToggle)

        val statusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, Ui.RADIUS_CONTROL, this@MainActivity)
            setPaddingRelative(
                Ui.dp(this@MainActivity, 10),
                Ui.dp(this@MainActivity, 6),
                Ui.dp(this@MainActivity, 10),
                Ui.dp(this@MainActivity, 6),
            )
        }
        statusDot = View(this).apply {
            val s = Ui.dp(this@MainActivity, 7)
            layoutParams = LinearLayout.LayoutParams(s, s).apply {
                marginEnd = Ui.dp(this@MainActivity, 6)
            }
            background = Ui.rounded(Ui.MUTED, Ui.MUTED, 99, this@MainActivity)
        }
        statusPillText = Ui.label(this, Lang.t("غير متصل"), 11f, Ui.MUTED, bold = true)
        statusPill.addView(statusDot)
        statusPill.addView(statusPillText)
        header.addView(statusPill)
        root.addView(header)

        audioTab = AudioTab(
            ctx = this,
            onRequestAppsCapture = { requestAppsCapture() },
            onRequestMicPermission = { requestMicAndStart() },
        )
        controlTab = ControlTab(this)
        keyboardTab = KeyboardTab(this)
        cameraTab = CameraTab(
            ctx = this,
            onTakePhoto = { requestCameraAndCapture() },
        )

        tabContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            addView(audioTab.root)
            addView(controlTab.root)
            addView(keyboardTab.root)
            addView(cameraTab.root)
        }
        root.addView(tabContainer)

        bottomBar = AeBottomBar(
            ctx = this,
            labels = listOf(Lang.t("الصوت"), Lang.t("التحكم"), Lang.t("الكيبورد"), Lang.t("الكاميرا")),
            iconRes = listOf(
                R.drawable.ic_nav_audio,
                R.drawable.ic_nav_control,
                R.drawable.ic_nav_keyboard,
                R.drawable.ic_nav_camera,
            ),
            onSelect = { idx -> selectTab(idx) },
        )
        root.addView(bottomBar)

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bottom = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            bottomBar.setPadding(0, 0, 0, bottom)
            insets
        }

        setContentView(root)
        selectTab(savedInstanceState?.getInt(STATE_ACTIVE_TAB, 0) ?: 0)
        renderHeaderStatus()
    }

    private fun renderHeaderStatus() {
        val kind = when {
            AppState.connected -> 2
            AppState.reconnecting -> 1
            else -> 0
        }
        when (kind) {
            2 -> {
                if (lastStatusKind != 2) {
                    statusDot.background = Ui.rounded(Ui.LIME, Ui.LIME, 99, this)
                    statusPillText.setTextColor(Ui.LIME)
                }
                val name = AppState.pcName.ifBlank { AppState.pcHost.ifBlank { "PC" } }
                val rtt = if (AppState.rttMs > 0) " · ${AppState.rttMs}ms" else ""
                statusPillText.text = "$name$rtt"
            }
            1 -> {
                if (lastStatusKind != 1) {
                    val amber = Color.parseColor("#FFB020")
                    statusDot.background = Ui.rounded(amber, amber, 99, this)
                    statusPillText.setTextColor(amber)
                }
                statusPillText.text = Lang.t("اعادة اتصال")
            }
            else -> {
                if (lastStatusKind != 0) {
                    statusDot.background = Ui.rounded(Ui.MUTED, Ui.MUTED, 99, this)
                    statusPillText.setTextColor(Ui.MUTED)
                }
                statusPillText.text = Lang.t("غير متصل")
            }
        }
        lastStatusKind = kind
    }

    private fun selectTab(idx: Int) {
        activeTab = idx
        audioTab.root.visibility = if (idx == 0) View.VISIBLE else View.GONE
        controlTab.root.visibility = if (idx == 1) View.VISIBLE else View.GONE
        keyboardTab.root.visibility = if (idx == 2) View.VISIBLE else View.GONE
        cameraTab.root.visibility = if (idx == 3) View.VISIBLE else View.GONE
        bottomBar.setSelected(idx)
    }

    private fun requestAppsCapture() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_APPS_MIC)
            return
        }
        openAppsConsent()
    }

    private fun openAppsConsent() {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mgr.createScreenCaptureIntent(), REQ_APPS)
    }

    private fun requestMicAndStart() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            StreamService.instance?.startMicCapture()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
    }

    private fun requestCameraAndCapture() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
            return
        }
        openSystemCamera()
    }

    private fun openSystemCamera() {
        try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val file = File(PhotoProvider.photosDir(this), "SANDBOX_$stamp.jpg")
            pendingPhotoFile = file
            getSharedPreferences("aespeaker_v2", Context.MODE_PRIVATE).edit()
                .putString("pendingPhotoPath", file.absolutePath)
                .apply()
            val uri = PhotoProvider.uriFor(this, file)
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, uri)
                clipData = ClipData.newRawUri("", uri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_CAPTURE)
        } catch (t: Throwable) {
            Toast.makeText(this, Lang.t("تعذر فتح الكاميرا") + ": " + (t.message ?: Lang.t("خطأ")), Toast.LENGTH_LONG).show()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            StreamService.instance?.startMicCapture()
        }
        if (requestCode == REQ_APPS_MIC) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                openAppsConsent()
            } else {
                Toast.makeText(this, Lang.t("لازم تسمح بصلاحية الميكروفون عشان صوت التطبيقات يشتغل"), Toast.LENGTH_LONG).show()
            }
        }
        if (requestCode == REQ_CAMERA) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                openSystemCamera()
            } else {
                Toast.makeText(this, Lang.t("لازم تسمح بصلاحية الكاميرا عشان التصوير يشتغل"), Toast.LENGTH_LONG).show()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_APPS && resultCode == RESULT_OK && data != null) {
            val intent = Intent(this, StreamService::class.java).apply {
                action = StreamService.ACTION_START_APPS
                putExtra(StreamService.EXTRA_RESULT_CODE, resultCode)
                putExtra(StreamService.EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
        }
        if (requestCode == REQ_CAPTURE) {
            val sp = getSharedPreferences("aespeaker_v2", Context.MODE_PRIVATE)
            val savedPath = pendingPhotoFile?.absolutePath ?: sp.getString("pendingPhotoPath", null)
            sp.edit().remove("pendingPhotoPath").apply()
            if (resultCode == RESULT_OK) {
                val f = savedPath?.let { File(it) }
                if (f != null && f.exists() && f.length() > 0L) {
                    selectTab(3)
                    cameraTab.onPhotoCaptured(f)
                } else {
                    Toast.makeText(this, Lang.t("الصورة متحفظتش جرب تصور تاني"), Toast.LENGTH_SHORT).show()
                }
            } else if (!savedPath.isNullOrBlank()) {
                try { File(savedPath).delete() } catch (_: Throwable) {}
                pendingPhotoFile = null
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ACTIVE_TAB, activeTab)
        pendingPhotoFile?.let { outState.putString(STATE_PENDING_PHOTO, it.absolutePath) }
    }

    private fun toggleLanguage() {
        Lang.en = !Lang.en
        AppState.langEn = Lang.en
        AppState.savePrefs(this)
        recreate()
    }

    override fun onStart() {
        super.onStart()
        AppState.addListener(stateListener)
        renderHeaderStatus()
        audioTab.render()
        controlTab.render()
        keyboardTab.render()
        cameraTab.render()
    }

    override fun onStop() {
        AppState.removeListener(stateListener)
        super.onStop()
    }
}
