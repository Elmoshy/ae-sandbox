package com.elmoshy.aespeaker.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import android.util.Log
import java.util.Arrays
import kotlin.math.max
import kotlin.math.min

class PcmPlayer {
    companion object {
        private const val TAG = "AePcmPlayer"
        const val MIN_TARGET_MS = 20
        const val MAX_GROWTH_MS = 80
        const val GROW_STEP_MS = 5
        const val SHRINK_STEP_MS = 1
        const val SHRINK_AFTER_MS = 3000L
        private const val BUILD_RETRY_MS = 150L
        private const val MAX_BUILD_FAILURES = 4
    }

    private val lock = Object()
    private var ring = ShortArray(0)
    private var readPos = 0
    private var writePos = 0
    private var count = 0

    private var rate = 48000
    private var channels = 2
    private var configDirty = false

    @Volatile var targetMs = 30
    @Volatile var gain = 1.0f
    @Volatile var bufferedMs = 0
        private set

    /** Called from the player thread when a format cannot be built at all, so the
     *  owner can fall back to known-good settings instead of staying silent. */
    @Volatile var onBuildFailed: ((String) -> Unit)? = null

    @Volatile var lastBuildError: String? = null
        private set

    private var active = false
    private var playing = false
    private var underrunStreak = 0
    private var waitStart = 0L
    private var adaptiveMs = 30
    private var lastUnderrunAt = 0L
    private var lastShrinkAt = 0L
    private var buildFailures = 0
    private var fallbackFired = false
    private var thread: Thread? = null

    fun start() {
        if (thread == null) {
            thread = Thread({ loop() }, "ae-v2-player").also {
                it.isDaemon = true
                it.start()
            }
        }
    }

    /**
     * (Re)arms playback. Every call tears the AudioTrack down and builds a fresh
     * one with the current packet format, so a settings change is a clean
     * stop -> recreate -> resume instead of a stale track that keeps draining.
     */
    fun begin(targetBufferMs: Int) {
        synchronized(lock) {
            targetMs = targetBufferMs.coerceIn(MIN_TARGET_MS, 150)
            count = 0; readPos = 0; writePos = 0
            playing = false; underrunStreak = 0; waitStart = 0L
            adaptiveMs = targetMs
            bufferedMs = 0
            lastUnderrunAt = 0L
            lastShrinkAt = System.currentTimeMillis()
            buildFailures = 0
            fallbackFired = false
            configDirty = true
            active = true
            lock.notifyAll()
        }
    }

    /** Applies a new jitter buffer to the running pipeline without a restart. */
    fun updateTargetMs(targetBufferMs: Int) {
        val v = targetBufferMs.coerceIn(MIN_TARGET_MS, 150)
        synchronized(lock) {
            targetMs = v
            if (active) {
                adaptiveMs = v
                waitStart = 0L
            }
            lock.notifyAll()
        }
    }

    fun stop() {
        synchronized(lock) {
            active = false; playing = false
            count = 0; readPos = 0; writePos = 0
            bufferedMs = 0
            lock.notifyAll()
        }
    }

    fun onPacket(frameRate: Int, frameChannels: Int, data: ByteArray, off: Int, payloadBytes: Int) {
        if (frameRate !in 8000..192000 || frameChannels !in 1..2 || payloadBytes < 2) return
        val samples = payloadBytes / 2
        if (off + samples * 2 > data.size) return
        val g = gain
        synchronized(lock) {
            if (frameRate != rate || frameChannels != channels || ring.isEmpty()) {
                rate = frameRate; channels = frameChannels
                ring = ShortArray(max(rate * channels * 600 / 1000, 8192))
                readPos = 0; writePos = 0; count = 0
                playing = false; waitStart = 0L; underrunStreak = 0
                configDirty = true
            }
            val n = min(samples, ring.size)
            var idx = off
            var written = 0
            while (written < n) {
                val lo = data[idx].toInt() and 0xFF
                val hi = data[idx + 1].toInt()
                val raw = ((hi shl 8) or lo).toShort()
                val scaled = if (g in 0.99f..1.01f) raw else (raw * g).toInt().coerceIn(-32768, 32767).toShort()
                ring[writePos] = scaled
                writePos++
                if (writePos == ring.size) writePos = 0
                written++
                idx += 2
            }
            if (count + n <= ring.size) {
                count += n
            } else {
                val overflow = count + n - ring.size
                readPos = (readPos + overflow) % ring.size
                count = ring.size
            }
            val capSamples = ((rate.toLong() * channels * (adaptiveMs + 60)) / 1000L).toInt()
            if (count > capSamples) {
                val drop = count - capSamples
                readPos = (readPos + drop) % ring.size
                count -= drop
            }
            bufferedMs = (count * 1000L / (rate.toLong() * channels)).toInt()
            lock.notifyAll()
        }
    }

