package com.theguy.jahidaim

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Mirrors native/reader's offsets.json. Kept on the Kotlin side only to show
 * the user what build this is configured for and whether it is safe to try
 * running the native reader at all — the native reader re-validates the same
 * file independently and is the one that actually gates memory reads.
 */
data class OffsetConfig(
    val status: String,
    val buildName: String,
    val buildVersion: String,
    val gamePackage: String,
    val module: String,
) {
    val isReady: Boolean get() = status == "ready"

    companion object {
        fun load(context: Context): OffsetConfig {
            val text = context.assets.open("offsets.json").use { stream ->
                BufferedReader(InputStreamReader(stream)).readText()
            }
            val j = JSONObject(text)
            return OffsetConfig(
                status = j.optString("status", "unknown"),
                buildName = j.optString("build_name", "unset"),
                buildVersion = j.optString("build_version", "unset"),
                gamePackage = j.optString("game_package", ""),
                module = j.optString("module", ""),
            )
        }

        /** Path the native reader is pushed to and reads its config from at runtime. */
        fun assetsPathFor(context: Context): String = "${context.filesDir.absolutePath}/offsets.json"
    }
}
