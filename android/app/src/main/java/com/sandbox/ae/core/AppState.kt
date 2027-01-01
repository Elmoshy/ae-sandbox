package com.sandbox.ae.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.sandbox.ae.ui.Ui
import java.util.concurrent.CopyOnWriteArrayList

data class DiscoveredPc(
    val name: String,
    val host: String,
    val tcpPort: Int,
    val udpPort: Int,
    val hasVbCable: Boolean,
    val defaultOutput: String,
)

object AppState {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile var connected: Boolean = false
    @Volatile var reconnecting: Boolean = false
    @Volatile var langEn: Boolean = false
    @Volatile var pcHost: String = ""
    @Volatile var pcName: String = ""
    @Volatile var pcDefaultOutput: String = ""
    @Volatile var hasVbCable: Boolean = false
    @Volatile var streamingPc: Boolean = false
    @Volatile var phoneAppsActive: Boolean = false
    @Volatile var phoneMicActive: Boolean = false
    @Volatile var mutePcWhileStreaming: Boolean = false
    @Volatile var pcVolume: Float = 0.7f
    @Volatile var pcMuted: Boolean = false
    @Volatile var phoneGain: Float = 1.0f

    @Volatile var pcRate: Int = 24000
    @Volatile var pcChannels: Int = 2
    @Volatile var pcFrameMs: Int = 20
    @Volatile var pcBufMs: Int = 40

    @Volatile var appsRate: Int = 24000
    @Volatile var appsChannels: Int = 2
    @Volatile var appsFrameMs: Int = 20
    @Volatile var appsBufMs: Int = 30

    @Volatile var micRate: Int = 24000
    @Volatile var micChannels: Int = 1
    @Volatile var micFrameMs: Int = 20
    @Volatile var micBufMs: Int = 30

    @Volatile var pcExpanded: Boolean = false
    @Volatile var appsExpanded: Boolean = false
    @Volatile var micExpanded: Boolean = false
    @Volatile var photoFolder: String = "Æ SANDBOX"
    @Volatile var photoAutoSend: Boolean = false
    @Volatile var themeAmoled: Boolean = true
    @Volatile var keepScreenOn: Boolean = false
    @Volatile var autoReconnect: Boolean = false
    @Volatile var haptics: Boolean = true
    @Volatile var onboarded: Boolean = false

    @Volatile var rttMs: Int = 0
    @Volatile var bufferedMs: Int = 0
    @Volatile var lastKeyAckMs: Long = 0L
    @Volatile var lastKeyError: String? = null
    @Volatile var lastAudioInError: String? = null
    @Volatile var lastNotice: String? = null
    @Volatile var discovered: List<DiscoveredPc> = emptyList()

    fun addListener(l: () -> Unit) {
        listeners.add(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    fun notifyChanged() {
        main.post {
            for (l in listeners) {
                try {
                    l()
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun showNotice(msg: String) {
        lastNotice = msg
        notifyChanged()
    }

    fun loadPrefs(ctx: Context) {
        val sp = ctx.getSharedPreferences("ae_sandbox", Context.MODE_PRIVATE)
        langEn = sp.getBoolean("langEn", false)
        Lang.en = langEn
        pcHost = sp.getString("pcHost", "") ?: ""
        mutePcWhileStreaming = sp.getBoolean("mutePc", true)
        phoneGain = sp.getFloat("phoneGain", 1.0f)

        pcRate = sp.getInt("pcRate", 24000)
        pcChannels = sp.getInt("pcChannels", 2).coerceIn(1, 2)
        pcFrameMs = sp.getInt("pcFrameMs", 20)
        pcBufMs = sp.getInt("pcBufMs", sp.getInt("bufferMs", 40)).coerceIn(20, 150)

        appsRate = sp.getInt("appsRate", 24000)
        appsChannels = sp.getInt("appsChannels", 2).coerceIn(1, 2)
        appsFrameMs = sp.getInt("appsFrameMs", 20)
        appsBufMs = sp.getInt("appsBufMs", 30).coerceIn(10, 100)

        micRate = sp.getInt("micRate", 24000)
        micChannels = sp.getInt("micChannels", 1).coerceIn(1, 2)
        micFrameMs = sp.getInt("micFrameMs", 20)
        micBufMs = sp.getInt("micBufMs", 30).coerceIn(10, 100)

        pcExpanded = sp.getBoolean("pcExpanded", false)
        appsExpanded = sp.getBoolean("appsExpanded", false)
        micExpanded = sp.getBoolean("micExpanded", false)
        photoFolder = (sp.getString("photoFolder", "Æ SANDBOX") ?: "Æ SANDBOX").ifBlank { "Æ SANDBOX" }
        photoAutoSend = sp.getBoolean("photoAutoSend", false)
        themeAmoled = sp.getBoolean("themeAmoled", true)
        keepScreenOn = sp.getBoolean("keepScreenOn", false)
        autoReconnect = sp.getBoolean("autoReconnect", false)
        haptics = sp.getBoolean("haptics", true)
        onboarded = sp.getBoolean("onboarded", false)
        Ui.hapticsEnabled = haptics
        Ui.applyTheme(themeAmoled)
    }

    fun savePrefs(ctx: Context) {
        ctx.getSharedPreferences("ae_sandbox", Context.MODE_PRIVATE).edit()
            .putBoolean("langEn", langEn)
            .putString("pcHost", pcHost)
            .putBoolean("mutePc", mutePcWhileStreaming)
            .putFloat("phoneGain", phoneGain)
            .putInt("pcRate", pcRate)
            .putInt("pcChannels", pcChannels)
            .putInt("pcFrameMs", pcFrameMs)
            .putInt("pcBufMs", pcBufMs)
            .putInt("appsRate", appsRate)
            .putInt("appsChannels", appsChannels)
            .putInt("appsFrameMs", appsFrameMs)
            .putInt("appsBufMs", appsBufMs)
            .putInt("micRate", micRate)
            .putInt("micChannels", micChannels)
            .putInt("micFrameMs", micFrameMs)
            .putInt("micBufMs", micBufMs)
            .putBoolean("pcExpanded", pcExpanded)
            .putBoolean("appsExpanded", appsExpanded)
            .putBoolean("micExpanded", micExpanded)
            .putString("photoFolder", photoFolder)
            .putBoolean("photoAutoSend", photoAutoSend)
            .putBoolean("themeAmoled", themeAmoled)
            .putBoolean("keepScreenOn", keepScreenOn)
            .putBoolean("autoReconnect", autoReconnect)
            .putBoolean("haptics", haptics)
            .putBoolean("onboarded", onboarded)
            .apply()
    }
}
