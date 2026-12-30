package com.elmoshy.aespeaker.ui

import com.elmoshy.aespeaker.core.Lang

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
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
    private val gainValue: TextView
    private val gainSlider: AeSlider
    private val appsBtn: TextView
    private val micBtn: TextView
    private val vbHint: TextView

    private val pcSettingsRow: AeSettingRow
    private val appsSettingsRow: AeSettingRow
    private val micSettingsRow: AeSettingRow

    private val rates = listOf(16000, 24000, 32000, 44100, 48000)
    private val rateLabels = listOf("16k", "24k", "32k", "44.1k", "48k")
    private val chs = listOf(1, 2)
    private val chLabels = listOf("Mono", "Stereo")
    private val pcBufs = listOf(20, 30, 40, 60, 80, 100)
    private val inBufs = listOf(10, 20, 30, 50)
    private val pcFrames = listOf(5, 10, 20)
    private val micFrames = listOf(10, 20, 40)

    init {
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(ctx, 14)
            setPadding(p, p, p, p)
        }

        val connCard = Ui.card(ctx)
        statusText = Ui.label(ctx, Lang.t("غير متصل"), 15f, Ui.TEXT, bold = true)
        statsText = Ui.label(ctx, Lang.t("اضغط بحث أو اكتب IP الكمبيوتر"), 12f, Ui.MUTED)
        connCard.addView(statusText)
        connCard.addView(Ui.spacer(ctx, 4))
        connCard.addView(statsText)
        connCard.addView(Ui.spacer(ctx, 10))

        ipInput = EditText(ctx).apply {
            hint = Lang.t("مثال: 192.168.1.3")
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
        connectBtn = Ui.button(ctx, Lang.t("اتصال"), primary = true) {
            val svc = StreamService.instance ?: return@button
            if (AppState.connected) svc.disconnect()
            else svc.connectTo(ipInput.text.toString())
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = Ui.dp(ctx, 8)
            }
        }
        val scanBtn = Ui.button(ctx, Lang.t("بحث تلقائي")) {
            AppState.showNotice(Lang.t("جاري البحث عن الكمبيوتر في الشبكة..."))
            thread(name = "ae-scan", isDaemon = true) {
                val found = DiscoveryClient.scan(1000)
                AppState.discovered = found
                if (found.isEmpty()) {
                    AppState.showNotice(Lang.t("لم يتم العثور على سيرفر. تأكد من تشغيل aespeaker-server على اللاب"))
                } else {
                    AppState.showNotice(Lang.t("تم العثور على") + " ${found.size} " + Lang.t("جهاز"))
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
        pcOutCard.addView(Ui.label(ctx, Lang.t("صوت الكمبيوتر → الموبايل"), 15f, Ui.TEXT, bold = true))
        pcOutCard.addView(Ui.label(ctx, Lang.t("بث UDP مباشر عبر WASAPI Loopback بدون VB-CABLE"), 12f, Ui.MUTED))
        pcOutCard.addView(Ui.spacer(ctx, 10))

        pcStreamBtn = Ui.button(ctx, Lang.t("تشغيل صوت اللاب على الموبايل"), primary = true) {
            val svc = StreamService.instance ?: return@button
            if (AppState.streamingPc) svc.stopPcStream() else svc.startPcStream()
        }
        pcOutCard.addView(pcStreamBtn)
        pcOutCard.addView(Ui.spacer(ctx, 6))

        mutePcSwitch = AeSwitch(ctx, Lang.t("كتم سماعة اللاب أثناء البث"), AppState.mutePcWhileStreaming) { checked ->
            StreamService.instance?.setMutePcWhileStreaming(checked)
        }
        pcOutCard.addView(mutePcSwitch)

        val div = View(ctx).apply {
            setBackgroundColor(Ui.DIVIDER)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 1))
        }
        pcOutCard.addView(div)
        pcOutCard.addView(Ui.spacer(ctx, 8))

        val gainHeader = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        gainHeader.addView(Ui.label(ctx, Lang.t("صوت التطبيق على الموبايل"), 12f, Ui.MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        gainValue = Ui.label(ctx, "", 22f, Ui.TEXT, bold = true).apply {
            minWidth = Ui.dp(ctx, 56)
            gravity = Gravity.END
        }
        gainHeader.addView(gainValue)
        pcOutCard.addView(gainHeader)

        val initialGainPct = (AppState.phoneGain * 100 / 1.5f).toInt().coerceIn(0, 100)
        gainSlider = AeSlider(
            ctx = ctx,
            initialValue = initialGainPct,
            onValueChange = { p, fromUser ->
                if (fromUser) StreamService.instance?.setPhoneGain((p / 100f) * 1.5f)
            },
            onValueCommit = { p ->
                StreamService.instance?.setPhoneGain((p / 100f) * 1.5f)
            },
        )
        gainSlider.onValueDisplay = { p -> updateGainValue(p) }
        updateGainValue(initialGainPct)
        pcOutCard.addView(gainSlider)

        pcSettingsRow = AeSettingRow(ctx, Lang.t("إعدادات البث"), AppState.pcExpanded) { open ->
            AppState.pcExpanded = open
            AppState.savePrefs(ctx)
        }
        pcOutCard.addView(pcSettingsRow)
        body.addView(pcOutCard)

        val phoneInCard = Ui.card(ctx)
        phoneInCard.addView(Ui.label(ctx, Lang.t("صوت الموبايل → الكمبيوتر"), 15f, Ui.TEXT, bold = true))
        phoneInCard.addView(Ui.label(ctx, Lang.t("صوت التطبيقات يذهب لسماعة اللاب مباشرة بدون كابل افتراضي"), 12f, Ui.MUTED))
        phoneInCard.addView(Ui.spacer(ctx, 10))

        appsBtn = Ui.button(ctx, Lang.t("مشاركة صوت التطبيقات للكمبيوتر")) {
            val svc = StreamService.instance ?: return@button
            if (AppState.phoneAppsActive) svc.stopAppsCapture() else onRequestAppsCapture()
        }
        phoneInCard.addView(appsBtn)
        appsSettingsRow = AeSettingRow(ctx, Lang.t("إعدادات التطبيقات"), AppState.appsExpanded) { open ->
            AppState.appsExpanded = open
            AppState.savePrefs(ctx)
        }
        phoneInCard.addView(appsSettingsRow)

        phoneInCard.addView(Ui.spacer(ctx, 12))
        micBtn = Ui.button(ctx, Lang.t("تشغيل مايك الموبايل (VB-CABLE)")) {
            val svc = StreamService.instance ?: return@button
            if (AppState.phoneMicActive) svc.stopMicCapture() else onRequestMicPermission()
        }
        phoneInCard.addView(micBtn)
        micSettingsRow = AeSettingRow(ctx, Lang.t("إعدادات المايك"), AppState.micExpanded) { open ->
            AppState.micExpanded = open
            AppState.savePrefs(ctx)
        }
        phoneInCard.addView(micSettingsRow)
        phoneInCard.addView(Ui.spacer(ctx, 6))
        vbHint = Ui.label(ctx, Lang.t("حالة VB-CABLE للمايك: غير معروفة"), 11f, Ui.MUTED)
        phoneInCard.addView(vbHint)
        body.addView(phoneInCard)

        root = ScrollView(ctx).apply {
            setBackgroundColor(Ui.BG)
            addView(body)
        }
        rebuildChips("pc")
        rebuildChips("apps")
        rebuildChips("mic")
        refreshSummary()
    }

    private fun updateGainValue(pct: Int) {
        val txt = "$pct%"
        val sp = SpannableString(txt)
        sp.setSpan(RelativeSizeSpan(0.55f), txt.length - 1, txt.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sp.setSpan(ForegroundColorSpan(Ui.MUTED), txt.length - 1, txt.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        gainValue.text = sp
    }

    private fun rateLabel(rate: Int): String {
        val idx = rates.indexOf(rate)
        return if (idx >= 0) rateLabels[idx] else "${rate / 1000}k"
    }

    private fun chLabel(ch: Int): String = if (ch == 1) "Mono" else "Stereo"

    private fun refreshSummary() {
        pcSettingsRow.setSummary("${rateLabel(AppState.pcRate)} · ${chLabel(AppState.pcChannels)} · ${AppState.pcFrameMs}ms · ${AppState.pcBufMs}ms")
        appsSettingsRow.setSummary("${rateLabel(AppState.appsRate)} · ${chLabel(AppState.appsChannels)} · ${AppState.appsFrameMs}ms · ${AppState.appsBufMs}ms")
        micSettingsRow.setSummary("${rateLabel(AppState.micRate)} · ${chLabel(AppState.micChannels)} · ${AppState.micFrameMs}ms · ${AppState.micBufMs}ms")
    }

    private fun chipRow(title: String, options: List<Pair<String, Boolean>>, onPick: (Int) -> Unit): LinearLayout {
        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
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

    private fun rebuildChips(direction: String) {
        when (direction) {
            "pc" -> {
                val box = pcSettingsRow.body
                box.removeAllViews()
                box.addView(
                    chipRow("Rate", rates.mapIndexed { i, r -> rateLabels[i] to (AppState.pcRate == r) }) { i ->
                        AppState.pcRate = rates[i]
                        AppState.savePrefs(ctx)
                        refreshSummary()
                        rebuildChips("pc")
                    }
                )
                box.addView(
                    chipRow("Channels", chs.mapIndexed { i, c -> chLabels[i] to (AppState.pcChannels == c) }) { i ->
                        AppState.pcChannels = chs[i]
                        AppState.savePrefs(ctx)
                        refreshSummary()
                        rebuildChips("pc")
                    }
                )
                box.addView(
                    chipRow("Frame", pcFrames.map { f -> "${f}ms" to (AppState.pcFrameMs == f) }) { i ->
                        AppState.pcFrameMs = pcFrames[i]
                        AppState.savePrefs(ctx)
                        refreshSummary()
                        rebuildChips("pc")
                    }
                )
                box.addView(
                    chipRow("Jitter Buffer (Phone)", pcBufs.map { b -> "${b}ms" to (AppState.pcBufMs == b) }) { i ->
                        StreamService.instance?.applyPcBuffer(pcBufs[i]) ?: run {
                            AppState.pcBufMs = pcBufs[i]
                            AppState.savePrefs(ctx)
                        }
                        refreshSummary()
                        rebuildChips("pc")
                    }
                )
            }
            "apps" -> {
                val box = appsSettingsRow.body
                box.removeAllViews()
                box.addView(
                    chipRow("Rate", rates.mapIndexed { i, r -> rateLabels[i] to (AppState.appsRate == r) }) { i ->
                        AppState.appsRate = rates[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("apps", AppState.appsRate, AppState.appsChannels, AppState.appsFrameMs, AppState.appsBufMs)
                        refreshSummary()
                        rebuildChips("apps")
                    }
                )
                box.addView(
                    chipRow("Channels", chs.mapIndexed { i, c -> chLabels[i] to (AppState.appsChannels == c) }) { i ->
                        AppState.appsChannels = chs[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("apps", AppState.appsRate, AppState.appsChannels, AppState.appsFrameMs, AppState.appsBufMs)
                        refreshSummary()
                        rebuildChips("apps")
                    }
                )
                box.addView(
                    chipRow("Frame", pcFrames.map { f -> "${f}ms" to (AppState.appsFrameMs == f) }) { i ->
                        AppState.appsFrameMs = pcFrames[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("apps", AppState.appsRate, AppState.appsChannels, AppState.appsFrameMs, AppState.appsBufMs)
                        refreshSummary()
                        rebuildChips("apps")
                    }
                )
                box.addView(
                    chipRow("Render Buffer (PC)", inBufs.map { b -> "${b}ms" to (AppState.appsBufMs == b) }) { i ->
                        AppState.appsBufMs = inBufs[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("apps", AppState.appsRate, AppState.appsChannels, AppState.appsFrameMs, AppState.appsBufMs)
                        refreshSummary()
                        rebuildChips("apps")
                    }
                )
            }
            "mic" -> {
                val box = micSettingsRow.body
                box.removeAllViews()
                box.addView(
                    chipRow("Rate", rates.mapIndexed { i, r -> rateLabels[i] to (AppState.micRate == r) }) { i ->
                        AppState.micRate = rates[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
                        refreshSummary()
                        rebuildChips("mic")
                    }
                )
                box.addView(
                    chipRow("Channels", chs.mapIndexed { i, c -> chLabels[i] to (AppState.micChannels == c) }) { i ->
                        AppState.micChannels = chs[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
                        refreshSummary()
                        rebuildChips("mic")
                    }
                )
                box.addView(
                    chipRow("Frame", micFrames.map { f -> "${f}ms" to (AppState.micFrameMs == f) }) { i ->
                        AppState.micFrameMs = micFrames[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
                        refreshSummary()
                        rebuildChips("mic")
                    }
                )
                box.addView(
                    chipRow("Buffer (PC)", inBufs.map { b -> "${b}ms" to (AppState.micBufMs == b) }) { i ->
                        AppState.micBufMs = inBufs[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
                        refreshSummary()
                        rebuildChips("mic")
                    }
                )
            }
        }
    }

    fun render() {
        when {
            AppState.connected -> {
                statusText.text = Lang.t("متصل بـ") + " ${AppState.pcName.ifBlank { AppState.pcHost }}"
                statusText.setTextColor(Ui.LIME)
                statsText.text = "Ping: ${AppState.rttMs}ms | Buffer: ${AppState.bufferedMs}ms | " + Lang.t("المخرج: سماعات اللاب")
                connectBtn.text = Lang.t("قطع الاتصال")
                connectBtn.background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, Ui.RADIUS_CONTROL, ctx)
                connectBtn.setTextColor(Ui.DANGER)
            }
            AppState.reconnecting -> {
                statusText.text = Lang.t("جاري إعادة الاتصال...")
                statusText.setTextColor(Ui.MUTED)
                statsText.text = Lang.t("محاولة الاتصال بـ") + " ${AppState.pcHost}"
                connectBtn.text = Lang.t("إلغاء")
                connectBtn.background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, Ui.RADIUS_CONTROL, ctx)
                connectBtn.setTextColor(Ui.DANGER)
            }
            else -> {
                statusText.text = Lang.t("غير متصل")
                statusText.setTextColor(Ui.TEXT)
                statsText.text = Lang.t("اضغط بحث تلقائي أو اكتب IP الكمبيوتر")
                connectBtn.text = Lang.t("اتصال")
                connectBtn.background = Ui.rounded(Ui.LIME, Ui.LIME, Ui.RADIUS_CONTROL, ctx)
                connectBtn.setTextColor(android.graphics.Color.BLACK)
            }
        }

        if (ipInput.text.isNullOrBlank() && AppState.pcHost.isNotBlank()) {
            ipInput.setText(AppState.pcHost)
        }

        pcStreamBtn.text = if (AppState.streamingPc) Lang.t("إيقاف بث صوت اللاب") else Lang.t("تشغيل صوت اللاب على الموبايل")
        pcStreamBtn.background = if (AppState.streamingPc) {
            Ui.rounded(android.graphics.Color.parseColor("#301414"), android.graphics.Color.parseColor("#5C2323"), Ui.RADIUS_CONTROL, ctx)
        } else {
            Ui.rounded(Ui.LIME, Ui.LIME, Ui.RADIUS_CONTROL, ctx)
        }
        pcStreamBtn.setTextColor(if (AppState.streamingPc) Ui.DANGER else android.graphics.Color.BLACK)

        val muteOn = AppState.mutePcWhileStreaming || (AppState.streamingPc && AppState.pcMuted)
        if (mutePcSwitch.checked != muteOn) {
            mutePcSwitch.checked = muteOn
        }

        appsBtn.text = if (AppState.phoneAppsActive) Lang.t("إيقاف مشاركة صوت التطبيقات") else Lang.t("مشاركة صوت التطبيقات للكمبيوتر")
        micBtn.text = if (AppState.phoneMicActive) Lang.t("إيقاف مايك الموبايل") else Lang.t("تشغيل مايك الموبايل (VB-CABLE)")
        vbHint.text = if (AppState.hasVbCable) Lang.t("VB-CABLE مثبت (المايك يعمل منفصلا عن السماعة)") else Lang.t("VB-CABLE غير مثبت (صوت التطبيقات واللاب يعملان بدونه)")
        refreshSummary()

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
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = Ui.dp(ctx, 6) }
                discoveredBox.addView(chip)
            }
        }
    }
}
