package com.elmoshy.aespeaker.core

object Protocol {
    const val PROTO_VERSION: Byte = 2
    const val TCP_CONTROL_PORT = 48480
    const val UDP_AUDIO_PORT = 48481
    const val UDP_DISCOVERY_PORT = 48482
    const val TCP_PHOTO_PORT = 48483
    const val DISCOVER_MAGIC = "AESPEAKER_DISCOVER_V2"

    const val STREAM_PC_TO_PHONE: Byte = 1
    const val STREAM_PHONE_APPS_TO_PC: Byte = 2
    const val STREAM_PHONE_MIC_TO_PC: Byte = 3

    const val HEADER_LEN = 12

    data class AudioHeader(
        val streamId: Byte,
        val channels: Int,
        val sampleRate: Int,
        val seq: Int,
        val payloadLen: Int,
    )

    fun encodeHeader(
        dst: ByteArray,
        streamId: Byte,
        channels: Int,
        sampleRate: Int,
        seq: Int,
        payloadLen: Int,
    ) {
        dst[0] = PROTO_VERSION
        dst[1] = streamId
        dst[2] = channels.toByte()
        dst[3] = 0
        dst[4] = ((sampleRate ushr 24) and 0xFF).toByte()
        dst[5] = ((sampleRate ushr 16) and 0xFF).toByte()
        dst[6] = ((sampleRate ushr 8) and 0xFF).toByte()
        dst[7] = (sampleRate and 0xFF).toByte()
        dst[8] = ((seq ushr 8) and 0xFF).toByte()
        dst[9] = (seq and 0xFF).toByte()
        dst[10] = ((payloadLen ushr 8) and 0xFF).toByte()
        dst[11] = (payloadLen and 0xFF).toByte()
    }

    fun decodeHeader(src: ByteArray, length: Int): AudioHeader? {
        if (length < HEADER_LEN) return null
        if (src[0] != PROTO_VERSION) return null
        val streamId = src[1]
        val ch = src[2].toInt() and 0xFF
        if (ch != 1 && ch != 2) return null
        val rate = ((src[4].toInt() and 0xFF) shl 24) or
            ((src[5].toInt() and 0xFF) shl 16) or
            ((src[6].toInt() and 0xFF) shl 8) or
            (src[7].toInt() and 0xFF)
        if (rate !in 8000..192000) return null
        val seq = ((src[8].toInt() and 0xFF) shl 8) or (src[9].toInt() and 0xFF)
        val payloadLen = ((src[10].toInt() and 0xFF) shl 8) or (src[11].toInt() and 0xFF)
        if (length < HEADER_LEN + payloadLen) return null
        return AudioHeader(streamId, ch, rate, seq, payloadLen)
    }
}