    private fun floorMs() = max(targetMs, MIN_TARGET_MS)
    private fun ceilingMs() = floorMs() + MAX_GROWTH_MS

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var track: AudioTrack? = null
        var builtRate = 0
        var builtCh = 0
        var chunk = ShortArray(0)
        try {
            while (true) {
                val r: Int
                val ch: Int
                val tgt: Int
                var rebuild: Boolean
                synchronized(lock) {
                    while (!active) {
                        try { track?.pause(); track?.flush() } catch (_: Throwable) {}
                        lock.wait()
                    }
                    r = rate; ch = channels; tgt = adaptiveMs
                    rebuild = track == null || configDirty || builtRate != r || builtCh != ch
                    if (rebuild) configDirty = false
                }
                if (rebuild) {
                    try { track?.pause(); track?.flush(); track?.release() } catch (_: Throwable) {}
                    track = null
                    builtRate = 0; builtCh = 0
                    val built = buildTrack(r, ch)
                    if (built == null) {
                        val reason = lastBuildError ?: "unknown"
                        var notify = false
                        synchronized(lock) {
                            playing = false; waitStart = 0L; underrunStreak = 0
                            buildFailures++
                            if (!fallbackFired && buildFailures >= MAX_BUILD_FAILURES) {
                                fallbackFired = true
                                buildFailures = 0
                                notify = true
                            }
                        }
                        Log.w(TAG, "AudioTrack for ${r}Hz/${ch}ch not built: $reason")
                        if (notify) {
                            Log.w(TAG, "no usable AudioTrack for ${r}Hz/${ch}ch after $MAX_BUILD_FAILURES tries, asking for a fallback")
                            try { onBuildFailed?.invoke("${r}Hz/${ch}ch $reason") } catch (t: Throwable) {
                                Log.w(TAG, "fallback callback failed: ${t.message}")
                            }
                        }
                        Thread.sleep(BUILD_RETRY_MS)
                        continue
                    }
                    synchronized(lock) {
                        buildFailures = 0
                        playing = false; underrunStreak = 0; waitStart = 0L
                    }
                    track = built
                    builtRate = r; builtCh = ch
                    chunk = ShortArray(max((r / 200) * ch, ch))
                    Log.i(TAG, "AudioTrack ready ${r}Hz/${ch}ch")
                    try { built.play() } catch (t: Throwable) {
                        Log.w(TAG, "play() failed: ${t.message}")
                    }
                }
                val t = track
                if (t == null) {
                    Thread.sleep(BUILD_RETRY_MS)
                    continue
                }
                try {
                    if (t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play()
                } catch (_: Throwable) {
                }
                val chunkSamples = chunk.size
                var silence = false
                var again = false
                synchronized(lock) {
                    if (!active) { again = true; return@synchronized }
                    if (!playing) {
                        val bNow = (count * 1000L / (r.toLong() * ch)).toInt()
                        if (bNow >= floorMs()) {
                            playing = true; underrunStreak = 0; waitStart = 0L
                        } else {
                            if (count > 0 && waitStart == 0L) waitStart = System.currentTimeMillis()
                            if (waitStart != 0L && System.currentTimeMillis() - waitStart > 160L) {
                                playing = true; waitStart = 0L
                            } else {
                                lock.wait(5)
                                again = true
                            }
                        }
                    }
                    if (!again) {
                        val capSamples = r * ch * (tgt + 40) / 1000
                        if (count > capSamples + chunkSamples) {
                            readPos = (readPos + chunkSamples) % ring.size
                            count -= chunkSamples
                        }
                        if (count >= chunkSamples) {
                            var rp = readPos
                            val rs = ring.size
                            for (i in 0 until chunkSamples) {
                                chunk[i] = ring[rp]
                                rp++
                                if (rp == rs) rp = 0
                            }
                            readPos = rp
                            count -= chunkSamples
                            underrunStreak = 0
                            val now = System.currentTimeMillis()
                            if (adaptiveMs > floorMs() && now - lastUnderrunAt > SHRINK_AFTER_MS && now - lastShrinkAt > SHRINK_AFTER_MS) {
                                adaptiveMs = max(floorMs(), adaptiveMs - SHRINK_STEP_MS)
                                lastShrinkAt = now
                            }
                        } else {
                            silence = true
                            underrunStreak++
                            lastUnderrunAt = System.currentTimeMillis()
                            adaptiveMs = min(ceilingMs(), adaptiveMs + GROW_STEP_MS)
                            if (underrunStreak >= 6) {
                                playing = false; waitStart = 0L; underrunStreak = 0
                            }
                        }
                        bufferedMs = (count * 1000L / (r.toLong() * ch)).toInt()
                    }
                }
                if (again) continue
                if (silence) Arrays.fill(chunk, 0)
                try {
                    t.write(chunk, 0, chunkSamples, AudioTrack.WRITE_BLOCKING)
                } catch (t2: Throwable) {
                    // A dead track must not kill the player thread: drop it and rebuild.
                    Log.w(TAG, "write failed, rebuilding the track: ${t2.message}")
                    try { t.pause(); t.flush(); t.release() } catch (_: Throwable) {}
                    track = null
                    synchronized(lock) { playing = false; waitStart = 0L; configDirty = true }
                    Thread.sleep(BUILD_RETRY_MS)
                }
            }
        } catch (_: InterruptedException) {
        } catch (t: Throwable) {
            Log.w(TAG, "player loop stopped: ${t.message}")
        } finally {
            try { track?.pause(); track?.flush(); track?.release() } catch (_: Throwable) {}
        }
    }

