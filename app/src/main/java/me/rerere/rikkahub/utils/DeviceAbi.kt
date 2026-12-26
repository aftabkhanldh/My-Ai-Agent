package me.rerere.rikkahub.utils

import android.os.Build

/**
 * Runtime CPU ABI inspection helpers.
 *
 * Used to keep 64-bit-only features (local PRoot Linux workspaces) hidden on 32-bit devices
 * and to pick the matching APK asset during in-app updates.
 */
object DeviceAbi {
    fun supportedAbis(): List<String> = Build.SUPPORTED_ABIS?.toList().orEmpty()

    fun supported64BitAbis(): List<String> = Build.SUPPORTED_64_BIT_ABIS?.toList().orEmpty()

    fun is64BitDevice(): Boolean {
        val abis = Build.SUPPORTED_64_BIT_ABIS ?: return true
        return abis.isNotEmpty()
    }

    fun isLocalLinuxSupported(): Boolean = is64BitDevice()

    fun primaryAbi(): String = supportedAbis().firstOrNull() ?: "universal"

    /**
     * Returns a ranking score for an APK filename relative to [supportedAbis].
     * Lower score is better; `Int.MAX_VALUE` means incompatible with the device.
     */
    fun rankApkForDevice(
        fileName: String,
        supportedAbis: List<String> = supportedAbis(),
    ): Int {
        val lower = fileName.lowercase()
        if (!lower.endsWith(".apk")) return Int.MAX_VALUE

        val abiPatterns = listOf(
            "arm64-v8a",
            "armeabi-v7a",
            "x86_64",
            "x86",
        )
        val matchedAbi = abiPatterns.firstOrNull { abi ->
            // Match exact ABI token bounded by non-alphanumerics so "x86" does not match "x86_64".
            Regex("(^|[^a-z0-9])${Regex.escape(abi)}([^a-z0-9]|$)").containsMatchIn(lower)
        }
        if (matchedAbi != null) {
            val idx = supportedAbis.indexOf(matchedAbi)
            return if (idx >= 0) idx else Int.MAX_VALUE
        }
        if (lower.contains("universal")) {
            return supportedAbis.size + 1
        }
        // Unknown naming: keep as lowest-priority fallback so users can still pick it manually.
        return supportedAbis.size + 2
    }

    fun isApkCompatible(
        fileName: String,
        supportedAbis: List<String> = supportedAbis(),
    ): Boolean = rankApkForDevice(fileName, supportedAbis) < Int.MAX_VALUE

    fun pickBestApkIndex(
        fileNames: List<String>,
        supportedAbis: List<String> = supportedAbis(),
    ): Int? {
        return fileNames.indices
            .map { idx -> idx to rankApkForDevice(fileNames[idx], supportedAbis) }
            .filter { (_, rank) -> rank < Int.MAX_VALUE }
            .minByOrNull { (_, rank) -> rank }
            ?.first
    }
}
