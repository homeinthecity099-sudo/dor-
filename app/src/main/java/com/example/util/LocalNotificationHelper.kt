package com.example.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.AdminNotificationEntity

/**
 * Posts private local Android notifications for automatic dormitory alerts.
 * No Firebase / FCM is used. Lock-screen visibility is VISIBILITY_PRIVATE so sensitive
 * student details are hidden until the device is unlocked. Parent phone numbers are
 * never included in notification text.
 */
object LocalNotificationHelper {
  const val CHANNEL_ID = "study_prep_admin_alerts"
  private const val CHANNEL_NAME = "Dormitory Alerts — Огоҳиҳо"

  fun ensureChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      val existing = manager.getNotificationChannel(CHANNEL_ID)
      if (existing != null) return
      val channel = NotificationChannel(
        CHANNEL_ID,
        CHANNEL_NAME,
        NotificationManager.IMPORTANCE_DEFAULT,
      ).apply {
        description = "Automatic dormitory attendance, lateness, disruption, and behavior alerts."
        lockscreenVisibility = NotificationCompat.VISIBILITY_PRIVATE
      }
      manager.createNotificationChannel(channel)
    }
  }

  fun hasPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
      ) == PackageManager.PERMISSION_GRANTED
    } else {
      true
    }
  }

  fun showAlert(context: Context, alert: AdminNotificationEntity) {
    if (!hasPermission(context)) return
    ensureChannel(context)

    val intent = Intent(context, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      putExtra("open_destination", "NOTIFICATIONS")
    }
    val pendingIntent = PendingIntent.getActivity(
      context,
      alert.id.toInt(),
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val publicNotification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle("Назорати хобгоҳ")
      .setContentText("Огоҳии нави маъмурӣ дастрас аст.")
      .setPriority(NotificationCompat.PRIORITY_DEFAULT)
      .build()

    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle("Огоҳӣ — ${alert.studentName}")
      .setContentText(alert.message)
      .setStyle(NotificationCompat.BigTextStyle().bigText(alert.message))
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(publicNotification)
      .setContentIntent(pendingIntent)
      .setAutoCancel(true)
      .setPriority(NotificationCompat.PRIORITY_DEFAULT)
      .build()

    try {
      NotificationManagerCompat.from(context).notify(
        (alert.dedupeKey.hashCode() and 0x7FFFFFFF).coerceAtLeast(1),
        notification,
      )
    } catch (_: SecurityException) {
      // Permission revoked concurrently — ignore safely
    }
  }
}
