package com.elmoshy.aespeaker.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.elmoshy.aespeaker.StreamService
import com.elmoshy.aespeaker.core.AppState
import com.elmoshy.aespeaker.net.DiscoveryClient
import kotlin.concurrent.thread

class AudioTab(
    private val ctx: Context,
    private val onRequestAppsCapture: () -> Unit,
    private val onRequestMicPermission: () -> Unit,
) {
    val root: ScrollView
    private val statusText: TextView
    private val statsText: TextView
    private val ipInput: EditText
    private val connectBtn: TextView
    private val discoveredBox: LinearLayout
    private val pcStreamBtn: TextView
    private val mutePcSwitch: Switch
    private val appsBtn: TextView
    private val micBtn: TextView
    private val vbHint: TextView

    init {
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(ctx, 14)
            setPadding(p, p, p, p)
        }

        // Connection card
        val connCard = Ui.card(ctx)
        statusText = Ui.label(ctx, "غير متصل", 15f, Ui.TEXT, bold = true)
        statsText = Ui.label(ctx, "اضغط بحث أو اكتب IP الكمبيوتر", 12f, Ui.MUTED)
        connCard.addView(statusText)
        connCard.addView(Ui.spacer(ctx, 4))
        connCard.addView(statsText)
        connCard.addView(Ui.spacer(ctx, 10))

        ipInput = EditText(ctx).apply {
            hint = "مثال: 192.168.1.3"
            setText(AppState.pcHost)
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
            background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, 10, ctx)
            val p = Ui.dp(ctx, 10)
            setPadding(p, p, p, p)
            setSingleLine(true)
        }
        connCard.addView(ipInput)
        connCard.addView(Ui.spacer(ctx, 8))

        val connRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        connectBtn = Ui.button(ctx, "اتصال", primary = true) {
            val svc = StreamService.instance ?: return@button
            if (AppState.connected) svc.disconnect()
            else svc.connectTo(ipInput.text.toString())
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = Ui.dp(ctx, 8)
            }
        }
        val scanBtn = Ui.button(ctx, "بحث تلقائي") {
            AppState.showNotice("جاري البحث عن الكمبيوتر في الشبكة...")
            thread(name = "ae-scan", isDaemon = true) {
                val found = DiscoveryClient.scan(1000)
                AppState.discovered = found
                if (found.isEmpty()) {
                    AppState.showNotice("لم يتم العثور على سيرفر. تأكد من تشغيل aespeaker-server على اللاب")
                } else {
                    AppState.showNotice("تم العثور على ${found.size} جهاز")
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        connRow.addView(connectBtn)
        connRow.addView(scanBtn)
        connCard.addView(connRow)

        discoveredBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        connCard.addView(discoveredBox)
        body.addView(connCard)

        // PC -> Phone Card
        val pcOutCard = Ui.card(ctx)
        pcOutCard.addView(Ui.label(ctx, "صوت الكمبيوتر → الموبايل", 15f, Ui.TEXT, bold = true))
        pcOutCard.addView(Ui.label(ctx, "بث UDP مباشر عبر WASAPI Loopback بدون VB-CABLE", 12f, Ui.MUTED))
        pcOutCard.addView(Ui.spacer(ctx, 10))

        pcStreamBtn = Ui.button(ctx, "تشغيل صوت اللاب على الموبايل", primary = true) {
            val svc = StreamService.instance ?: return@button
            if (AppState.streamingPc) svc.stopPcStream() else svc.startPcStream()
        }
        pcOutCard.addView(pcStreamBtn)
        pcOutCard.addView(Ui.spacer(ctx, 10))

        val muteRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        muteRow.addView(Ui.label(ctx, "كتم سماعة اللاب أثناء البث", 13f, Ui.TEXT).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        mutePcSwitch = Switch(ctx).apply {
            isChecked = AppState.mutePcWhileStreaming
            setOnCheckedChangeListener { _, checked ->
                StreamService.instance?.setMutePcWhileStreaming(checked)
            }
        }
        muteRow.addView(mutePcSwitch)
        pcOutCard.addView(muteRow)

        pcOutCard.addView(Ui.spacer(ctx, 8))
        pcOutCard.addView(Ui.label(ctx, "صوت التطبيق على الموبايل", 12f, Ui.MUTED))
        val gainSeek = SeekBar(ctx).apply {
            max = 150
            progress = (AppState.phoneGain * 100).toInt().coerceIn(0, 150)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) StreamService.instance?.setPhoneGain(p / 100f)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        pcOutCard.addView(gainSeek)
        body.addView(pcOutCard)

        // Phone -> PC Card
        val phoneInCard = Ui.card(ctx)
        phoneInCard.addView(Ui.label(ctx, "صوت الموبايل → الكمبيوتر", 15f, Ui.TEXT, bold = true))
        phoneInCard.addView(Ui.label(ctx, "صوت التطبيقات يذهب لسماعة اللاب مباشرة بدون كابل افتراضي", 12f, Ui.MUTED))
        phoneInCard.addView(Ui.spacer(ctx, 10))

        appsBtn = Ui.button(ctx, "مشاركة صوت التطبيقات للكمبيوتر") {
            val svc = StreamService.instance ?: return@button
            if (AppState.phoneAppsActive) svc.stopAppsCapture() else onRequestAppsCapture()
        }
        phoneInCard.addView(appsBtn)
        phoneInCard.addView(Ui.spacer(ctx, 8))

        micBtn = Ui.button(ctx, "تشغيل مايك الموبايل (VB-CABLE)") {
            val svc = StreamService.instance ?: return@button
            if (AppState.phoneMicActive) svc.stopMicCapture() else onRequestMicPermission()
        }
        phoneInCard.addView(micBtn)
        phoneInCard.addView(Ui.spacer(ctx, 6))
        vbHint = Ui.label(ctx, "حالة VB-CABLE للمايك: غير معروفة", 11f, Ui.MUTED)
        phoneInCard.addView(vbHint)
        body.addView(phoneInCard)

        root = ScrollView(ctx).apply {
            setBackgroundColor(Ui.BG)
            addView(body)
        }
    }

    fun render() {
        if (AppState.connected) {
            statusText.text = "متصل بـ ${AppState.pcName.ifBlank { AppState.pcHost }}"
            statusText.setTextColor(Ui.LIME)
            statsText.text = "Ping: ${AppState.rttMs}ms | Buffer: ${AppState.bufferedMs}ms | المخرج: ${AppState.pcDefaultOutput}"
            connectBtn.text = "قطع الاتصال"
            connectBtn.background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, 12, ctx)
            connectBtn.setTextColor(Ui.DANGER)
        } else {
            statusText.text = "غير متصل"
            statusText.setTextColor(Ui.TEXT)
            statsText.text = "اضغط بحث تلقائي أو اكتب IP الكمبيوتر"
            connectBtn.text = "اتصال"
            connectBtn.background = Ui.rounded(Ui.LIME, Ui.LIME, 12, ctx)
            connectBtn.setTextColor(android.graphics.Color.BLACK)
        }

        if (ipInput.text.isNullOrBlank() && AppState.pcHost.isNotBlank()) {
            ipInput.setText(AppState.pcHost)
        }

        pcStreamBtn.text = if (AppState.streamingPc) "إيقاف بث صوت اللاب" else "تشغيل صوت اللاب على الموبايل"
        pcStreamBtn.background = if (AppState.streamingPc) {
            Ui.rounded(android.graphics.Color.parseColor("#301414"), android.graphics.Color.parseColor("#5C2323"), 12, ctx)
        } else {
            Ui.rounded(Ui.LIME, Ui.LIME, 12, ctx)
        }
        pcStreamBtn.setTextColor(if (AppState.streamingPc) Ui.DANGER else android.graphics.Color.BLACK)

        if (mutePcSwitch.isChecked != AppState.mutePcWhileStreaming) {
            mutePcSwitch.isChecked = AppState.mutePcWhileStreaming
        }

        appsBtn.text = if (AppState.phoneAppsActive) "إيقاف مشاركة صوت التطبيقات" else "مشاركة صوت التطبيقات للكمبيوتر"
        micBtn.text = if (AppState.phoneMicActive) "إيقاف مايك الموبايل" else "تشغيل مايك الموبايل (VB-CABLE)"
        vbHint.text = if (AppState.hasVbCable) "VB-CABLE مثبت (المايك يعمل منفصلا عن السماعة)" else "VB-CABLE غير مثبت (صوت التطبيقات واللاب يعملان بدونه)"

        discoveredBox.removeAllViews()
        val list = AppState.discovered
        if (list.isNotEmpty()) {
            discoveredBox.addView(Ui.spacer(ctx, 8))
            for (pc in list) {
                val chip = Ui.button(ctx, "${pc.name} (${pc.host})") {
                    ipInput.setText(pc.host)
                    StreamService.instance?.connectTo(pc.host, pc.tcpPort)
                }
                chip.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = Ui.dp(ctx, 6) }
                discoveredBox.addView(chip)
            }
        }
    }
}
