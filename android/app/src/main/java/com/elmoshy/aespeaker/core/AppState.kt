package com.elmoshy.aespeaker.core

import android.content.Context
import android.os.Handler
import android.os.Looper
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
    @Volatile var bufferMs: Int = 30
    @Volatile var rttMs: Int = 0
    @Volatile var bufferedMs: Int = 0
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
        val sp = ctx.getSharedPreferences("aespeaker_v2", Context.MODE_PRIVATE)
        pcHost = sp.getString("pcHost", "") ?: ""
        mutePcWhileStreaming = sp.getBoolean("mutePc", false)
        phoneGain = sp.getFloat("phoneGain", 1.0f)
        bufferMs = sp.getInt("bufferMs", 30).coerceIn(15, 150)
    }

    fun savePrefs(ctx: Context) {
        ctx.getSharedPreferences("aespeaker_v2", Context.MODE_PRIVATE).edit()
            .putString("pcHost", pcHost)
            .putBoolean("mutePc", mutePcWhileStreaming)
            .putFloat("phoneGain", phoneGain)
            .putInt("bufferMs", bufferMs)
            .apply()
    }
}
