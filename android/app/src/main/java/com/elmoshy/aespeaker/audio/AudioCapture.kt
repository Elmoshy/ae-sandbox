package com.elmoshy.aespeaker.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import com.elmoshy.aespeaker.core.Protocol
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.max

/**
 * Captures either:
 *  - Phone app audio (MediaProjection / AudioPlaybackCapture) -> UDP stream_id=2 (PC speakers directly)
 *  - Phone microphone (AudioRecord MIC) -> UDP stream_id=3 (PC VB-CABLE Input)
 */
class AudioCapture(
    private val host: String,
    private val udpPort: Int,
    private val streamId: Byte,
    private val sampleRate: Int,
    private val channels: Int,
    private val projection: MediaProjection? = null,
    private val onStopped: (String?) -> Unit = {},
) {
    private val running = AtomicBoolean(false)
    private var worker: Thread? = null

    @SuppressLint("MissingPermission")
    fun start() {
        if (!running.compareAndSet(false, true)) return
        worker = thread(name = "ae-v2-cap-$streamId", isDaemon = true) {
            var record: AudioRecord? = null
            var socket: DatagramSocket? = null
            var err: String? = null
            try {
                val mask = if (channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO
                val minBuf = AudioRecord.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
                val bufSize = max(minBuf, sampleRate * channels * 2 / 25) // ~40 ms

                record = if (projection != null) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        throw IllegalStateException("App audio capture requires Android 10+")
                    }
                    val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build()
                    val fmt = AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(mask)
                        .build()
                    AudioRecord.Builder()
                        .setAudioFormat(fmt)
                        .setBufferSizeInBytes(bufSize)
                        .setAudioPlaybackCaptureConfig(cfg)
                        .build()
                } else {
                    AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRate,
                        mask,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufSize,
                    )
                }

                if (record!!.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("AudioRecord failed to initialize")
                }

                socket = DatagramSocket()
                val addr = InetAddress.getByName(host)
                // Keep UDP payload <= 960 bytes (5ms @ 48kHz stereo = 960B, 20ms @ 16kHz mono = 640B)
                val maxPayload = if (sampleRate >= 44100 && channels == 2) 960 else 640
                val packetBuf = ByteArray(Protocol.HEADER_LEN + maxPayload)
                var seq = 0

                record!!.startRecording()
                while (running.get()) {
                    val read = record!!.read(packetBuf, Protocol.HEADER_LEN, maxPayload)
                    if (read > 0) {
                        Protocol.encodeHeader(packetBuf, streamId, channels, sampleRate, seq, read)
                        seq = (seq + 1) and 0xFFFF
                        val pkt = DatagramPacket(packetBuf, Protocol.HEADER_LEN + read, addr, udpPort)
                        socket.send(pkt)
                    } else if (read < 0) {
                        Thread.sleep(5)
                    }
                }
            } catch (t: Throwable) {
                err = t.message ?: t.javaClass.simpleName
            } finally {
                running.set(false)
                try { record?.stop() } catch (_: Throwable) {}
                try { record?.release() } catch (_: Throwable) {}
                try { socket?.close() } catch (_: Throwable) {}
                onStopped(err)
            }
        }
    }

    fun stop() {
        running.set(false)
        worker?.interrupt()
        worker = null
    }
}
