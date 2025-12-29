package com.gdelataillade.alarm.alarm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.gdelataillade.alarm.models.AlarmSettings
import io.flutter.Log
import kotlinx.serialization.json.Json

class AlarmReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_ALARM_STOP = "com.gdelataillade.alarm.ACTION_STOP"
        const val EXTRA_ALARM_ACTION = "EXTRA_ALARM_ACTION"
        private const val CHANNEL_ID = "alarm_plugin_channel"
    }

    override fun onReceive(context: Context, intent: Intent) {
        Log.d("AlarmReceiver", "onReceive called with action: ${intent.action}")
        
        // Acquire wake lock to ensure device stays awake
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AlarmReceiver::WakeLock")
        wakeLock.acquire(10 * 60 * 1000L) // Hold for 10 minutes
        
        try {
            val action = intent.action

            /// Stop alarm from notification stop button.
            if (action == ACTION_ALARM_STOP) {
                val id = intent.getIntExtra("id", 0) 
                Log.d("AlarmReceiver", "Received stop alarm command from notification, id: $id")
                AlarmService.instance?.let {
                    it.handleStopAlarmCommand(id)
                    return
                }
            }

            // Parse alarm settings from intent
            val alarmSettingsJson = intent.getStringExtra("alarmSettings")
            val id = intent.getIntExtra("id", 0)
            Log.d("AlarmReceiver", "Alarm triggered for id: $id, has alarmSettings: ${alarmSettingsJson != null}")
            
            // Notify Flutter about alarm - background service will listen and show notification
            if (alarmSettingsJson != null && id != 0) {
                // Use existing alarm trigger API to notify Flutter
                // The background service will listen to Alarm.ringing stream
                AlarmPlugin.alarmTriggerApi?.alarmRang(id.toLong()) {
                    if (it.isSuccess) {
                        Log.d("AlarmReceiver", "Notified Flutter about alarm $id - background service will show notification")
                    } else {
                        Log.e("AlarmReceiver", "Failed to notify Flutter about alarm $id")
                    }
                }
            } else {
                Log.w("AlarmReceiver", "No alarmSettings or id")
            }
        } finally {
            // Release wake lock after a delay to allow service to start
            // The service will acquire its own wake lock
            Handler(Looper.getMainLooper()).postDelayed({
                if (wakeLock.isHeld) {
                    wakeLock.release()
                }
            }, 5000) // Release after 5 seconds
        }

        // Start Alarm Service
        val serviceIntent = Intent(context, AlarmService::class.java)
        serviceIntent.putExtras(intent)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val pendingIntent = PendingIntent.getForegroundService(
                    context,
                    1,
                    serviceIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                pendingIntent.send()
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        } catch (e: Exception) {
            Log.e("AlarmReceiver", "Failed to start AlarmService: ${e.message}", e)
            // Notification was already shown above, so user will still see the alarm
        }
    }

    private fun showBasicNotification(context: Context, alarmId: Int) {
        try {
            ensureNotificationChannel(context)
            
            val appIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            val pendingIntent = PendingIntent.getActivity(
                context,
                alarmId,
                appIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val defaultIconResId = context.packageManager.getApplicationInfo(context.packageName, 0).icon

            val notificationBuilder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(defaultIconResId)
                .setContentTitle("Alarm")
                .setContentText("Your alarm is ringing")
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setAutoCancel(false)
                .setOngoing(true)
                .setContentIntent(pendingIntent)
                .setSound(null)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setFullScreenIntent(pendingIntent, true)

            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.notify(alarmId, notificationBuilder.build())
            
            Log.d("AlarmReceiver", "Basic notification shown for alarm $alarmId")
        } catch (e: Exception) {
            Log.e("AlarmReceiver", "Error showing basic notification: ${e.message}", e)
        }
    }

    private fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            
            // Check if channel already exists
            var channel = notificationManager.getNotificationChannel(CHANNEL_ID)
            if (channel == null) {
                channel = NotificationChannel(
                    CHANNEL_ID,
                    "Alarm Notification",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Notifications for alarm events"
                    setSound(null, null)
                    enableLights(true)
                    enableVibration(true)
                    setShowBadge(true)
                    // Allow bypassing DND (requires MODIFY_NOTIFICATION_POLICY permission)
                    setBypassDnd(true)
                }
                notificationManager.createNotificationChannel(channel)
                Log.d("AlarmReceiver", "Created notification channel: $CHANNEL_ID")
            } else {
                Log.d("AlarmReceiver", "Notification channel already exists: $CHANNEL_ID")
            }
        }
    }

    private fun showNotificationDirectly(context: Context, alarmSettings: AlarmSettings, alarmId: Int) {
        try {
            Log.d("AlarmReceiver", "Attempting to show notification for alarm $alarmId")
            
            // Ensure notification channel exists with proper settings
            ensureNotificationChannel(context)

            val appIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            val pendingIntent = PendingIntent.getActivity(
                context,
                alarmId,
                appIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val stopIntent = Intent(context, AlarmReceiver::class.java).apply {
                action = ACTION_ALARM_STOP
                putExtra("id", alarmId)
            }
            val stopPendingIntent = PendingIntent.getBroadcast(
                context,
                0,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val defaultIconResId = context.packageManager.getApplicationInfo(context.packageName, 0).icon
            val iconResId = if (alarmSettings.notificationSettings.icon != null) {
                val resId = context.resources.getIdentifier(
                    alarmSettings.notificationSettings.icon,
                    "drawable",
                    context.packageName
                )
                if (resId != 0) resId else defaultIconResId
            } else {
                defaultIconResId
            }

            val notificationBuilder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(iconResId)
                .setContentTitle(alarmSettings.notificationSettings.title)
                .setContentText(alarmSettings.notificationSettings.body)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setAutoCancel(false)
                .setOngoing(true)
                .setContentIntent(pendingIntent)
                .setDeleteIntent(stopPendingIntent)
                .setSound(null)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)

            // Always set full screen intent for alarms to ensure visibility
            notificationBuilder.setFullScreenIntent(pendingIntent, true)

            if (alarmSettings.notificationSettings.stopButton != null) {
                notificationBuilder.addAction(0, alarmSettings.notificationSettings.stopButton, stopPendingIntent)
            }

            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            
            // On Android 12+, ensure notification is shown
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    notificationManager.notify(alarmId, notificationBuilder.build())
                    Log.d("AlarmReceiver", "Notification posted successfully for alarm $alarmId")
                } catch (e: SecurityException) {
                    Log.e("AlarmReceiver", "SecurityException posting notification: ${e.message}", e)
                    // Try without full screen intent as fallback
                    val fallbackBuilder = NotificationCompat.Builder(context, CHANNEL_ID)
                        .setSmallIcon(iconResId)
                        .setContentTitle(alarmSettings.notificationSettings.title)
                        .setContentText(alarmSettings.notificationSettings.body)
                        .setPriority(NotificationCompat.PRIORITY_MAX)
                        .setCategory(NotificationCompat.CATEGORY_ALARM)
                        .setContentIntent(pendingIntent)
                    notificationManager.notify(alarmId, fallbackBuilder.build())
                }
            } else {
                notificationManager.notify(alarmId, notificationBuilder.build())
                Log.d("AlarmReceiver", "Notification shown directly for alarm $alarmId")
            }
        } catch (e: Exception) {
            Log.e("AlarmReceiver", "Error showing notification directly: ${e.message}", e)
        }
    }
}