package com.guy.carromaid

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Reads lab files without root: previews text in the app, or zips everything into Download. */
object Export {
    fun preview(ctx: Context, prefix: String, maxLines: Int): String {
        val f = Lab.dir(ctx).listFiles()
            ?.filter { it.isFile && it.name.startsWith(prefix) && (it.name.endsWith(".txt") || it.name.endsWith(".csv")) }
            ?.let { list ->
                // session and event logs: the largest file is the real match, not a short accidental start
                if (prefix == "sess" || prefix == "ev_") list.maxByOrNull { it.length() }
                else list.maxByOrNull { it.lastModified() }
            }
            ?: return "no file starting with '$prefix'"
        val lines = f.readLines()
        val shown = if (lines.size <= maxLines) lines
        else lines.take(maxLines / 2) + listOf("... (${lines.size - maxLines} lines omitted) ...") + lines.takeLast(maxLines / 2)
        return "# ${f.name}\n" + shown.joinToString("\n")
    }

    fun zipToDownloads(ctx: Context): String {
        if (Build.VERSION.SDK_INT < 29) return "needs Android 10 or newer"
        val files = Lab.dir(ctx).listFiles()?.filter { it.isFile } ?: emptyList<File>()
        if (files.isEmpty()) return "no lab files yet"
        val name = "carrom_lab_" + SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date()) + ".zip"
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
            ?: return "could not create file in Download"
        ctx.contentResolver.openOutputStream(uri)?.use { raw ->
            ZipOutputStream(raw).use { z ->
                for (f in files) {
                    z.putNextEntry(ZipEntry(f.name))
                    f.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
            }
        } ?: return "could not open output"
        return "saved Download/$name (${files.size} files)"
    }
}
