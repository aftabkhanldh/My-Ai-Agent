package me.rerere.rikkahub.data.github

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

sealed interface ApkInstallLaunchResult {
    data object LaunchedInstaller : ApkInstallLaunchResult
    data object NeedsInstallPermission : ApkInstallLaunchResult
    data class Failed(val message: String) : ApkInstallLaunchResult
}

/**
 * Safely launches the Android package installer for a downloaded CI APK artifact using the
 * app's existing FileProvider. Handles Android 8+ / Android 11 unknown-sources permission cleanly.
 */
object ApkInstaller {
    fun launchInstall(context: Context, apkFile: File): ApkInstallLaunchResult {
        if (!apkFile.exists() || !apkFile.name.endsWith(".apk", ignoreCase = true)) {
            return ApkInstallLaunchResult.Failed("APK file not found: ${apkFile.name}")
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(settingsIntent)
                return ApkInstallLaunchResult.NeedsInstallPermission
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            ApkInstallLaunchResult.LaunchedInstaller
        } catch (e: Exception) {
            ApkInstallLaunchResult.Failed(e.message ?: "Failed to open APK installer")
        }
    }
}
