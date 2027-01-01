package com.elmoshy.aespeaker

import com.elmoshy.aespeaker.core.Lang

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import com.elmoshy.aespeaker.audio.AudioCapture
import com.elmoshy.aespeaker.audio.PcmPlayer
import com.elmoshy.aespeaker.core.AppState
import com.elmoshy.aespeaker.core.Protocol
import com.elmoshy.aespeaker.net.TcpControlClient
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class StreamService : Service() {
    companion object {
        const val NOTIF_CHANNEL = "aespeaker_v2"
        const val NOTIF_ID = 2001
        const val ACTION_START_APPS = "com.elmoshy.aespeaker.START_APPS"
        const val ACTION_TOGGLE_STREAM = "com.elmoshy.aespeaker.TOGGLE_STREAM"
        const val ACTION_DISCONNECT = "com.elmoshy.aespeaker.DISCONNECT"
        const val ACTION_TOGGLE_MUTE = "com.elmoshy.aespeaker.TOGGLE_MUTE"
        const val ACTION_CONNECT = "com.elmoshy.aespeaker.CONNECT"
        const val ACTION_STOP_SERVICE = "com.elmoshy.aespeaker.STOP_SERVICE"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"

        @Volatile var instance: StreamService? = null
            private set

        private val RECONNECT_DELAYS_MS = longArrayOf(500L, 1000L, 2000L, 4000L, 5000L)

        val PC_RATES = intArrayOf(16000, 24000, 32000, 44100, 48000)
        const val DEFAULT_PC_RATE = 24000
        const val DEFAULT_PC_CHANNELS = 2
        const val DEFAULT_PC_FRAME_MS = 20
        const val DEFAULT_PC_BUF_MS = 40
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val player = PcmPlayer()
    private var tcp: TcpControlClient? = null
    private var udpRxSocket: DatagramSocket? = null
    private val udpRunning = AtomicBoolean(false)
    private var appsCapture: AudioCapture? = null
    private var micCapture: AudioCapture? = null
    private var projection: MediaProjection? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var pingThread: Thread? = null
    private val alive = AtomicBoolean(true)

    @Volatile private var wantConnection = false
    @Volatile private var shuttingDown = false
    @Volatile private var targetHost = ""
    @Volatile private var targetPort = Protocol.TCP_CONTROL_PORT
    private var reconnectAttempt = 0
    private var resumePc = false
    private var pingCount = 0
    private val reconnectRunnable = Runnable {
        if (alive.get() && wantConnection && !AppState.connected && targetHost.isNotBlank()) {
            openTcp(targetHost, targetPort)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        AppState.loadPrefs(this)
        normalizePcPrefs(false)
        player.gain = AppState.phoneGain
        player.onBuildFailed = { reason ->
            mainHandler.post { onPlayerInitFailed(reason) }
        }
        player.start()
        createChannel()
        goForeground(currentForegroundType())
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aespeaker:v2").apply {
            setReferenceCounted(false)
        }
        startUdpReceiver()
        startPingLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_STREAM -> {
                if (AppState.streamingPc) {
                    stopPcStream()
                } else if (AppState.connected && AppState.pcHost.isNotBlank()) {
                    startPcStream()
                } else {
                    AppState.showNotice(Lang.t("اتصل بالكمبيوتر أولا"))
                }
                goForeground(currentForegroundType())
                AppState.notifyChanged()
                updateNotification()
                return START_STICKY
            }
            ACTION_DISCONNECT -> {
                disconnect()
                goForeground(currentForegroundType())
                updateNotification()
                return START_STICKY
            }
            ACTION_TOGGLE_MUTE -> {
                setMutePcWhileStreaming(!AppState.mutePcWhileStreaming)
                goForeground(currentForegroundType())
                updateNotification()
                return START_STICKY
            }
            ACTION_CONNECT -> {
                if (AppState.pcHost.isNotBlank()) {
                    connectTo(AppState.pcHost)
                }
                goForeground(currentForegroundType())
                AppState.notifyChanged()
                updateNotification()
                return START_STICKY
            }
            ACTION_STOP_SERVICE -> {
                shutdownAndStop()
                return START_NOT_STICKY
            }
            ACTION_START_APPS -> {
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (data != null) {
                    startAppsCapture(code, data)
                } else {
                    AppState.showNotice(Lang.t("تم رفض صلاحية التقاط صوت التطبيقات"))
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        cleanupAll()
        instance = null
        super.onDestroy()
    }

    private fun cleanupAll() {
        alive.set(false)
        wantConnection = false
        mainHandler.removeCallbacksAndMessages(null)
        val cap = micCapture
        micCapture = null
        try { cap?.stop() } catch (_: Throwable) {}
        val apps = appsCapture
        appsCapture = null
        try { apps?.stop() } catch (_: Throwable) {}
        val proj = projection
        projection = null
        try { proj?.stop() } catch (_: Throwable) {}
        stopUdpReceiver()
        try { tcp?.stop() } catch (_: Throwable) {}
        tcp = null
        try { player.stop() } catch (_: Throwable) {}
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Throwable) {}
        wakeLock = null
        AppState.connected = false
        AppState.reconnecting = false
        AppState.streamingPc = false
        AppState.phoneAppsActive = false
        AppState.phoneMicActive = false
        AppState.notifyChanged()
    }

    fun shutdownAndStop() {
        if (shuttingDown) return
        shuttingDown = true
        sendControl(JSONObject().apply {
            put("t", "audio_in_stop")
            put("direction", "both")
        })
        sendControl(JSONObject().put("t", "stream_pc_stop"))
        cleanupAll()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_ID)
        } catch (_: Throwable) {}
        stopSelf()
        Handler(Looper.getMainLooper()).postDelayed({
            try { Process.killProcess(Process.myPid()) } catch (_: Throwable) {}
        }, 400)
    }

    fun connectTo(host: String, port: Int = Protocol.TCP_CONTROL_PORT) {
        val clean = host.trim()
        if (clean.isEmpty()) return
        if (!isLanAddress(clean)) {
            AppState.showNotice(Lang.t("اكتب IP من الشبكة المحلية فقط"))
            return
        }
        targetHost = clean
        targetPort = port
        wantConnection = true
        reconnectAttempt = 0
        mainHandler.removeCallbacks(reconnectRunnable)
        AppState.pcHost = clean
        AppState.savePrefs(this)
        openTcp(clean, port)
    }

    private fun isLanAddress(host: String): Boolean {
        val p = host.split(".").map { it.toIntOrNull() ?: return false }
        if (p.size != 4 || p.any { it !in 0..255 }) return false
        return p[0] == 10 || (p[0] == 172 && p[1] in 16..31) ||
            (p[0] == 192 && p[1] == 168) || (p[0] == 169 && p[1] == 254)
    }

    private fun openTcp(host: String, port: Int) {
        tcp?.stop()
        lateinit var client: TcpControlClient
        client = TcpControlClient(
            host = host,
            port = port,
            onMessage = { if (tcp === client) handleServerMessage(it) },
            onConnected = {
                mainHandler.post { if (tcp === client) handleConnected() }
            },
            onDisconnected = { reason ->
                mainHandler.post { if (tcp === client) handleDropped(reason) }
            },
        )
        tcp = client
        client.start()
    }

    private fun handleConnected() {
        reconnectAttempt = 0
        mainHandler.removeCallbacks(reconnectRunnable)
        AppState.connected = true
        AppState.reconnecting = false
        AppState.lastKeyError = null
        sendControl(JSONObject().apply {
            put("t", "hello")
            put("udpPort", Protocol.UDP_AUDIO_PORT)
            put("device", Build.MODEL ?: "Android")
        })
        sendControl(JSONObject().apply {
            put("t", "set_mute_pc")
            put("mute", AppState.mutePcWhileStreaming)
        })
        if (AppState.phoneMicActive) sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
        if (AppState.phoneAppsActive) sendAudioInCfg("apps", AppState.appsRate, AppState.appsChannels, AppState.appsFrameMs, AppState.appsBufMs)
        if (resumePc) startPcStream()
        AppState.notifyChanged()
        updateNotification()
    }

    private fun handleDropped(reason: String) {
        AppState.connected = false
        AppState.streamingPc = false
        player.stop()
        if (wantConnection && alive.get()) {
            AppState.reconnecting = true
            val idx = reconnectAttempt.coerceAtMost(RECONNECT_DELAYS_MS.lastIndex)
            reconnectAttempt++
            if (reconnectAttempt > RECONNECT_DELAYS_MS.size) stopPhoneCaptures()
            mainHandler.removeCallbacks(reconnectRunnable)
            mainHandler.postDelayed(reconnectRunnable, RECONNECT_DELAYS_MS[idx])
        } else {
            AppState.reconnecting = false
            stopPhoneCaptures()
            AppState.showNotice(Lang.t("انقطع الاتصال") + ": $reason")
        }
        releaseWakeLockIfIdle()
        AppState.notifyChanged()
        updateNotification()
    }

    private fun stopPhoneCaptures() {
        if (micCapture != null) stopMicCapture()
        if (appsCapture != null || projection != null) stopAppsCapture()
    }

    fun disconnect() {
        wantConnection = false
        mainHandler.removeCallbacks(reconnectRunnable)
        stopPhoneCaptures()
        stopPcStream()
        tcp?.stop()
        tcp = null
        AppState.connected = false
        AppState.reconnecting = false
        releaseWakeLockIfIdle()
        AppState.notifyChanged()
        updateNotification()
    }

    fun startPcStream() {
        if (!AppState.connected) {
            AppState.showNotice(Lang.t("اتصل بالكمبيوتر أولا"))
            return
        }
        resumePc = true
        normalizePcPrefs(false)
        player.gain = AppState.phoneGain
        player.begin(AppState.pcBufMs)
        AppState.streamingPc = true
        acquireWakeLock()
        sendControl(JSONObject().apply {
            put("t", "stream_pc_start")
            put("sampleRate", AppState.pcRate)
            put("channels", AppState.pcChannels)
            put("frameMs", AppState.pcFrameMs)
            put("bufferMs", AppState.pcBufMs)
            put("mutePc", AppState.mutePcWhileStreaming)
        })
        AppState.notifyChanged()
        updateNotification()
    }

    fun stopPcStream() {
        resumePc = false
        player.stop()
        AppState.streamingPc = false
        sendControl(JSONObject().put("t", "stream_pc_stop"))
        releaseWakeLockIfIdle()
        AppState.notifyChanged()
        updateNotification()
    }

    fun reconfigure(direction: String) {
        when (direction) {
            "pc" -> if (AppState.streamingPc) startPcStream()
            "mic" -> {
                sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
                if (micCapture != null) launchMicCapture()
            }
            "apps" -> {
                sendAudioInCfg("apps", AppState.appsRate, AppState.appsChannels, AppState.appsFrameMs, AppState.appsBufMs)
                val proj = projection
                if (proj != null && appsCapture != null) launchAppsCapture(proj)
            }
        }
    }

    fun setMutePcWhileStreaming(mute: Boolean) {
        AppState.mutePcWhileStreaming = mute
        AppState.savePrefs(this)
        sendControl(JSONObject().apply {
            put("t", "set_mute_pc")
            put("mute", mute)
        })
        AppState.notifyChanged()
        updateNotification()
    }

    fun setPhoneGain(g: Float) {
        AppState.phoneGain = g.coerceIn(0f, 1.5f)
        player.gain = AppState.phoneGain
        AppState.savePrefs(this)
    }

    fun applyPcBuffer(ms: Int) {
        AppState.pcBufMs = ms.coerceIn(20, 150)
        player.updateTargetMs(AppState.pcBufMs)
        AppState.savePrefs(this)
        AppState.notifyChanged()
    }

    /** Keeps the saved PC audio settings inside what both ends can actually play. */
    private fun normalizePcPrefs(forceDefaults: Boolean) {
        var changed = false
        if (forceDefaults || AppState.pcRate !in PC_RATES) {
            AppState.pcRate = DEFAULT_PC_RATE; changed = true
        }
        if (forceDefaults || AppState.pcChannels !in 1..2) {
            AppState.pcChannels = DEFAULT_PC_CHANNELS; changed = true
        }
        if (forceDefaults || AppState.pcFrameMs !in 5..40) {
            AppState.pcFrameMs = DEFAULT_PC_FRAME_MS; changed = true
        }
        if (forceDefaults || AppState.pcBufMs !in 20..150) {
            AppState.pcBufMs = DEFAULT_PC_BUF_MS; changed = true
        }
        if (changed) {
            android.util.Log.w(
                "AeStream",
                "PC audio settings out of range, using defaults: ${AppState.pcRate}Hz/${AppState.pcChannels}ch/${AppState.pcFrameMs}ms/${AppState.pcBufMs}ms buffer"
            )
            AppState.savePrefs(this)
        }
    }

    /** Last resort: a format the phone cannot open never leaves the user silent. */
    private fun onPlayerInitFailed(reason: String) {
        val atDefaults = AppState.pcRate == DEFAULT_PC_RATE &&
            AppState.pcChannels == DEFAULT_PC_CHANNELS &&
            AppState.pcFrameMs == DEFAULT_PC_FRAME_MS &&
            AppState.pcBufMs == DEFAULT_PC_BUF_MS
        android.util.Log.w("AeStream", "PC audio could not open ($reason); already at defaults=$atDefaults")
        // If the defaults fail too, restarting again would only loop. Keep the
        // log entry and leave the stream alone.
        if (atDefaults) return
        normalizePcPrefs(true)
        AppState.showNotice(Lang.t("تم إرجاع إعدادات الصوت للافتراضي"))
        AppState.notifyChanged()
        if (AppState.streamingPc) startPcStream()
    }

    fun sendAudioInCfg(direction: String, rate: Int, channels: Int, frameMs: Int, bufferMs: Int) {
        sendControl(JSONObject().apply {
            put("t", "audio_in_cfg")
            put("direction", direction)
            put("sampleRate", rate)
            put("channels", channels)
            put("frameMs", frameMs)
            put("bufferMs", bufferMs)
        })
    }

    fun startMicCapture() {
        if (!AppState.connected) {
            AppState.showNotice(Lang.t("اتصل بالكمبيوتر أولا"))
            return
        }
        sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
        goForeground(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        acquireWakeLock()
        launchMicCapture()
    }

    private fun launchMicCapture() {
        micCapture?.stop()
        lateinit var cap: AudioCapture
        cap = AudioCapture(
            host = AppState.pcHost,
            udpPort = Protocol.UDP_AUDIO_PORT,
            streamId = Protocol.STREAM_PHONE_MIC_TO_PC,
            sampleRate = AppState.micRate,
            channels = AppState.micChannels,
            frameMs = AppState.micFrameMs,
            onStopped = { err ->
                mainHandler.post {
                    if (micCapture === cap) {
                        stopMicCapture()
                        if (err != null) AppState.showNotice(Lang.t("المايك توقف") + ": $err")
                    }
                }
            },
        )
        micCapture = cap
        cap.start()
        AppState.phoneMicActive = true
        AppState.notifyChanged()
        updateNotification()
    }

    fun stopMicCapture() {
        val cap = micCapture
        micCapture = null
        cap?.stop()
        sendControl(JSONObject().apply {
            put("t", "audio_in_stop")
            put("direction", "mic")
        })
        AppState.phoneMicActive = false
        AppState.lastAudioInError = null
        AppState.notifyChanged()
        releaseWakeLockIfIdle()
        goForeground(currentForegroundType())
        updateNotification()
    }

    private fun startAppsCapture(resultCode: Int, data: Intent) {
        if (AppState.pcHost.isBlank()) {
            AppState.showNotice(Lang.t("اتصل بالكمبيوتر أولا"))
            return
        }
        stopAppsCapture()
        sendAudioInCfg("apps", AppState.appsRate, AppState.appsChannels, AppState.appsFrameMs, AppState.appsBufMs)
        goForeground(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = mgr.getMediaProjection(resultCode, data) ?: run {
            AppState.showNotice(Lang.t("تعذر بدء التقاط صوت التطبيقات"))
            return
        }
        projection = proj
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post {
                    if (projection === proj) {
                        stopAppsCapture()
                    }
                }
            }
        }, mainHandler)
        acquireWakeLock()
        launchAppsCapture(proj)
    }

    private fun launchAppsCapture(proj: MediaProjection) {
        appsCapture?.stop()
        lateinit var cap: AudioCapture
        cap = AudioCapture(
            host = AppState.pcHost,
            udpPort = Protocol.UDP_AUDIO_PORT,
            streamId = Protocol.STREAM_PHONE_APPS_TO_PC,
            sampleRate = AppState.appsRate,
            channels = AppState.appsChannels,
            frameMs = AppState.appsFrameMs,
            projection = proj,
            onStopped = { err ->
                mainHandler.post {
                    if (appsCapture === cap) {
                        stopAppsCapture()
                        if (err != null) AppState.showNotice(Lang.t("صوت التطبيقات توقف") + ": $err")
                    }
                }
            },
        )
        appsCapture = cap
        cap.start()
        AppState.phoneAppsActive = true
        AppState.notifyChanged()
        updateNotification()
    }

    fun stopAppsCapture() {
        val cap = appsCapture
        val proj = projection
        appsCapture = null
        projection = null
        cap?.stop()
        sendControl(JSONObject().apply {
            put("t", "audio_in_stop")
            put("direction", "apps")
        })
        try { proj?.stop() } catch (_: Throwable) {}
        AppState.phoneAppsActive = false
        AppState.notifyChanged()
        releaseWakeLockIfIdle()
        goForeground(currentForegroundType())
        updateNotification()
    }

    fun sendControl(obj: JSONObject) {
        tcp?.send(obj)
    }

    fun sendKeyText(text: String) {
        if (text.isEmpty()) return
        sendControl(JSONObject().apply {
            put("t", "key_text")
            put("text", text)
        })
    }

    fun sendKeyBack(count: Int) {
        if (count <= 0) return
        sendControl(JSONObject().apply {
            put("t", "key_back")
            put("count", count)
        })
    }

    fun sendNamedKey(key: String) {
        sendControl(JSONObject().apply {
            put("t", "key_vk")
            put("key", key)
        })
    }

    fun sendCombo(combo: String) {
        sendControl(JSONObject().apply {
            put("t", "key_combo")
            put("combo", combo)
        })
    }

    private fun textOf(obj: JSONObject, key: String): String {
        val value = obj.opt(key) ?: return ""
        if (value == JSONObject.NULL) return ""
        return value.toString()
    }

    private fun handleServerMessage(obj: JSONObject) {
        when (obj.optString("t")) {
            "welcome", "status" -> {
                if (obj.has("name")) AppState.pcName = obj.optString("name", AppState.pcHost)
                if (obj.has("defaultOutput")) AppState.pcDefaultOutput = obj.optString("defaultOutput", "")
                if (obj.has("hasVbCable")) AppState.hasVbCable = obj.optBoolean("hasVbCable", false)
                if (obj.has("pcVolume")) AppState.pcVolume = obj.optDouble("pcVolume", 0.7).toFloat()
                if (obj.has("pcMuted")) AppState.pcMuted = obj.optBoolean("pcMuted", false)
                val audioInError = textOf(obj, "audioInError")
                if (audioInError.isNotEmpty()) {
                    if (AppState.lastAudioInError != audioInError) {
                        AppState.lastAudioInError = audioInError
                        val msg = when (audioInError) {
                            "vbcable_missing" -> Lang.t("ثبّت VB-CABLE على الكمبيوتر الأول")
                            "vbcable_partial" -> Lang.t("VB-CABLE ناقص على الكمبيوتر: CABLE Input مش موجود")
                            else -> Lang.t("خطأ في صوت الكمبيوتر") + ": $audioInError"
                        }
                        AppState.showNotice(msg)
                    }
                } else {
                    AppState.lastAudioInError = null
                }
                AppState.notifyChanged()
                updateNotification()
            }
            "pong" -> {
                val ts = obj.optLong("ts", 0L)
                if (ts > 0L) {
                    AppState.rttMs = (System.currentTimeMillis() - ts).toInt().coerceAtLeast(0)
                    AppState.bufferedMs = player.bufferedMs
                    AppState.notifyChanged()
                }
            }
            "key_ok" -> {
                AppState.lastKeyAckMs = System.currentTimeMillis()
                AppState.lastKeyError = null
                AppState.notifyChanged()
            }
            "error" -> {
                val code = obj.optString("code", "")
                val msg = obj.optString("detail", obj.optString("message", Lang.t("حدث خطأ على الكمبيوتر")))
                if (code == "key_failed") {
                    AppState.lastKeyError = msg
                }
                AppState.showNotice(msg)
            }
        }
    }

    private fun startUdpReceiver() {
        if (!udpRunning.compareAndSet(false, true)) return
        thread(name = "ae-v2-udp-rx", isDaemon = true) {
            while (udpRunning.get() && alive.get()) {
                var activeSocket: DatagramSocket? = null
                try {
                    val sock = DatagramSocket(Protocol.UDP_AUDIO_PORT)
                    activeSocket = sock
                    udpRxSocket = sock
                    android.util.Log.i("AeUdpRx", "UDP audio receiver bound to port ${Protocol.UDP_AUDIO_PORT}")
                    val buf = ByteArray(2048)
                    val pkt = DatagramPacket(buf, buf.size)
                    while (udpRunning.get() && alive.get() && !sock.isClosed) {
                        // DatagramPacket keeps the previous packet length after receive().
                        // Reset it or a shorter packet can truncate the next valid datagram.
                        pkt.length = buf.size
                        sock.receive(pkt)
                        val hdr = Protocol.decodeHeader(pkt.data, pkt.length) ?: continue
                        if (hdr.streamId == Protocol.STREAM_PC_TO_PHONE && AppState.streamingPc) {
                            player.onPacket(hdr.sampleRate, hdr.channels, pkt.data, Protocol.HEADER_LEN, hdr.payloadLen)
                        }
                    }
                } catch (t: Throwable) {
                    if (udpRunning.get() && alive.get()) {
                        android.util.Log.e("AeUdpRx", "UDP receiver failed; retrying in 500 ms", t)
                        try {
                            Thread.sleep(500)
                        } catch (_: InterruptedException) {
                            break
                        }
                    }
                } finally {
                    if (udpRxSocket === activeSocket) udpRxSocket = null
                    try { activeSocket?.close() } catch (_: Throwable) {}
                }
            }
            udpRunning.set(false)
        }
    }

    private fun stopUdpReceiver() {
        udpRunning.set(false)
        try { udpRxSocket?.close() } catch (_: Throwable) {}
        udpRxSocket = null
    }

    private fun startPingLoop() {
        pingThread = thread(name = "ae-v2-ping", isDaemon = true) {
            while (alive.get()) {
                try {
                    if (AppState.connected) {
                        sendControl(JSONObject().apply {
                            put("t", "ping")
                            put("ts", System.currentTimeMillis())
                        })
                        if (++pingCount % 3 == 0) sendControl(JSONObject().put("t", "get_status"))
                    }
                    Thread.sleep(2000)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
    }

    private fun acquireWakeLock() {
        try { if (wakeLock?.isHeld == false) wakeLock?.acquire(60 * 60 * 1000L) } catch (_: Throwable) {}
    }

    private fun releaseWakeLockIfIdle() {
        if (!AppState.streamingPc && !AppState.phoneAppsActive && !AppState.phoneMicActive) {
            try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Throwable) {}
        }
    }

    private fun currentForegroundType(): Int {
        var t = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        if (AppState.phoneMicActive) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (AppState.phoneAppsActive) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        return t
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(NOTIF_CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(ch)
        }
    }

    private fun goForeground(type: Int) {
        if (shuttingDown) return
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                startForeground(NOTIF_ID, notif, type)
            } catch (t: Throwable) {
                if (AppState.phoneAppsActive) {
                    AppState.showNotice(t.javaClass.simpleName)
                }
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            }
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification() {
        if (shuttingDown) return
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification())
        } catch (_: Throwable) {
        }
    }

    private fun serviceActionIntent(action: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, StreamService::class.java).setAction(action)
        return PendingIntent.getForegroundService(
            this,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun notifAction(iconRes: Int, title: String, action: String, reqCode: Int): Notification.Action {
        return Notification.Action.Builder(
            Icon.createWithResource(this, iconRes),
            title,
            serviceActionIntent(action, reqCode),
        ).build()
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pcLabel = AppState.pcName.ifBlank { AppState.pcHost }
        val text = when {
            AppState.streamingPc -> Lang.t("بث صوت الكمبيوتر نشط") + " ($pcLabel)"
            AppState.connected -> Lang.t("متصل بـ") + " $pcLabel"
            AppState.reconnecting -> Lang.t("جاري إعادة الاتصال...")
            else -> Lang.t("جاهز للاتصال")
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, NOTIF_CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)

        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }

        when {
            AppState.streamingPc -> {
                builder.addAction(notifAction(R.drawable.ic_pause, Lang.t("إيقاف مؤقت"), ACTION_TOGGLE_STREAM, 1))
                builder.addAction(notifAction(R.drawable.ic_link_off, Lang.t("قطع الاتصال"), ACTION_DISCONNECT, 2))
                val muteTitle = if (AppState.mutePcWhileStreaming) Lang.t("إلغاء الكتم") else Lang.t("كتم اللاب")
                val muteIcon = if (AppState.mutePcWhileStreaming) R.drawable.ic_volume_on else R.drawable.ic_volume_off
                builder.addAction(notifAction(muteIcon, muteTitle, ACTION_TOGGLE_MUTE, 3))
            }
            AppState.connected -> {
                builder.addAction(notifAction(R.drawable.ic_play, Lang.t("تشغيل"), ACTION_TOGGLE_STREAM, 1))
                builder.addAction(notifAction(R.drawable.ic_link_off, Lang.t("قطع الاتصال"), ACTION_DISCONNECT, 2))
                val muteTitle = if (AppState.mutePcWhileStreaming) Lang.t("إلغاء الكتم") else Lang.t("كتم اللاب")
                val muteIcon = if (AppState.mutePcWhileStreaming) R.drawable.ic_volume_on else R.drawable.ic_volume_off
                builder.addAction(notifAction(muteIcon, muteTitle, ACTION_TOGGLE_MUTE, 3))
            }
            AppState.reconnecting -> {
                builder.addAction(notifAction(R.drawable.ic_link_off, Lang.t("إلغاء المحاولة"), ACTION_DISCONNECT, 2))
                builder.addAction(notifAction(R.drawable.ic_pause, Lang.t("إيقاف الخدمة"), ACTION_STOP_SERVICE, 5))
            }
            else -> {
                if (AppState.pcHost.isNotBlank()) {
                    builder.addAction(notifAction(R.drawable.ic_play, Lang.t("اتصال"), ACTION_CONNECT, 4))
                }
                builder.addAction(notifAction(R.drawable.ic_pause, Lang.t("إيقاف الخدمة"), ACTION_STOP_SERVICE, 5))
            }
        }

        return builder.build()
    }
}
