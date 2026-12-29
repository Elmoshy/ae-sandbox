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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.elmoshy.aespeaker.core.AppState
import com.elmoshy.aespeaker.ui.AudioTab
import com.elmoshy.aespeaker.ui.ControlTab
import com.elmoshy.aespeaker.ui.KeyboardTab
import com.elmoshy.aespeaker.ui.Ui

class MainActivity : Activity() {
    companion object {
        private const val REQ_APPS = 101
        private const val REQ_MIC = 102
        private const val REQ_NOTIF = 103
    }

    private lateinit var audioTab: AudioTab
    private lateinit var controlTab: ControlTab
    private lateinit var keyboardTab: KeyboardTab
    private lateinit var tabContainer: FrameLayout
    private lateinit var navButtons: List<TextView>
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
            setPadding(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 10))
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
                1f
            )
            addView(audioTab.root)
            addView(controlTab.root)
            addView(keyboardTab.root)
        }
        root.addView(tabContainer)

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Ui.CARD)
            val p = Ui.dp(this@MainActivity, 8)
            setPadding(p, p, p, p)
        }
        val names = listOf("الصوت", "تحكم اللاب", "كيبورد مباشر")
        navButtons = names.mapIndexed { idx, label ->
            TextView(this).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                minHeight = Ui.dp(this@MainActivity, 44)
                val vp = Ui.dp(this@MainActivity, 10)
                setPadding(0, vp, 0, vp)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { selectTab(idx) }
            }.also { nav.addView(it) }
        }
        root.addView(nav)

        setContentView(root)
        selectTab(0)
    }

    private fun selectTab(idx: Int) {
        activeTab = idx
        audioTab.root.visibility = if (idx == 0) View.VISIBLE else View.GONE
        controlTab.root.visibility = if (idx == 1) View.VISIBLE else View.GONE
        keyboardTab.root.visibility = if (idx == 2) View.VISIBLE else View.GONE
        navButtons.forEachIndexed { i, tv ->
            if (i == idx) {
                tv.background = Ui.rounded(Ui.LIME_DIM, Ui.LIME, 10, this)
                tv.setTextColor(Ui.LIME)
            } else {
                tv.background = null
                tv.setTextColor(Ui.MUTED)
            }
        }
    }

    private fun requestAppsCapture() {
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
