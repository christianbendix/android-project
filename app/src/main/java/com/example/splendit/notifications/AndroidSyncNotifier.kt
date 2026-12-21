package com.example.splendit.notifications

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
import com.example.splendit.MainActivity
import com.example.splendit.R
import com.example.splendit.data.sync.SyncNotifier

/**
 * One notification per sync run on the "Sync" channel, listing everything that got through
 * after failing. It replaces the previous one, so a burst of retries is one notice, not many.
 */
class AndroidSyncNotifier(private val context: Context) : SyncNotifier {

    fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.channel_sync),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply { description = context.getString(R.string.channel_sync_desc) }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun syncedAfterRetry(labels: List<String>) {
        if (labels.isEmpty()) return
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return

        val title = context.resources.getQuantityString(
            R.plurals.synced_after_retry,
            labels.size,
            labels.size
        )
        val text = labels.joinToString("\n")
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wheel)
            .setContentTitle(title)
            .setContentText(labels.joinToString(", "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    companion object {
        const val CHANNEL_ID = "sync"

        // GroupNotifier counts up from 1, so this fixed id never collides with its notices.
        const val NOTIFICATION_ID = -1
    }
}
