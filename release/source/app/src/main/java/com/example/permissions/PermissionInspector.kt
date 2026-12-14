package com.example.permissions

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.accessibility.AccessibilityBridge
import com.example.accessibility.KaldaAccessibilityService

data class PermissionSnapshot(
    val accessibilityEnabledInSettings: Boolean,
    val accessibilityServiceBound: Boolean,
    val overlayGranted: Boolean,
    val microphoneGranted: Boolean,
    val notificationsGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
) {
  val accessibilityReady: Boolean
    get() = accessibilityEnabledInSettings || accessibilityServiceBound
}

object PermissionInspector {

  fun inspect(context: Context): PermissionSnapshot {
    val accessibilityEnabled = isAccessibilityEnabledInSettings(context)
    val accessibilityBound = AccessibilityBridge.snapshot.value.isServiceConnected
    val overlay = Settings.canDrawOverlays(context)
    val mic =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    val notif =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
              PackageManager.PERMISSION_GRANTED
        } else {
          NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    val powerMgr = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val batteryIgnored = powerMgr?.isIgnoringBatteryOptimizations(context.packageName) ?: false

    return PermissionSnapshot(
        accessibilityEnabledInSettings = accessibilityEnabled,
        accessibilityServiceBound = accessibilityBound,
        overlayGranted = overlay,
        microphoneGranted = mic,
        notificationsGranted = notif,
        batteryOptimizationIgnored = batteryIgnored,
    )
  }

  fun isAccessibilityEnabledInSettings(context: Context): Boolean {
    val expected = ComponentName(context, KaldaAccessibilityService::class.java).flattenToString()
    val enabledServices =
        Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
    return enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
  }

  fun accessibilitySettingsIntent(): Intent =
      Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

  fun overlaySettingsIntent(context: Context): Intent =
      Intent(
              Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
              Uri.parse("package:${context.packageName}"),
          )
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

  fun notificationSettingsIntent(context: Context): Intent =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }

  fun batteryOptimizationIntent(context: Context): Intent =
      Intent(
              Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
              Uri.parse("package:${context.packageName}"),
          )
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
