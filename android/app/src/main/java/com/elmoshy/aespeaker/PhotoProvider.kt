package com.elmoshy.aespeaker

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

class PhotoProvider : ContentProvider() {
    companion object {

        fun photosDir(ctx: Context): File {
            val dir = File(ctx.cacheDir, "photos")
            if (!dir.exists()) dir.mkdirs()
            return dir
        }

        fun cleanupOld(ctx: Context, maxAgeMs: Long = 24L * 60L * 60L * 1000L) {
            val now = System.currentTimeMillis()
            photosDir(ctx).listFiles()?.forEach { f ->
                if (f.isFile && now - f.lastModified() > maxAgeMs) {
                    try { f.delete() } catch (_: Throwable) {}
                }
            }
        }

        fun uriFor(ctx: Context, file: File): Uri {
            return Uri.Builder()
                .scheme("content")
                .authority("${ctx.packageName}.photos")
                .appendPath(file.name)
                .build()
        }
    }

    override fun onCreate(): Boolean = true

    private fun resolveFile(uri: Uri): File? {
        val ctx = context ?: return null
        val name = uri.lastPathSegment ?: return null
        val safe = File(name).name
        if (safe.isEmpty() || safe == "." || safe == "..") return null
        return File(photosDir(ctx), safe)
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val file = resolveFile(uri) ?: return null
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.createNewFile()
        }
        val flags = when {
            mode.contains("w") && mode.contains("r") ->
                ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
            mode.contains("w") ->
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
            else -> ParcelFileDescriptor.MODE_READ_ONLY
        }
        return ParcelFileDescriptor.open(file, flags)
    }

    override fun getType(uri: Uri): String = "image/jpeg"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val file = resolveFile(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols)
        val row = Array<Any?>(cols.size) { i ->
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
