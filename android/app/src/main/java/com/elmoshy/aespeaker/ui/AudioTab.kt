package com.elmoshy.aespeaker.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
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
    private val mutePcSwitch: AeSwitch
    private val gainSlider: AeSlider
    private val appsBtn: TextView
    private val micBtn: TextView
    private val vbHint: TextView

    private val pcSettingsBox: LinearLayout
    private val appsSettingsBox: LinearLayout
    private val micSettingsBox: LinearLayout

    init {
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(ctx, 14)
            setPadding(p, p, p, p)
        }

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
            background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, Ui.RADIUS_CONTROL, ctx)
            val p = Ui.dp(ctx, 12)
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

        val pcOutCard = Ui.card(ctx)
        pcOutCard.addView(Ui.label(ctx, "صوت الكمبيوتر → الموبايل", 15f, Ui.TEXT, bold = true))
        pcOutCard.addView(Ui.label(ctx, "بث UDP مباشر عبر WASAPI Loopback بدون VB-CABLE", 12f, Ui.MUTED))
        pcOutCard.addView(Ui.spacer(ctx, 10))

        pcStreamBtn = Ui.button(ctx, "تشغيل صوت اللاب على الموبايل", primary = true) {
            val svc = StreamService.instance ?: return@button
            if (AppState.streamingPc) svc.stopPcStream() else svc.startPcStream()
        }
        pcOutCard.addView(pcStreamBtn)
        pcOutCard.addView(Ui.spacer(ctx, 6))

        mutePcSwitch = AeSwitch(ctx, "كتم سماعة اللاب أثناء البث", AppState.mutePcWhileStreaming) { checked ->
            StreamService.instance?.setMutePcWhileStreaming(checked)
        }
        pcOutCard.addView(mutePcSwitch)

        val div = View(ctx).apply {
            setBackgroundColor(Ui.DIVIDER)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 1))
        }
        pcOutCard.addView(div)
        pcOutCard.addView(Ui.spacer(ctx, 8))
        pcOutCard.addView(Ui.label(ctx, "صوت التطبيق على الموبايل", 12f, Ui.MUTED))
        gainSlider = AeSlider(
            ctx = ctx,
            initialValue = (AppState.phoneGain * 100 / 1.5f).toInt().coerceIn(0, 100),
            onValueChange = { p, fromUser ->
                if (fromUser) StreamService.instance?.setPhoneGain((p / 100f) * 1.5f)
            },
            onValueCommit = { p ->
                StreamService.instance?.setPhoneGain((p / 100f) * 1.5f)
            },
        )
        pcOutCard.addView(gainSlider)

        pcSettingsBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        pcOutCard.addView(pcSettingsBox)
        body.addView(pcOutCard)

        val phoneInCard = Ui.card(ctx)
        phoneInCard.addView(Ui.label(ctx, "صوت الموبايل → الكمبيوتر", 15f, Ui.TEXT, bold = true))
        phoneInCard.addView(Ui.label(ctx, "صوت التطبيقات يذهب لسماعة اللاب مباشرة بدون كابل افتراضي", 12f, Ui.MUTED))
        phoneInCard.addView(Ui.spacer(ctx, 10))

        appsBtn = Ui.button(ctx, "مشاركة صوت التطبيقات للكمبيوتر") {
            val svc = StreamService.instance ?: return@button
            if (AppState.phoneAppsActive) svc.stopAppsCapture() else onRequestAppsCapture()
        }
        phoneInCard.addView(appsBtn)
        appsSettingsBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        phoneInCard.addView(appsSettingsBox)

        phoneInCard.addView(Ui.spacer(ctx, 12))
        micBtn = Ui.button(ctx, "تشغيل مايك الموبايل (VB-CABLE)") {
            val svc = StreamService.instance ?: return@button
            if (AppState.phoneMicActive) svc.stopMicCapture() else onRequestMicPermission()
        }
        phoneInCard.addView(micBtn)
        micSettingsBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        phoneInCard.addView(micSettingsBox)
        phoneInCard.addView(Ui.spacer(ctx, 6))
        vbHint = Ui.label(ctx, "حالة VB-CABLE للمايك: غير معروفة", 11f, Ui.MUTED)
        phoneInCard.addView(vbHint)
        body.addView(phoneInCard)

        root = ScrollView(ctx).apply {
            setBackgroundColor(Ui.BG)
            addView(body)
        }
        rebuildSettings()
    }

    private fun chipRow(title: String, options: List<Pair<String, Boolean>>, onPick: (Int) -> Unit): LinearLayout {
        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = Ui.dp(ctx, 8) }
        }
        wrap.addView(Ui.label(ctx, title, 11f, Ui.MUTED))
        wrap.addView(Ui.spacer(ctx, 4))
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        options.forEachIndexed { idx, (label, selected) ->
            row.addView(Ui.optionChip(ctx, label, selected) { onPick(idx) })
        }
        val scroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        wrap.addView(scroll)
        return wrap
    }

    private fun rebuildSettings() {
        val rates = listOf(16000, 24000, 32000, 44100, 48000)
        val rateLabels = listOf("16k", "24k", "32k", "44.1k", "48k")
        val chs = listOf(1, 2)
        val chLabels = listOf("Mono", "Stereo")
        val pcBufs = listOf(20, 30, 40, 60, 80, 100)
        val inBufs = listOf(10, 20, 30, 50)
        val pcFrames = listOf(5, 10, 20)
        val micFrames = listOf(10, 20, 40)

        pcSettingsBox.removeAllViews()
        pcSettingsBox.addView(
            chipRow("جودة بث اللاب (Hz)", rates.mapIndexed { i, r -> rateLabels[i] to (AppState.pcRate == r) }) { i ->
                AppState.pcRate = rates[i]
                AppState.savePrefs(ctx)
                rebuildSettings()
            }
        )
        pcSettingsBox.addView(
            chipRow("القنوات", chs.mapIndexed { i, c -> chLabels[i] to (AppState.pcChannels == c) }) { i ->
                AppState.pcChannels = chs[i]
                AppState.savePrefs(ctx)
                rebuildSettings()
            }
        )
        pcSettingsBox.addView(
            chipRow("Frame / Jitter Buffer", pcFrames.map { f -> "${f}ms" to (AppState.pcFrameMs == f) }) { i ->
                AppState.pcFrameMs = pcFrames[i]
                AppState.savePrefs(ctx)
                rebuildSettings()
            }
        )
        pcSettingsBox.addView(
            chipRow("Jitter Buffer (Phone)", pcBufs.map { b -> "${b}ms" to (AppState.pcBufMs == b) }) { i ->
                StreamService.instance?.applyPcBuffer(pcBufs[i]) ?: run {
                    AppState.pcBufMs = pcBufs[i]
                    AppState.savePrefs(ctx)
                }
                rebuildSettings()
            }
        )

        appsSettingsBox.removeAllViews()
        appsSettingsBox.addView(
            chipRow("صوت التطبيقات (Rate)", rates.mapIndexed { i, r -> rateLabels[i] to (AppState.appsRate == r) }) { i ->
                AppState.appsRate = rates[i]
                AppState.savePrefs(ctx)
                StreamService.instance?.sendAudioInCfg("apps", AppState.appsRate, AppState.appsChannels, AppState.appsFrameMs, AppState.appsBufMs)
                rebuildSettings()
            }
        )
        appsSettingsBox.addView(
            chipRow("Render Buffer (PC)", inBufs.map { b -> "${b}ms" to (AppState.appsBufMs == b) }) { i ->
                AppState.appsBufMs = inBufs[i]
                AppState.savePrefs(ctx)
                StreamService.instance?.sendAudioInCfg("apps", AppState.appsRate, AppState.appsChannels, AppState.appsFrameMs, AppState.appsBufMs)
                rebuildSettings()
            }
        )

        micSettingsBox.removeAllViews()
        micSettingsBox.addView(
            chipRow("المايك (Rate)", rates.mapIndexed { i, r -> rateLabels[i] to (AppState.micRate == r) }) { i ->
                AppState.micRate = rates[i]
                AppState.savePrefs(ctx)
                StreamService.instance?.sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
                rebuildSettings()
            }
        )
        micSettingsBox.addView(
            chipRow("المايك Frame", micFrames.map { f -> "${f}ms" to (AppState.micFrameMs == f) }) { i ->
                AppState.micFrameMs = micFrames[i]
                AppState.savePrefs(ctx)
                StreamService.instance?.sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
                rebuildSettings()
            }
        )
        micSettingsBox.addView(
            chipRow("المايك Buffer (PC)", inBufs.map { b -> "${b}ms" to (AppState.micBufMs == b) }) { i ->
                AppState.micBufMs = inBufs[i]
                AppState.savePrefs(ctx)
                StreamService.instance?.sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
                rebuildSettings()
            }
        )
    }

    fun render() {
        when {
            AppState.connected -> {
                statusText.text = "متصل بـ ${AppState.pcName.ifBlank { AppState.pcHost }}"
                statusText.setTextColor(Ui.LIME)
                statsText.text = "Ping: ${AppState.rttMs}ms | Buffer: ${AppState.bufferedMs}ms | المخرج: ${AppState.pcDefaultOutput}"
                connectBtn.text = "قطع الاتصال"
                connectBtn.background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, Ui.RADIUS_CONTROL, ctx)
                connectBtn.setTextColor(Ui.DANGER)
            }
            AppState.reconnecting -> {
                statusText.text = "جاري إعادة الاتصال..."
                statusText.setTextColor(Ui.MUTED)
                statsText.text = "محاولة الاتصال بـ ${AppState.pcHost}"
                connectBtn.text = "إلغاء"
                connectBtn.background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, Ui.RADIUS_CONTROL, ctx)
                connectBtn.setTextColor(Ui.DANGER)
            }
            else -> {
                statusText.text = "غير متصل"
                statusText.setTextColor(Ui.TEXT)
                statsText.text = "اضغط بحث تلقائي أو اكتب IP الكمبيوتر"
                connectBtn.text = "اتصال"
                connectBtn.background = Ui.rounded(Ui.LIME, Ui.LIME, Ui.RADIUS_CONTROL, ctx)
                connectBtn.setTextColor(android.graphics.Color.BLACK)
            }
        }

        if (ipInput.text.isNullOrBlank() && AppState.pcHost.isNotBlank()) {
            ipInput.setText(AppState.pcHost)
        }

        pcStreamBtn.text = if (AppState.streamingPc) "إيقاف بث صوت اللاب" else "تشغيل صوت اللاب على الموبايل"
        pcStreamBtn.background = if (AppState.streamingPc) {
            Ui.rounded(android.graphics.Color.parseColor("#301414"), android.graphics.Color.parseColor("#5C2323"), Ui.RADIUS_CONTROL, ctx)
        } else {
            Ui.rounded(Ui.LIME, Ui.LIME, Ui.RADIUS_CONTROL, ctx)
        }
        pcStreamBtn.setTextColor(if (AppState.streamingPc) Ui.DANGER else android.graphics.Color.BLACK)

        if (mutePcSwitch.checked != AppState.mutePcWhileStreaming) {
            mutePcSwitch.checked = AppState.mutePcWhileStreaming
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
