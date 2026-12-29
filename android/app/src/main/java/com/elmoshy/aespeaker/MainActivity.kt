package com.elmoshy.aespeaker

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import com.elmoshy.aespeaker.core.AppState
import com.elmoshy.aespeaker.ui.AeBottomBar
import com.elmoshy.aespeaker.ui.AudioTab
import com.elmoshy.aespeaker.ui.ControlTab
import com.elmoshy.aespeaker.ui.KeyboardTab
import com.elmoshy.aespeaker.ui.Ui

class MainActivity : Activity() {
    companion object {
        private const val REQ_APPS = 101
        private const val REQ_MIC = 102
        private const val REQ_NOTIF = 103
        private const val REQ_APPS_MIC = 104
    }

    private lateinit var audioTab: AudioTab
    private lateinit var controlTab: ControlTab
    private lateinit var keyboardTab: KeyboardTab
    private lateinit var tabContainer: FrameLayout
    private lateinit var bottomBar: AeBottomBar
    private var activeTab = 0

    private val stateListener: () -> Unit = {
        audioTab.render()
        controlTab.render()
        keyboardTab.render()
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
            setPaddingRelative(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 10))
        }
        header.addView(Ui.label(this, "ÆSpeaker", 19f, Ui.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(Ui.label(this, "v2.0", 12f, Ui.LIME, bold = true))
        root.addView(header)

        audioTab = AudioTab(
            ctx = this,
            onRequestAppsCapture = { requestAppsCapture() },
            onRequestMicPermission = { requestMicAndStart() },
        )
        controlTab = ControlTab(this)
        keyboardTab = KeyboardTab(this)

        tabContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            addView(audioTab.root)
            addView(controlTab.root)
            addView(keyboardTab.root)
        }
        root.addView(tabContainer)

        bottomBar = AeBottomBar(
            ctx = this,
            labels = listOf("الصوت", "تحكم اللاب", "كيبورد مباشر"),
            iconRes = listOf(R.drawable.ic_nav_audio, R.drawable.ic_nav_control, R.drawable.ic_nav_keyboard),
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
        selectTab(0)
    }

    private fun selectTab(idx: Int) {
        activeTab = idx
        audioTab.root.visibility = if (idx == 0) View.VISIBLE else View.GONE
        controlTab.root.visibility = if (idx == 1) View.VISIBLE else View.GONE
        keyboardTab.root.visibility = if (idx == 2) View.VISIBLE else View.GONE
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

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            StreamService.instance?.startMicCapture()
        }
        if (requestCode == REQ_APPS_MIC) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                openAppsConsent()
            } else {
                Toast.makeText(this, "لازم تسمح بصلاحية الميكروفون عشان صوت التطبيقات يشتغل", Toast.LENGTH_LONG).show()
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
    }

    override fun onStart() {
        super.onStart()
        AppState.addListener(stateListener)
        audioTab.render()
        controlTab.render()
        keyboardTab.render()
    }

    override fun onStop() {
        AppState.removeListener(stateListener)
        super.onStop()
    }
}
