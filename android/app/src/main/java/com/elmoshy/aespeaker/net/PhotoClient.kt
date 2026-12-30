package com.elmoshy.aespeaker.net

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.elmoshy.aespeaker.core.Protocol
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

object PhotoClient {
    private const val MAX_PHOTO_BYTES = 50L * 1024L * 1024L

    data class ShotResult(val bitmap: Bitmap? = null, val error: String = "")

    data class UploadResult(
        val ok: Boolean,
        val path: String = "",
        val filename: String = "",
        val folder: String = "",
        val error: String = "",
    )

    fun upload(
        host: String,
        file: File,
        folder: String,
        filename: String,
        onProgress: (sentBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): UploadResult {
        if (!file.exists() || file.length() <= 0L) {
            return UploadResult(false, error = "ملف الصورة غير موجود")
        }
        val total = file.length()
        if (total > MAX_PHOTO_BYTES) {
            return UploadResult(false, error = "حجم الصورة أكبر من 50 ميجا")
        }
        if (host.trim().isEmpty()) {
            return UploadResult(false, error = "مفيش عنوان للاب، اتصل باللاب الاول")
        }
        var socket: Socket? = null
        return try {
            val s = Socket()
            socket = s
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host.trim(), Protocol.TCP_PHOTO_PORT), 5000)
            s.soTimeout = 30000
            val out = BufferedOutputStream(s.getOutputStream(), 65536)
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val safeFolder = folder.ifBlank { "Æ SANDBOX" }
            val header = JSONObject().apply {
                put("folder", safeFolder)
                put("filename", filename)
                put("size", total)
            }.toString() + "\n"
            out.write(header.toByteArray(Charsets.UTF_8))

            val buf = ByteArray(65536)
            var sent = 0L
            try {
                FileInputStream(file).use { fis ->
                    while (true) {
                        val n = fis.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        sent += n
                        onProgress(sent, total)
                    }
                }
                out.flush()
            } catch (io: java.io.IOException) {
                val early = readReply(reader, filename, safeFolder)
                if (early != null) return early
                throw io
            }

            val line = reader.readLine() ?: return UploadResult(false, error = "مفيش رد من السيرفر")
            parseReply(line, filename, safeFolder)
        } catch (_: ConnectException) {
            UploadResult(false, error = "تعذر الاتصال باللاب، اتأكد إن البرنامج شغال والموبايل على نفس الشبكة")
        } catch (_: SocketTimeoutException) {
            UploadResult(false, error = "انتهت مهلة الاتصال باللاب")
        } catch (_: UnknownHostException) {
            UploadResult(false, error = "عنوان IP بتاع اللاب غير صحيح")
        } catch (_: SocketException) {
            UploadResult(false, error = "الاتصال باللاب اتقطع أثناء الارسال")
        } catch (t: Throwable) {
            UploadResult(false, error = t.message ?: t.javaClass.simpleName)
        } finally {
            try { socket?.close() } catch (_: Throwable) {}
        }
    }

    fun screenshot(host: String): ShotResult {
        if (host.trim().isEmpty()) {
            return ShotResult(error = "مفيش عنوان للاب، اتصل باللاب الاول")
        }
        var socket: Socket? = null
        return try {
            val s = Socket()
            socket = s
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host.trim(), Protocol.TCP_PHOTO_PORT), 5000)
            s.soTimeout = 20000
            val input = s.getInputStream()
            val out = s.getOutputStream()
            out.write("{\"want\":\"screenshot\"}\n".toByteArray(Charsets.UTF_8))
            out.flush()
            val line = readRawLine(input)
            if (line.isBlank()) return ShotResult(error = "مفيش رد من السيرفر")
            val json = try {
                JSONObject(line)
            } catch (_: Throwable) {
                return ShotResult(error = "رد غير مفهوم من اللاب")
            }
            if (!json.optBoolean("ok", false)) {
                return ShotResult(error = messageFor(json.optString("code", ""), json.optString("error", "")))
            }
            val size = json.optInt("size", 0)
            if (size <= 0) return ShotResult(error = "الصورة وصلت فاضية")
            val bytes = ByteArray(size)
            var read = 0
            while (read < size) {
                val n = input.read(bytes, read, size - read)
                if (n <= 0) break
                read += n
            }
            if (read != size) return ShotResult(error = "الصورة وصلت ناقصة")
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, size)
                ?: return ShotResult(error = "مش قادر أقرا الصورة")
            ShotResult(bitmap = bmp)
        } catch (_: ConnectException) {
            ShotResult(error = "تعذر الاتصال باللاب، اتأكد إن البرنامج شغال والموبايل على نفس الشبكة")
        } catch (_: SocketTimeoutException) {
            ShotResult(error = "انتهت مهلة السكرين شوت")
        } catch (_: SocketException) {
            ShotResult(error = "الاتصال باللاب اتقطع")
        } catch (t: Throwable) {
            ShotResult(error = t.message ?: t.javaClass.simpleName)
        } finally {
            try { socket?.close() } catch (_: Throwable) {}
        }
    }

    private fun readRawLine(input: InputStream): String {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) break
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun readReply(reader: BufferedReader, filename: String, folder: String): UploadResult? {
        return try {
            val line = reader.readLine()
            if (line.isNullOrBlank()) null else parseReply(line, filename, folder)
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseReply(line: String, filename: String, folder: String): UploadResult {
        val json = try {
            JSONObject(line)
        } catch (_: Throwable) {
            return UploadResult(false, error = "رد غير مفهوم من اللاب")
        }
        if (json.optBoolean("ok", false)) {
            return UploadResult(
                ok = true,
                path = json.optString("path", ""),
                filename = json.optString("filename", filename),
                folder = json.optString("folder", folder),
            )
        }
        return UploadResult(false, error = messageFor(json.optString("code", ""), json.optString("error", "")))
    }

    private fun messageFor(code: String, detail: String): String = when (code) {
        "busy" -> "اللاب مشغول باستقبال صورة تانية، جرب تاني بعد لحظة"
        "header_too_large", "invalid_header" -> "طلب الارسال مش سليم، جرب تاني"
        "invalid_size" -> "حجم الصورة غير مقبول على اللاب"
        "mkdir" -> "مش قادر يعمل فولدر الصور على اللاب"
        "create" -> "مش قادر ينشئ ملف الصورة على اللاب"
        "truncated" -> "الاتصال اتقطع قبل ما الصورة توصل كاملة"
        "timeout" -> "اللاب استنى الصورة كتير ووقف الاستقبال"
        "read" -> "خطأ في استقبال الصورة على اللاب"
        "write" -> "خطأ في كتابة الصورة على اللاب"
        "rename" -> "مش قادر يحفظ الصورة في مكانها النهائي"
        else -> if (detail.isBlank()) "فشل الحفظ على الكمبيوتر" else "فشل الحفظ على الكمبيوتر: $detail"
    }
}
