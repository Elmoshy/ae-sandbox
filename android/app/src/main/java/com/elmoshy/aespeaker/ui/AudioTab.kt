package com.elmoshy.aespeaker.ui

import com.elmoshy.aespeaker.core.Lang

import android.content.Context
import android.graphics.Color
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
import com.elmoshy.aespeaker.R
import com.elmoshy.aespeaker.StreamService
import com.elmoshy.aespeaker.core.AppState
import com.elmoshy.aespeaker.net.DiscoveryClient
import kotlin.concurrent.thread

class AudioTab(
    private val ctx: Context,
    private val sheet: AeSheet,
    private val onRequestAppsCapture: () -> Unit,
    private val onRequestMicPermission: () -> Unit,
) {
    val root: View
    private val statusTitle: TextView
    private val pingPill: TextView
    private val ipPill: TextView
    private val bufPill: TextView
    private val ipInput: EditText
    private val connectBtn: TextView
    private val discoveredBox: LinearLayout
    private val connectedRow: LinearLayout
    private val offlineBox: LinearLayout
    private val outputName: TextView
    private val outputSub: TextView
    private val pcStreamBtn: TextView
    private val muteSwitch: AeSwitch
    private val gainValue: TextView
    private val gainSlider: AeSlider
    private val appsBtn: TextView
    private val micBtn: TextView
    private val appsSummary: TextView
    private val micSummary: TextView
    private val vbHint: TextView
    private val vbPill: TextView
    private val meter: AeMeter
    private val meterText: TextView
    private val streamTileValue: TextView
    private val bufTileValue: TextView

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
            val p = Ui.dp(ctx, 12)
            setPadding(p, p, p, p)
        }

        val connCard = Ui.card(ctx)
        val connTop = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        connTop.addView(Ui.statusDot(ctx, Ui.MUTED).also { dot = it })
        statusTitle = Ui.label(ctx, Lang.t("غير متصل"), 14.5f, Ui.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
        }
        connTop.addView(statusTitle)
        pingPill = Ui.pill(ctx, "—", lime = true)
        connTop.addView(pingPill)
        connCard.addView(connTop)

        connectedRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 10) }
        }
        val addrRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        ipPill = Ui.pill(ctx, "—")
        bufPill = Ui.pill(ctx, "—")
        addrRow.addView(ipPill)
        addrRow.addView(LinearLayout(ctx).apply { layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 7), 1) })
        addrRow.addView(bufPill)
        addrRow.addView(LinearLayout(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        connectBtn = Ui.smallButton(ctx, Lang.t("اتصال"), hDp = 34) { onConnectClicked() }.apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 104), Ui.dp(ctx, 34))
        }
        addrRow.addView(connectBtn)
        addrRow.addView(LinearLayout(ctx).apply { layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 7), 1) })
        addrRow.addView(Ui.iconButton(ctx, R.drawable.ic_refresh) { runScan() })
        connectedRow.addView(addrRow)

        val outTile = Ui.tile(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 9) }
        }
        outTile.addView(Ui.iconView(ctx, R.drawable.ic_volume_on, 20, Ui.LIME))
        val outCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = Ui.dp(ctx, 9)
            }
        }
        outputName = Ui.label(ctx, Lang.t("سماعات اللاب"), 12f, Ui.TEXT, bold = true)
        outputSub = Ui.label(ctx, "", 9.5f, Ui.MUTED)
        outCol.addView(outputName)
        outCol.addView(outputSub)
        outTile.addView(outCol)
        connectedRow.addView(outTile)
        connCard.addView(connectedRow)

        offlineBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 10) }
        }
        ipInput = EditText(ctx).apply {
            hint = Lang.t("مثال: 192.168.1.3")
            setText(AppState.pcHost)
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
            textSize = 13f
            background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, Ui.RADIUS_CONTROL, ctx)
            val p = Ui.dp(ctx, 12)
            setPadding(p, p, p, p)
            setSingleLine(true)
            textDirection = android.view.View.TEXT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
        }
        offlineBox.addView(ipInput)
        val scanRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 8) }
        }
        scanRow.addView(Ui.bigButton(ctx, Lang.t("اتصال"), primary = true, hDp = 40) { onConnectClicked() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 40), 1f).apply { marginEnd = Ui.dp(ctx, 8) }
        })
        scanRow.addView(Ui.bigButton(ctx, Lang.t("بحث تلقائي"), hDp = 40) { runScan() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 40), 1f)
        })
        offlineBox.addView(scanRow)
        discoveredBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        offlineBox.addView(discoveredBox)
        connCard.addView(offlineBox)
        body.addView(connCard)

        val mainCard = Ui.card(ctx)
        mainCard.addView(Ui.eyebrow(ctx, "MASTER DOWNLINK · WASAPI"))
        mainCard.addView(LinearLayout(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, Ui.dp(ctx, 5)) })
        mainCard.addView(Ui.label(ctx, Lang.t("صوت الكمبيوتر → الموبايل"), 16f, Ui.TEXT, bold = true))
        mainCard.addView(LinearLayout(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, Ui.dp(ctx, 3)) })
        mainCard.addView(Ui.label(ctx, Lang.t("بث UDP مباشر عبر WASAPI Loopback بدون VB-CABLE"), 10.5f, Ui.MUTED))

        val meterRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 11) }
        }
        meterRow.addView(Ui.pill(ctx, "LIVE UDP", lime = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = Ui.dp(ctx, 10) }
        })
        meter = AeMeter(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 18), 1f)
            level = 0f
        }
        meterRow.addView(meter)
        meterText = Ui.mono(ctx, "—", 9.5f, Ui.MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = Ui.dp(ctx, 10) }
        }
        meterRow.addView(meterText)
        mainCard.addView(meterRow)

        pcStreamBtn = Ui.bigButton(ctx, Lang.t("تشغيل صوت اللاب على الموبايل"), primary = true, hDp = 50) {
            val svc = StreamService.instance ?: return@bigButton
            if (AppState.streamingPc) svc.stopPcStream() else svc.startPcStream()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 50),
            ).apply { topMargin = Ui.dp(ctx, 10) }
        }
        mainCard.addView(pcStreamBtn)

        val tilesRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 10) }
        }
        val bufTile = Ui.tile(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = Ui.dp(ctx, 7)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { openBufferSheet() }
            Ui.pressFeedback(this)
        }
        bufTile.addView(tileKeyRow("BUFFER"))
        bufTileValue = Ui.tileValue(ctx, "—")
        bufTile.addView(bufTileValue)
        tilesRow.addView(bufTile)

        val streamTile = Ui.tile(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = Ui.dp(ctx, 7)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { openStreamSheet() }
            Ui.pressFeedback(this)
        }
        streamTile.addView(tileKeyRow(Lang.t("البث")))
        streamTileValue = Ui.tileValue(ctx, "—")
        streamTile.addView(streamTileValue)
        tilesRow.addView(streamTile)

        val muteTile = Ui.tile(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.25f)
        }
        muteTile.addView(Ui.tileKey(ctx, Lang.t("كتم السماعة")))
        muteSwitch = AeSwitch(ctx, "", AppState.mutePcWhileStreaming, compact = true, onCheckedChange = { checked ->
            StreamService.instance?.setMutePcWhileStreaming(checked)
        }).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 2) }
        }
        muteTile.addView(muteSwitch)
        tilesRow.addView(muteTile)
        mainCard.addView(tilesRow)

        val gainRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 12) }
        }
        gainRow.addView(Ui.label(ctx, Lang.t("صوت التطبيق على الموبايل"), 11.5f, Ui.MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        gainValue = Ui.mono(ctx, "0%", 17f, Ui.TEXT).apply {
            minWidth = Ui.dp(ctx, 48)
            gravity = Gravity.END
        }
        gainRow.addView(gainValue)
        mainCard.addView(gainRow)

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
        mainCard.addView(gainSlider)
        body.addView(mainCard)

        val phoneCard = Ui.card(ctx)
        val phoneTop = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        phoneTop.addView(Ui.label(ctx, Lang.t("صوت الموبايل → الكمبيوتر"), 14.5f, Ui.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
        })
        vbPill = Ui.pill(ctx, "VB-CABLE", lime = true)
        phoneTop.addView(vbPill)
        phoneCard.addView(phoneTop)

        val minisRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 11) }
        }
        val appsMini = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, 12, ctx)
            val hp = Ui.dp(ctx, 10)
            val vp = Ui.dp(ctx, 10)
            setPadding(hp, vp, hp, vp)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = Ui.dp(ctx, 8)
            }
        }
        val appsHead = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setOnClickListener { openAppsSheet() }
            Ui.pressFeedback(this)
        }
        appsHead.addView(Ui.label(ctx, Lang.t("إعدادات التطبيقات"), 11.5f, Ui.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
        })
        appsHead.addView(Ui.label(ctx, "⌄", 13f, Ui.MUTED))
        appsMini.addView(appsHead)
        appsSummary = Ui.mono(ctx, "—", 9.5f, Ui.MUTED)
        appsMini.addView(appsSummary)
        appsBtn = Ui.smallButton(ctx, Lang.t("مشاركة صوت التطبيقات"), hDp = 34) {
            val svc = StreamService.instance ?: return@smallButton
            if (AppState.phoneAppsActive) svc.stopAppsCapture() else onRequestAppsCapture()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 34),
            ).apply { topMargin = Ui.dp(ctx, 7) }
        }
        appsMini.addView(appsBtn)
        minisRow.addView(appsMini)

        val micMini = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, 12, ctx)
            val hp = Ui.dp(ctx, 10)
            val vp = Ui.dp(ctx, 10)
            setPadding(hp, vp, hp, vp)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val micHead = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setOnClickListener { openMicSheet() }
            Ui.pressFeedback(this)
        }
        micHead.addView(Ui.label(ctx, Lang.t("إعدادات المايك"), 11.5f, Ui.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
        })
        micHead.addView(Ui.label(ctx, "⌄", 13f, Ui.MUTED))
        micMini.addView(micHead)
        micSummary = Ui.mono(ctx, "—", 9.5f, Ui.MUTED)
        micMini.addView(micSummary)
        micBtn = Ui.smallButton(ctx, Lang.t("مايك الموبايل (VB-CABLE)"), hDp = 34) {
            val svc = StreamService.instance ?: return@smallButton
            if (AppState.phoneMicActive) svc.stopMicCapture() else onRequestMicPermission()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 34),
            ).apply { topMargin = Ui.dp(ctx, 7) }
        }
        micMini.addView(micBtn)
        minisRow.addView(micMini)
        phoneCard.addView(minisRow)

        vbHint = Ui.label(ctx, "", 10f, Ui.MUTED).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 9) }
        }
        phoneCard.addView(vbHint)
        body.addView(phoneCard)

        val heightDp = ctx.resources.displayMetrics.heightPixels / ctx.resources.displayMetrics.density
        if (heightDp >= 780f) {
            root = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Ui.BG)
                addView(body, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                ))
            }
            phoneCard.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ).apply { bottomMargin = Ui.dp(ctx, 12) }
        } else {
            root = ScrollView(ctx).apply {
                setBackgroundColor(Ui.BG)
                addView(body)
            }
        }
        refreshSummary()
    }

    private lateinit var dot: View

    private fun onConnectClicked() {
        val svc = StreamService.instance ?: return
        if (AppState.connected || AppState.reconnecting) svc.disconnect()
        else svc.connectTo(ipInput.text.toString())
    }

    private fun runScan() {
        AppState.showNotice(Lang.t("جاري البحث عن الكمبيوتر في الشبكة..."))
        thread(name = "ae-scan", isDaemon = true) {
            val found = DiscoveryClient.scan(1000)
            AppState.discovered = found
            val tethered = com.elmoshy.aespeaker.net.UsbTether.preferred(found)
            if (tethered != null) {
                AppState.showNotice(Lang.t("لقيت أكتر من جهاز — بختار اللي على USB تذرينج") + ": " + tethered.name)
                StreamService.instance?.connectTo(tethered.host, tethered.tcpPort)
            } else if (found.isEmpty()) {
                AppState.showNotice(Lang.t("لم يتم العثور على سيرفر. تأكد من تشغيل aespeaker-server على اللاب"))
            } else {
                AppState.showNotice(Lang.t("تم العثور على") + " ${found.size} " + Lang.t("جهاز"))
            }
        }
    }

    private fun tileKeyRow(text: String): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(Ui.tileKey(ctx, text))
            addView(LinearLayout(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            addView(Ui.label(ctx, "⌄", 12f, Ui.MUTED))
        }
    }

    private fun openStreamSheet() {
        sheet.show(Lang.t("البث")) { body ->
            rebuildChips("pc", body)
        }
    }

    private fun openBufferSheet() {
        sheet.show("BUFFER") { body ->
            body.addView(
                chipRow("Jitter Buffer (Phone)", pcBufs.map { b -> "${b}ms" to (AppState.pcBufMs == b) }) { i ->
                    StreamService.instance?.applyPcBuffer(pcBufs[i]) ?: run {
                        AppState.pcBufMs = pcBufs[i]
                        AppState.savePrefs(ctx)
                    }
                    refreshSummary()
                    sheet.dismiss()
                }
            )
        }
    }

    private fun openAppsSheet() {
        sheet.show(Lang.t("إعدادات التطبيقات")) { body ->
            rebuildChips("apps", body)
        }
    }

    private fun openMicSheet() {
        sheet.show(Lang.t("إعدادات المايك")) { body ->
            rebuildChips("mic", body)
        }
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
        val pc = "${rateLabel(AppState.pcRate)} · ${chLabel(AppState.pcChannels)}"
        streamTileValue.text = pc
        bufTileValue.text = "${AppState.pcBufMs}ms"
        appsSummary.text = "${rateLabel(AppState.appsRate)} · ${chLabel(AppState.appsChannels)} · ${AppState.appsFrameMs}ms"
        micSummary.text = "${rateLabel(AppState.micRate)} · ${chLabel(AppState.micChannels)} · ${AppState.micFrameMs}ms"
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

    private fun rebuildChips(direction: String, box: LinearLayout) {
        when (direction) {
            "pc" -> {
                box.removeAllViews()
                box.addView(
                    chipRow("Rate", rates.mapIndexed { i, r -> rateLabels[i] to (AppState.pcRate == r) }) { i ->
                        AppState.pcRate = rates[i]
                        AppState.savePrefs(ctx)
                        refreshSummary()
                        rebuildChips("pc", box)
                    }
                )
                box.addView(
                    chipRow("Channels", chs.mapIndexed { i, c -> chLabels[i] to (AppState.pcChannels == c) }) { i ->
                        AppState.pcChannels = chs[i]
                        AppState.savePrefs(ctx)
                        refreshSummary()
                        rebuildChips("pc", box)
                    }
                )
                box.addView(
                    chipRow("Frame", pcFrames.map { f -> "${f}ms" to (AppState.pcFrameMs == f) }) { i ->
                        AppState.pcFrameMs = pcFrames[i]
                        AppState.savePrefs(ctx)
                        refreshSummary()
                        rebuildChips("pc", box)
                    }
                )
                box.addView(
                    chipRow("Jitter Buffer (Phone)", pcBufs.map { b -> "${b}ms" to (AppState.pcBufMs == b) }) { i ->
                        StreamService.instance?.applyPcBuffer(pcBufs[i]) ?: run {
                            AppState.pcBufMs = pcBufs[i]
                            AppState.savePrefs(ctx)
                        }
                        refreshSummary()
                        rebuildChips("pc", box)
                    }
                )
            }
            "apps" -> {
                box.removeAllViews()
                box.addView(
                    chipRow("Rate", rates.mapIndexed { i, r -> rateLabels[i] to (AppState.appsRate == r) }) { i ->
                        AppState.appsRate = rates[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("apps", AppState.appsRate, AppState.appsChannels, AppState.appsFrameMs, AppState.appsBufMs)
                        refreshSummary()
                        rebuildChips("apps", box)
                    }
                )
                box.addView(
                    chipRow("Channels", chs.mapIndexed { i, c -> chLabels[i] to (AppState.appsChannels == c) }) { i ->
                        AppState.appsChannels = chs[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("apps", AppState.appsRate, AppState.appsChannels, AppState.appsFrameMs, AppState.appsBufMs)
                        refreshSummary()
                        rebuildChips("apps", box)
                    }
                )
                box.addView(
                    chipRow("Frame", pcFrames.map { f -> "${f}ms" to (AppState.appsFrameMs == f) }) { i ->
                        AppState.appsFrameMs = pcFrames[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("apps", AppState.appsRate, AppState.appsChannels, AppState.appsFrameMs, AppState.appsBufMs)
                        refreshSummary()
                        rebuildChips("apps", box)
                    }
                )
                box.addView(
                    chipRow("Render Buffer (PC)", inBufs.map { b -> "${b}ms" to (AppState.appsBufMs == b) }) { i ->
                        AppState.appsBufMs = inBufs[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("apps", AppState.appsRate, AppState.appsChannels, AppState.appsFrameMs, AppState.appsBufMs)
                        refreshSummary()
                        rebuildChips("apps", box)
                    }
                )
            }
            "mic" -> {
                box.removeAllViews()
                box.addView(
                    chipRow("Rate", rates.mapIndexed { i, r -> rateLabels[i] to (AppState.micRate == r) }) { i ->
                        AppState.micRate = rates[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
                        refreshSummary()
                        rebuildChips("mic", box)
                    }
                )
                box.addView(
                    chipRow("Channels", chs.mapIndexed { i, c -> chLabels[i] to (AppState.micChannels == c) }) { i ->
                        AppState.micChannels = chs[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
                        refreshSummary()
                        rebuildChips("mic", box)
                    }
                )
                box.addView(
                    chipRow("Frame", micFrames.map { f -> "${f}ms" to (AppState.micFrameMs == f) }) { i ->
                        AppState.micFrameMs = micFrames[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
                        refreshSummary()
                        rebuildChips("mic", box)
                    }
                )
                box.addView(
                    chipRow("Buffer (PC)", inBufs.map { b -> "${b}ms" to (AppState.micBufMs == b) }) { i ->
                        AppState.micBufMs = inBufs[i]
                        AppState.savePrefs(ctx)
                        StreamService.instance?.sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
                        refreshSummary()
                        rebuildChips("mic", box)
                    }
                )
            }
        }
    }

    fun render() {
        val connected = AppState.connected || AppState.reconnecting
        connectedRow.visibility = if (connected) View.VISIBLE else View.GONE
        offlineBox.visibility = if (connected) View.GONE else View.VISIBLE

        when {
            AppState.connected -> {
                statusTitle.text = Lang.t("متصل بـ") + " " + AppState.pcName.ifBlank { AppState.pcHost }
                statusTitle.setTextColor(Ui.TEXT)
                dot.background = Ui.rounded(Ui.LIME, Ui.LIME, 99, ctx)
                pingPill.text = if (AppState.rttMs > 0) "${AppState.rttMs}ms" else "—"
                pingPill.visibility = View.VISIBLE
                ipPill.text = AppState.pcHost
                bufPill.text = "BUFFER ${AppState.pcBufMs}ms"
                outputName.text = AppState.pcDefaultOutput.ifBlank { Lang.t("سماعات اللاب") }
                outputSub.text = Lang.t("المخرج الحالي")
                connectBtn.text = Lang.t("قطع الاتصال")
                connectBtn.background = Ui.rounded(Color.parseColor("#2A1213"), Color.parseColor("#4A1E20"), 11, ctx)
                connectBtn.setTextColor(Ui.DANGER)
            }
            AppState.reconnecting -> {
                statusTitle.text = Lang.t("جاري إعادة الاتصال...")
                statusTitle.setTextColor(Ui.MUTED)
                dot.background = Ui.rounded(Color.parseColor("#FFB020"), Color.parseColor("#FFB020"), 99, ctx)
                pingPill.visibility = View.GONE
                ipPill.text = AppState.pcHost
                bufPill.text = "BUFFER ${AppState.pcBufMs}ms"
                outputName.text = AppState.pcDefaultOutput.ifBlank { Lang.t("سماعات اللاب") }
                outputSub.text = Lang.t("المخرج الحالي")
                connectBtn.text = Lang.t("إلغاء")
                connectBtn.background = Ui.rounded(Ui.CARD_ALT, Ui.BORDER, 11, ctx)
                connectBtn.setTextColor(Ui.DANGER)
            }
            else -> {
                statusTitle.text = Lang.t("غير متصل")
                statusTitle.setTextColor(Ui.TEXT)
                dot.background = Ui.rounded(Ui.MUTED, Ui.MUTED, 99, ctx)
                pingPill.visibility = View.GONE
            }
        }

        if (ipInput.text.isNullOrBlank() && AppState.pcHost.isNotBlank()) {
            ipInput.setText(AppState.pcHost)
        }

        pcStreamBtn.text = if (AppState.streamingPc) Lang.t("إيقاف بث صوت اللاب") else Lang.t("تشغيل صوت اللاب على الموبايل")
        pcStreamBtn.background = if (AppState.streamingPc) {
            Ui.rounded(Color.parseColor("#2A1213"), Color.parseColor("#4A1E20"), Ui.RADIUS_CONTROL, ctx)
        } else {
            Ui.rounded(Ui.LIME, Ui.LIME, Ui.RADIUS_CONTROL, ctx)
        }
        pcStreamBtn.setTextColor(if (AppState.streamingPc) Ui.DANGER else Color.BLACK)

        val muteOn = AppState.mutePcWhileStreaming || (AppState.streamingPc && AppState.pcMuted)
        if (muteSwitch.checked != muteOn) {
            muteSwitch.checked = muteOn
        }

        if (AppState.streamingPc && AppState.pcBufMs > 0) {
            meter.level = (AppState.bufferedMs.toFloat() / AppState.pcBufMs.toFloat()).coerceIn(0f, 1f)
            meterText.text = "${AppState.bufferedMs}ms / ${AppState.pcBufMs}ms"
        } else {
            meter.level = 0f
            meterText.text = if (AppState.streamingPc) "0ms" else "—"
        }

        appsBtn.text = if (AppState.phoneAppsActive) Lang.t("إيقاف مشاركة صوت التطبيقات") else Lang.t("مشاركة صوت التطبيقات")
        micBtn.text = if (AppState.phoneMicActive) Lang.t("إيقاف مايك الموبايل") else Lang.t("مايك الموبايل (VB-CABLE)")
        vbHint.text = if (AppState.hasVbCable) Lang.t("VB-CABLE مثبت (المايك يعمل منفصلا عن السماعة)") else Lang.t("VB-CABLE غير مثبت (صوت التطبيقات واللاب يعملان بدونه)")
        vbPill.text = if (AppState.hasVbCable) "VB-CABLE ✓" else "VB-CABLE —"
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
