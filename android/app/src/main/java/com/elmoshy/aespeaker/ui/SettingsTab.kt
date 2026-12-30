package com.elmoshy.aespeaker.ui

import com.elmoshy.aespeaker.core.Lang

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.elmoshy.aespeaker.core.AppState
import com.elmoshy.aespeaker.core.Protocol

class SettingsTab(
    private val ctx: Context,
    private val onLanguage: (Boolean) -> Unit,
    private val onTheme: (Boolean) -> Unit,
    private val onKeepScreenOn: (Boolean) -> Unit,
) {
    val root: ScrollView
    private val arBtn: TextView
    private val enBtn: TextView
    private val darkBtn: TextView
    private val amoledBtn: TextView
    private val vbTitle: TextView
    private val vbNote: TextView

    init {
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(ctx, 14)
            setPadding(p, p, p, p)
        }

        val headCard = Ui.card(ctx)
        val headRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headCol.addView(Ui.eyebrow(ctx, "PREFERENCES"))
        headCol.addView(LinearLayout(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, Ui.dp(ctx, 4)) })
        headCol.addView(Ui.label(ctx, Lang.t("إعدادات التطبيق"), 16.5f, Ui.TEXT, bold = true))
        headRow.addView(headCol)
        headRow.addView(Ui.mono(ctx, "v2", 9.5f, Ui.MUTED))
        headCard.addView(headRow)
        body.addView(headCard)

        val langCard = Ui.card(ctx)
        langCard.addView(Ui.label(ctx, Lang.t("لغة الواجهة"), 14.5f, Ui.TEXT, bold = true))
        val segRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 38),
            ).apply { topMargin = Ui.dp(ctx, 11) }
        }
        arBtn = segment(Lang.t("العربية") + " · RTL", !Lang.en) { onLanguage(false) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 38), 1f).apply { marginEnd = Ui.dp(ctx, 6) }
        }
        enBtn = segment("English · LTR", Lang.en) { onLanguage(true) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 38), 1f)
        }
        segRow.addView(arBtn)
        segRow.addView(enBtn)
        langCard.addView(segRow)
        langCard.addView(Ui.label(ctx, Lang.t("اضغط Æ في الهيدر للتبديل السريع"), 10f, Ui.MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 9) }
        })
        body.addView(langCard)


        val themeCard = Ui.card(ctx)
        themeCard.addView(Ui.label(ctx, Lang.t("مظهر التطبيق"), 14.5f, Ui.TEXT, bold = true))
        val themeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, 38),
            ).apply { topMargin = Ui.dp(ctx, 11) }
        }
        darkBtn = segment(Lang.t("داكن"), !AppState.themeAmoled) { onTheme(false) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 38), 1f).apply { marginEnd = Ui.dp(ctx, 6) }
        }
        amoledBtn = segment("AMOLED", AppState.themeAmoled) { onTheme(true) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 38), 1f)
        }
        themeRow.addView(darkBtn)
        themeRow.addView(amoledBtn)
        themeCard.addView(themeRow)
        body.addView(themeCard)

        val prefsCard = Ui.card(ctx)
        prefsCard.addView(Ui.label(ctx, Lang.t("التفضيلات العامة"), 14.5f, Ui.TEXT, bold = true))
        val keepSwitch = AeSwitch(ctx, Lang.t("إبقاء الشاشة مضاءة أثناء الاستخدام"), AppState.keepScreenOn) { on ->
            AppState.keepScreenOn = on
            AppState.savePrefs(ctx)
            onKeepScreenOn(on)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 6) }
        }
        prefsCard.addView(keepSwitch)
        prefsCard.addView(Ui.hairline(ctx))
        prefsCard.addView(AeSwitch(ctx, Lang.t("إعادة الاتصال تلقائيا عند الفتح"), AppState.autoReconnect) { on ->
            AppState.autoReconnect = on
            AppState.savePrefs(ctx)
        })
        prefsCard.addView(Ui.hairline(ctx))
        prefsCard.addView(AeSwitch(ctx, Lang.t("الاهتزاز عند اللمس"), AppState.haptics) { on ->
            AppState.haptics = on
            Ui.hapticsEnabled = on
            AppState.savePrefs(ctx)
        })
        body.addView(prefsCard)

        val connCard = Ui.card(ctx)
        connCard.addView(Ui.label(ctx, Lang.t("الاتصال"), 14.5f, Ui.TEXT, bold = true))
        val tiles = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 11) }
        }
        tiles.addView(portTile("TCP", Protocol.TCP_CONTROL_PORT.toString()).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = Ui.dp(ctx, 7)
            }
        })
        tiles.addView(portTile("UDP", Protocol.UDP_AUDIO_PORT.toString()).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = Ui.dp(ctx, 7)
            }
        })
        tiles.addView(portTile("PHOTO", Protocol.TCP_PHOTO_PORT.toString()).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        connCard.addView(tiles)
        body.addView(connCard)

        val vbCard = Ui.card(ctx)
        val vbRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        vbTitle = Ui.label(ctx, Lang.t("حالة VB-CABLE"), 14.5f, Ui.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        vbRow.addView(vbTitle)
        vbRow.addView(Ui.pill(ctx, "VB-CABLE", lime = true))
        vbCard.addView(vbRow)
        vbNote = Ui.label(ctx, "", 11f, Ui.MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 8) }
        }
        vbCard.addView(vbNote)
        body.addView(vbCard)

        val aboutCard = Ui.card(ctx)
        val aboutRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        aboutRow.addView(Ui.label(ctx, Lang.t("عن التطبيق"), 14.5f, Ui.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        aboutRow.addView(Ui.mono(ctx, "v2 · Æ SANDBOX", 9.5f, Ui.MUTED))
        aboutCard.addView(aboutRow)
        aboutCard.addView(Ui.label(ctx, Lang.t("عميل الأندرويد لسيرفر الويندوز — Elmoshy"), 11f, Ui.MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Ui.dp(ctx, 8) }
        })
        body.addView(aboutCard)

        root = ScrollView(ctx).apply {
            setBackgroundColor(Ui.BG)
            addView(body)
        }
    }

    private fun portTile(key: String, value: String): LinearLayout {
        return Ui.tile(ctx).apply {
            addView(Ui.tileKey(ctx, key))
            addView(Ui.tileValue(ctx, value))
        }
    }

    private fun segment(text: String, active: Boolean, onClick: () -> Unit): TextView {
        return TextView(ctx).apply {
            this.text = text
            textSize = 12.5f
            setTextColor(if (active) Ui.LIME else Ui.TEXT)
            typeface = if (active) Ui.bold(ctx) else Ui.semibold(ctx)
            gravity = Gravity.CENTER
            maxLines = 1
            background = Ui.rounded(if (active) Ui.LIME_DIM else Ui.CARD_ALT, if (active) Ui.LIME else Ui.BORDER, 11, ctx)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            Ui.pressFeedback(this)
        }
    }

    fun render() {
        vbTitle.text = Lang.t("حالة VB-CABLE")
        vbNote.text = if (AppState.hasVbCable) {
            Lang.t("VB-CABLE مثبت (المايك يعمل منفصلا عن السماعة)")
        } else {
            Lang.t("VB-CABLE غير مثبت (صوت التطبيقات واللاب يعملان بدونه)")
        }
        vbNote.setTextColor(if (AppState.hasVbCable) Ui.MUTED else Color.parseColor("#FFB020"))
        arBtn.background = Ui.rounded(if (!Lang.en) Ui.LIME_DIM else Ui.CARD_ALT, if (!Lang.en) Ui.LIME else Ui.BORDER, 11, ctx)
        arBtn.setTextColor(if (!Lang.en) Ui.LIME else Ui.TEXT)
        arBtn.typeface = if (!Lang.en) Ui.bold(ctx) else Ui.semibold(ctx)
        enBtn.background = Ui.rounded(if (Lang.en) Ui.LIME_DIM else Ui.CARD_ALT, if (Lang.en) Ui.LIME else Ui.BORDER, 11, ctx)
        enBtn.setTextColor(if (Lang.en) Ui.LIME else Ui.TEXT)
        enBtn.typeface = if (Lang.en) Ui.bold(ctx) else Ui.semibold(ctx)
        darkBtn.background = Ui.rounded(if (!AppState.themeAmoled) Ui.LIME_DIM else Ui.CARD_ALT, if (!AppState.themeAmoled) Ui.LIME else Ui.BORDER, 11, ctx)
        darkBtn.setTextColor(if (!AppState.themeAmoled) Ui.LIME else Ui.TEXT)
        darkBtn.typeface = if (!AppState.themeAmoled) Ui.bold(ctx) else Ui.semibold(ctx)
        amoledBtn.background = Ui.rounded(if (AppState.themeAmoled) Ui.LIME_DIM else Ui.CARD_ALT, if (AppState.themeAmoled) Ui.LIME else Ui.BORDER, 11, ctx)
        amoledBtn.setTextColor(if (AppState.themeAmoled) Ui.LIME else Ui.TEXT)
        amoledBtn.typeface = if (AppState.themeAmoled) Ui.bold(ctx) else Ui.semibold(ctx)
    }
}
