package com.elmoshy.aespeaker.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Process
import com.elmoshy.aespeaker.core.Protocol
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

class AudioCapture(
    private val host: String,
    private val udpPort: Int,
    private val streamId: Byte,
    private val sampleRate: Int,
    private val channels: Int,
    private val frameMs: Int,
    private val projection: MediaProjection? = null,
    private val onStopped: (String?) -> Unit = {},
) {
    private val running = AtomicBoolean(false)
    private var worker: Thread? = null
    @Volatile private var record: AudioRecord? = null

    @SuppressLint("MissingPermission")
    fun start() {
        if (!running.compareAndSet(false, true)) return
        worker = thread(name = "ae-v2-cap-$streamId", isDaemon = true) {
            var socket: DatagramSocket? = null
            var err: String? = null
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) } catch (_: Throwable) {}
            try {
                val mask = if (channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO
                val minBuf = AudioRecord.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
                val bufSize = max(minBuf, sampleRate * channels * 2 / 25)

                val built = if (projection != null) {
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

                val rec = built ?: throw IllegalStateException("AudioRecord failed to initialize")
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("AudioRecord failed to initialize")
                }
                record = rec

                socket = DatagramSocket()
                val addr = InetAddress.getByName(host)
                val frameAlign = channels * 2
                val requestedBytes = (sampleRate * frameMs / 1000) * frameAlign
                val rawChunk = ByteArray(max(requestedBytes, frameAlign))
                val maxSlice = (1400 / frameAlign) * frameAlign
                val packetBuf = ByteArray(Protocol.HEADER_LEN + maxSlice)
                var seq = 0

                rec.startRecording()
                while (running.get()) {
                    val read = rec.read(rawChunk, 0, rawChunk.size)
                    if (read > 0) {
                        var offset = 0
                        while (offset < read) {
                            val take = min(maxSlice, read - offset)
                            System.arraycopy(rawChunk, offset, packetBuf, Protocol.HEADER_LEN, take)
                            Protocol.encodeHeader(packetBuf, streamId, channels, sampleRate, seq, take)
                            seq = (seq + 1) and 0xFFFF
                            val pkt = DatagramPacket(packetBuf, Protocol.HEADER_LEN + take, addr, udpPort)
                            socket.send(pkt)
                            offset += take
                        }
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
                record = null
                try { socket?.close() } catch (_: Throwable) {}
                onStopped(err)
            }
        }
    }

    fun stop() {
        running.set(false)
        try { record?.stop() } catch (_: Throwable) {}
        worker?.interrupt()
        worker = null
    }
}
