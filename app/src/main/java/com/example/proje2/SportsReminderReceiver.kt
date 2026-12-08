package com.example.proje2

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.app.NotificationCompat

class SportsReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra("title") ?: return
        val channelName = intent.getStringExtra("channel") ?: ""
        val panelName = intent.getStringExtra("panelName") ?: ""
        val streamUrl = intent.getStringExtra("streamUrl") ?: ""
        val playlistId = intent.getLongExtra("playlistId", -1L)
        val groupName = intent.getStringExtra("groupName") ?: "Spor"
        val startText = intent.getStringExtra("startText") ?: ""
        val reminderKey = intent.getStringExtra("reminderKey") ?: "${title}_${startText}"
        val id = intent.getIntExtra("id", 0)
        val reminderMin = intent.getIntExtra("reminderMin", 15)
        val isProgramReminder = intent.getBooleanExtra("isProgramReminder", false)
        val autoSwitch = intent.getBooleanExtra("autoSwitch", false)

        val subParts = mutableListOf<String>()
        if (startText.isNotBlank()) subParts.add("Saat $startText")
        if (channelName.isNotBlank()) subParts.add("📺 $channelName")
        if (panelName.isNotBlank()) subParts.add("📡 $panelName")

        val notifTitle = if (isProgramReminder) {
            "⏰ Program Başlıyor: $title"
        } else {
            "⚽ Maça $reminderMin Dk Kaldı: $title"
        }

        NotificationCenterManager.addNotification(
            context,
            AppNotificationItem(
                id = (if (isProgramReminder) "epg_" else "sport_") + reminderKey,
                type = if (isProgramReminder) "EPG_PROGRAM" else "SPORT_MATCH",
                title = notifTitle,
                subtitle = subParts.joinToString("  •  "),
                timestampMs = System.currentTimeMillis(),
                isRead = false,
                playlistId = playlistId,
                streamUrl = streamUrl,
                channelTitle = channelName,
                groupName = groupName,
                contentType = "LIVE"
            )
        )

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(
                    "sports_reminders",
                    "Program ve Spor Hatırlatıcıları",
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
        }

        val targetIntent = if (streamUrl.isNotBlank() && playlistId > 0L) {
            Intent(context, PlayerActivity::class.java).apply {
                putExtra("url", streamUrl)
                putExtra("VIDEO_ID", channelName.ifBlank { title })
                putExtra("PLAYLIST_ID", playlistId)
                putExtra("GROUP_NAME", groupName)
                putExtra("CONTENT_TYPE", "LIVE")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        } else {
            Intent(context, SportsActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }

        val open = PendingIntent.getActivity(
            context,
            id,
            targetIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val text = subParts.joinToString(" · ").ifBlank { channelName }
        val notification = NotificationCompat.Builder(context, "sports_reminders")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(notifTitle)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        try {
            nm.notify(id, notification)
        } catch (_: Exception) {
        }

        // EPG Program Hatırlatıcısı: program başlama saatinde otomatik kanala geç
        if (isProgramReminder && autoSwitch && streamUrl.isNotBlank() && playlistId > 0L) {
            try {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(
                        context.applicationContext,
                        "⏰ Program başlıyor, kanala geçiliyor: ${channelName.ifBlank { title }}",
                        Toast.LENGTH_LONG
                    ).show()
                }
                context.startActivity(targetIntent)
            } catch (_: Exception) {
            }
        }
    }
}
