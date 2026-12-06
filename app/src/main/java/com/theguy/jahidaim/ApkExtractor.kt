package com.theguy.jahidaim

import android.content.Context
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
}
