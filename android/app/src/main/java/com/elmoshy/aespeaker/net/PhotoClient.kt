package com.elmoshy.aespeaker.net

import com.elmoshy.aespeaker.core.Protocol
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException

object PhotoClient {
    private const val MAX_PHOTO_BYTES = 50L * 1024L * 1024L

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
        var socket: Socket? = null
        return try {
            val s = Socket()
            socket = s
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host.trim(), Protocol.TCP_PHOTO_PORT), 5000)
            s.soTimeout = 30000
            val out = BufferedOutputStream(s.getOutputStream(), 65536)
            val safeFolder = folder.ifBlank { "Æ SANDBOX" }
            val header = JSONObject().apply {
                put("folder", safeFolder)
                put("filename", filename)
                put("size", total)
            }.toString() + "\n"
            out.write(header.toByteArray(Charsets.UTF_8))

            val buf = ByteArray(65536)
            var sent = 0L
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

            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val line = reader.readLine() ?: return UploadResult(false, error = "مفيش رد من السيرفر")
            val json = JSONObject(line)
            if (json.optBoolean("ok", false)) {
                UploadResult(
                    ok = true,
                    path = json.optString("path", ""),
                    filename = json.optString("filename", filename),
                    folder = json.optString("folder", safeFolder),
                )
            } else {
                UploadResult(false, error = json.optString("error", "فشل الحفظ على الكمبيوتر"))
            }
        } catch (_: ConnectException) {
            UploadResult(false, error = "تعذر الاتصال بالسيرفر اتأكد إنه شغال على اللاب")
        } catch (_: SocketTimeoutException) {
            UploadResult(false, error = "انتهت مهلة الاتصال باللاب")
        } catch (_: UnknownHostException) {
            UploadResult(false, error = "عنوان IP بتاع اللاب غير صحيح")
        } catch (t: Throwable) {
            UploadResult(false, error = t.message ?: t.javaClass.simpleName)
        } finally {
            try { socket?.close() } catch (_: Throwable) {}
        }
    }
}
