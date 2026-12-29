package com.elmoshy.aespeaker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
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
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"

        @Volatile var instance: StreamService? = null
            private set

        private val RECONNECT_DELAYS_MS = longArrayOf(500L, 1000L, 2000L, 4000L, 5000L)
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
    @Volatile private var targetHost = ""
    @Volatile private var targetPort = Protocol.TCP_CONTROL_PORT
    private var reconnectAttempt = 0
    private val reconnectRunnable = Runnable {
        if (alive.get() && wantConnection && !AppState.connected && targetHost.isNotBlank()) {
            openTcp(targetHost, targetPort)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        AppState.loadPrefs(this)
        player.gain = AppState.phoneGain
        player.start()
        createChannel()
        goForeground(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aespeaker:v2").apply {
            setReferenceCounted(false)
        }
        startUdpReceiver()
        startPingLoop()
        if (AppState.pcHost.isNotBlank()) {
            connectTo(AppState.pcHost)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START_APPS) {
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
                AppState.showNotice("تم رفض صلاحية التقاط صوت التطبيقات")
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        alive.set(false)
        wantConnection = false
        mainHandler.removeCallbacks(reconnectRunnable)
        stopAppsCapture()
        stopMicCapture()
        stopUdpReceiver()
        tcp?.stop()
        player.stop()
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Throwable) {}
        AppState.connected = false
        AppState.reconnecting = false
        AppState.streamingPc = false
        AppState.notifyChanged()
        instance = null
        super.onDestroy()
    }

    fun connectTo(host: String, port: Int = Protocol.TCP_CONTROL_PORT) {
        val clean = host.trim()
        if (clean.isEmpty()) return
        targetHost = clean
        targetPort = port
        wantConnection = true
        reconnectAttempt = 0
        mainHandler.removeCallbacks(reconnectRunnable)
        AppState.pcHost = clean
        AppState.savePrefs(this)
        openTcp(clean, port)
    }

    private fun openTcp(host: String, port: Int) {
        tcp?.stop()
        val client = TcpControlClient(
            host = host,
            port = port,
            onMessage = { handleServerMessage(it) },
            onConnected = {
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
                AppState.notifyChanged()
                updateNotification()
            },
            onDisconnected = { reason ->
                AppState.connected = false
                AppState.streamingPc = false
                player.stop()
                if (wantConnection && alive.get()) {
                    AppState.reconnecting = true
                    val idx = reconnectAttempt.coerceAtMost(RECONNECT_DELAYS_MS.lastIndex)
                    val delay = RECONNECT_DELAYS_MS[idx]
                    reconnectAttempt++
                    mainHandler.removeCallbacks(reconnectRunnable)
                    mainHandler.postDelayed(reconnectRunnable, delay)
                } else {
                    AppState.reconnecting = false
                    AppState.showNotice("انقطع الاتصال: $reason")
                }
                AppState.notifyChanged()
                updateNotification()
            },
        )
        tcp = client
        client.start()
    }

    fun disconnect() {
        wantConnection = false
        mainHandler.removeCallbacks(reconnectRunnable)
        stopPcStream()
        tcp?.stop()
        tcp = null
        AppState.connected = false
        AppState.reconnecting = false
        AppState.notifyChanged()
        updateNotification()
    }

    fun startPcStream() {
        player.gain = AppState.phoneGain
        player.begin(AppState.pcBufMs)
        acquireWakeLock()
        sendControl(JSONObject().apply {
            put("t", "stream_pc_start")
            put("sampleRate", AppState.pcRate)
            put("channels", AppState.pcChannels)
            put("frameMs", AppState.pcFrameMs)
            put("bufferMs", AppState.pcBufMs)
            put("mutePc", AppState.mutePcWhileStreaming)
        })
    }

    fun stopPcStream() {
        player.stop()
        sendControl(JSONObject().put("t", "stream_pc_stop"))
        releaseWakeLockIfIdle()
    }

    fun setMutePcWhileStreaming(mute: Boolean) {
        AppState.mutePcWhileStreaming = mute
        AppState.savePrefs(this)
        sendControl(JSONObject().apply {
            put("t", "set_mute_pc")
            put("mute", mute)
        })
        AppState.notifyChanged()
    }

    fun setPhoneGain(g: Float) {
        AppState.phoneGain = g.coerceIn(0f, 1.5f)
        player.gain = AppState.phoneGain
        AppState.savePrefs(this)
    }

    fun applyPcBuffer(ms: Int) {
        AppState.pcBufMs = ms.coerceIn(20, 150)
        player.targetMs = AppState.pcBufMs
        AppState.savePrefs(this)
        AppState.notifyChanged()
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
        if (AppState.pcHost.isBlank()) {
            AppState.showNotice("اتصل بالكمبيوتر أولا")
            return
        }
        stopMicCapture()
        sendAudioInCfg("mic", AppState.micRate, AppState.micChannels, AppState.micFrameMs, AppState.micBufMs)
        goForeground(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        acquireWakeLock()
        val cap = AudioCapture(
            host = AppState.pcHost,
            udpPort = Protocol.UDP_AUDIO_PORT,
            streamId = Protocol.STREAM_PHONE_MIC_TO_PC,
            sampleRate = AppState.micRate,
            channels = AppState.micChannels,
            frameMs = AppState.micFrameMs,
            onStopped = { err ->
                AppState.phoneMicActive = false
                if (err != null) AppState.showNotice("المايك توقف: $err")
                else AppState.notifyChanged()
                releaseWakeLockIfIdle()
            },
        )
        micCapture = cap
        cap.start()
        AppState.phoneMicActive = true
        AppState.notifyChanged()
        updateNotification()
    }

    fun stopMicCapture() {
        micCapture?.stop()
        micCapture = null
        AppState.phoneMicActive = false
        AppState.notifyChanged()
        releaseWakeLockIfIdle()
    }

    private fun startAppsCapture(resultCode: Int, data: Intent) {
        if (AppState.pcHost.isBlank()) {
            AppState.showNotice("اتصل بالكمبيوتر أولا")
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
            AppState.showNotice("تعذر بدء التقاط صوت التطبيقات")
            return
        }
        projection = proj
        acquireWakeLock()
        val cap = AudioCapture(
            host = AppState.pcHost,
            udpPort = Protocol.UDP_AUDIO_PORT,
            streamId = Protocol.STREAM_PHONE_APPS_TO_PC,
            sampleRate = AppState.appsRate,
            channels = AppState.appsChannels,
            frameMs = AppState.appsFrameMs,
            projection = proj,
            onStopped = { err ->
                AppState.phoneAppsActive = false
                if (err != null) AppState.showNotice("صوت التطبيقات توقف: $err")
                else AppState.notifyChanged()
                releaseWakeLockIfIdle()
            },
        )
        appsCapture = cap
        cap.start()
        AppState.phoneAppsActive = true
        AppState.notifyChanged()
        updateNotification()
    }

    fun stopAppsCapture() {
        appsCapture?.stop()
        appsCapture = null
        try { projection?.stop() } catch (_: Throwable) {}
        projection = null
        AppState.phoneAppsActive = false
        AppState.notifyChanged()
        releaseWakeLockIfIdle()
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

    private fun handleServerMessage(obj: JSONObject) {
        when (obj.optString("t")) {
            "welcome", "status" -> {
                if (obj.has("name")) AppState.pcName = obj.optString("name", AppState.pcHost)
                if (obj.has("defaultOutput")) AppState.pcDefaultOutput = obj.optString("defaultOutput", "")
                if (obj.has("hasVbCable")) AppState.hasVbCable = obj.optBoolean("hasVbCable", false)
                if (obj.has("streamingPc")) AppState.streamingPc = obj.optBoolean("streamingPc", false)
                if (obj.has("mutePcWhileStreaming")) AppState.mutePcWhileStreaming = obj.optBoolean("mutePcWhileStreaming", false)
                if (obj.has("pcVolume")) AppState.pcVolume = obj.optDouble("pcVolume", 0.7).toFloat()
                if (obj.has("pcMuted")) AppState.pcMuted = obj.optBoolean("pcMuted", false)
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
                val msg = obj.optString("detail", obj.optString("message", "حدث خطأ على الكمبيوتر"))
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
            try {
                val sock = DatagramSocket(Protocol.UDP_AUDIO_PORT)
                udpRxSocket = sock
                val buf = ByteArray(2048)
                val pkt = DatagramPacket(buf, buf.size)
                while (udpRunning.get()) {
                    sock.receive(pkt)
                    val hdr = Protocol.decodeHeader(pkt.data, pkt.length) ?: continue
                    if (hdr.streamId == Protocol.STREAM_PC_TO_PHONE) {
                        player.onPacket(hdr.sampleRate, hdr.channels, pkt.data, Protocol.HEADER_LEN, hdr.payloadLen)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                stopUdpReceiver()
            }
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

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(NOTIF_CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(ch)
        }
    }

    private fun goForeground(type: Int) {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, type)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification())
        } catch (_: Throwable) {
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = when {
            AppState.streamingPc -> "بث صوت الكمبيوتر نشط (${AppState.pcName})"
            AppState.phoneAppsActive -> "مشاركة صوت التطبيقات للكمبيوتر نشطة"
            AppState.phoneMicActive -> "مايك الموبايل نشط"
            AppState.connected -> "متصل بـ ${AppState.pcName}"
            AppState.reconnecting -> "جاري إعادة الاتصال..."
            else -> "جاهز للاتصال"
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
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
            .build()
    }
}
