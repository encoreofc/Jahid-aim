package com.theguy.jahidaim

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.util.zip.ZipFile

/**
 * Copies the game's installed APKs (base + splits) into app-private storage and
 * pulls arm64 .so files out of them. No root, no shell: only PackageManager
 * and plain file I/O. Output is a copy of the locally installed game, nothing
 * is downloaded or modified.
 */
object ApkExtractor {

    const val GAME_PACKAGE = "com.miniclip.carrom"
    private const val ABI_PREFIX = "lib/arm64-v8a/"

    /** Copies every installed APK of the game into filesDir/carrom_apks. */
    fun copyInstalledApks(context: Context): List<File> {
        val info = context.packageManager.getApplicationInfo(GAME_PACKAGE, 0)
        val outDir = File(context.filesDir, "carrom_apks").apply { mkdirs() }
        val sources = buildList {
            add(info.sourceDir)
            info.splitSourceDirs?.let { addAll(it) }
        }
        return sources.map { path ->
            val src = File(path)
            val dst = File(outDir, src.name)
            try {
                src.inputStream().use { input -> dst.outputStream().use { input.copyTo(it) } }
            } catch (e: Exception) {
                throw IllegalStateException(
                    "copy step failed for $path (exists=${src.exists()}, size=${src.length()}, " +
                        "canRead=${src.canRead()}): ${e.javaClass.simpleName}: ${e.message}", e
                )
            }
            dst
        }
    }

    /** Extracts the arm64-v8a shared libraries from the given APKs into [outDir]. */
    fun extractArm64Libs(apks: List<File>, outDir: File): List<File> {
        outDir.mkdirs()
        val written = mutableListOf<File>()
        for (apk in apks) {
            val zipCheck = try {
                ZipFile(apk).use { it.size() }
            } catch (e: Exception) {
                throw IllegalStateException(
                    "zip step failed for ${apk.name} (size=${apk.length()}): ${e.javaClass.simpleName}: ${e.message}", e
                )
            }
            if (zipCheck < 0) continue
            ZipFile(apk).use { zip ->
                zip.entries().asSequence()
                    .filter { !it.isDirectory && it.name.startsWith(ABI_PREFIX) && it.name.endsWith(".so") }
                    .forEach { entry ->
                        val dst = File(outDir, File(entry.name).name)
                        zip.getInputStream(entry).use { input -> dst.outputStream().use { input.copyTo(it) } }
                        written += dst
                    }
            }
        }
        return written
    }

    /**
     * Copies the given files into the public Downloads/JahidAim folder through
     * MediaStore, so a file manager or a PC can reach them without root.
     * Needs Android 10+ (API 29). Running it twice creates renamed duplicates.
     */
    fun exportToDownloads(context: Context, files: List<File>): Int {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { "export needs Android 10 or newer" }
        val resolver = context.contentResolver
        var count = 0
        for (f in files) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, f.name)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/JahidAim")
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore insert failed for ${f.name}")
            val out = resolver.openOutputStream(uri) ?: error("cannot open output for ${f.name}")
            out.use { o -> f.inputStream().use { it.copyTo(o) } }
            count++
        }
        return count
    }
}
