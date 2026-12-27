package me.rerere.rikkahub.utils

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri
import java.util.Locale

data class MiuiAutostartOpenResult(
    val openedMiuiScreen: Boolean,
    val openedAnyScreen: Boolean,
    val message: String,
)

/**
 * Helpers for optional background-agent permissions (notifications, overlay, battery optimization,
 * and MIUI Autostart on Xiaomi/Redmi devices). Every launcher falls back safely if an OEM screen
 * does not exist so the app never crashes on missing intents.
 */
object BackgroundPermissionHelper {
    fun isMiuiOrXiaomiDevice(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty(),
    ): Boolean {
        val m = manufacturer.lowercase(Locale.ROOT)
        val b = brand.lowercase(Locale.ROOT)
        return m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") ||
            b.contains("xiaomi") || b.contains("redmi") || b.contains("poco")
    }

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun isIgnoringBatteryOptimizations(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    fun hasNotificationPermission(context: Context): Boolean =
        NotificationUtil.hasNotificationPermission(context)

    fun openNotificationSettings(context: Context): Boolean {
        val intents = listOf(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()),
        )
        return launchFirstAvailable(context, intents)
    }

    fun openOverlayPermissionSettings(context: Context): Boolean {
        val intents = listOf(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri()),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()),
        )
        return launchFirstAvailable(context, intents)
    }

    fun buildMiuiAutostartIntents(packageName: String): List<Intent> = listOf(
        Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        ),
        Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.powercenter.PowerSettings")
        ),
        Intent("miui.intent.action.APP_PERM_EDITOR")
            .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
            .putExtra("extra_pkgname", packageName),
        Intent("miui.intent.action.APP_PERM_EDITOR")
            .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.AppPermissionsEditorActivity")
            .putExtra("extra_pkgname", packageName),
    )

    fun openMiuiAutostartSettings(context: Context): MiuiAutostartOpenResult {
        val miuiIntents = buildMiuiAutostartIntents(context.packageName)
        if (launchFirstAvailable(context, miuiIntents)) {
            return MiuiAutostartOpenResult(
                openedMiuiScreen = true,
                openedAnyScreen = true,
                message = "MIUI Security settings opened — turn ON Autostart and set Battery Saver to 'No restrictions'.",
            )
        }
        val fallback = listOf(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()),
        )
        val openedFallback = launchFirstAvailable(context, fallback)
        return MiuiAutostartOpenResult(
            openedMiuiScreen = false,
            openedAnyScreen = openedFallback,
            message = if (openedFallback) {
                "MIUI Autostart screen was not found on this ROM, so App Info opened instead. Allow background activity / No restrictions there."
            } else {
                "Could not open Autostart settings automatically. Open Settings > Apps > RUAK AGENT > Battery / Autostart manually."
            },
        )
    }

    private fun launchFirstAvailable(context: Context, intents: List<Intent>): Boolean {
        for (intent in intents) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // Try next fallback
            } catch (_: SecurityException) {
                // OEM ROM blocked direct component launch; try next fallback
            }
        }
        return false
    }
}