    /**
     * Builds an AudioTrack for the exact packet format. Low latency is only a
     * preference: several devices refuse it for rates or channel counts they
     * still play through the normal mixer, so try the plain path and the legacy
     * constructor before reporting failure.
     */
    private fun buildTrack(r: Int, ch: Int): AudioTrack? {
        val mask = if (ch == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(r)
            .setChannelMask(mask)
            .build()
        val chunkBytes = (r / 200) * ch * 2
        val minBuf = try { AudioTrack.getMinBufferSize(r, mask, AudioFormat.ENCODING_PCM_16BIT) } catch (_: Throwable) { -1 }
        val base = max(if (minBuf > 0) minBuf else chunkBytes * 4, chunkBytes * 4)
        val sizes = intArrayOf(base, max(base, chunkBytes * 8))
        var reason = "no attempt"

        for (size in sizes) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val fast = try {
                    AudioTrack.Builder()
                        .setAudioAttributes(attrs)
                        .setAudioFormat(fmt)
                        .setBufferSizeInBytes(size)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                        .build()
                } catch (t: Throwable) {
                    reason = "low-latency ${t.javaClass.simpleName}: ${t.message}"
                    null
                }
                if (fast != null) {
                    if (fast.state == AudioTrack.STATE_INITIALIZED) return fast
                    reason = "low-latency state ${fast.state}"
                    try { fast.release() } catch (_: Throwable) {}
                }
            }
            val normal = try {
                AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(size)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (t: Throwable) {
                reason = "stream ${t.javaClass.simpleName}: ${t.message}"
                null
            }
            if (normal != null) {
                if (normal.state == AudioTrack.STATE_INITIALIZED) return normal
                reason = "stream state ${normal.state}"
                try { normal.release() } catch (_: Throwable) {}
            }
        }

        val legacy = try {
            buildLegacyTrack(r, mask, max(base, chunkBytes * 4))
        } catch (t: Throwable) {
            reason = "legacy ${t.javaClass.simpleName}: ${t.message}"
            null
        }
        if (legacy != null && legacy.state == AudioTrack.STATE_INITIALIZED) return legacy
        if (legacy != null) {
            reason = "legacy state ${legacy.state}"
            try { legacy.release() } catch (_: Throwable) {}
        }

        lastBuildError = reason
        return null
    }

    @Suppress("DEPRECATION")
    private fun buildLegacyTrack(r: Int, mask: Int, size: Int): AudioTrack {
        return AudioTrack(
            AudioManager.STREAM_MUSIC,
            r,
            mask,
            AudioFormat.ENCODING_PCM_16BIT,
            size,
            AudioTrack.MODE_STREAM,
        )
    }
}
