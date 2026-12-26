package com.example.splendit.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.splendit.MainActivity
import com.example.splendit.R
import com.example.splendit.data.GroupEvent

/**
 * Local notifications for changes other members make. Tapping one opens the group: the intent
 * carries [EXTRA_GROUP_ID], which [MainActivity] hands to the nav graph.
 */
class GroupNotifier(private val context: Context) {

    private enum class Channel(
        val id: String,
        @StringRes val title: Int,
        @StringRes val desc: Int
    ) {
        GROUPS("groups", R.string.channel_groups, R.string.channel_groups_desc),
        EXPENSES("expenses", R.string.channel_expenses, R.string.channel_expenses_desc),
        EXPENSE_CHANGES(
            "expense_changes",
            R.string.channel_expense_changes,
            R.string.channel_expense_changes_desc
        ),
        REMINDERS("reminders", R.string.channel_reminders, R.string.channel_reminders_desc),
        WHEEL("wheel", R.string.channel_wheel, R.string.channel_wheel_desc)
    }

    fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        // Payments are no longer notified (FR-05): remove the channel from before.
        manager.deleteNotificationChannel("payments")
        Channel.entries.forEach {
            val channel = NotificationChannel(
                it.id,
                context.getString(it.title),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = context.getString(it.desc) }
            manager.createNotificationChannel(channel)
        }
    }

    fun show(event: GroupEvent) {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return

        val (channel, title, text) = when (event) {
            is GroupEvent.AddedToGroup -> Triple(
                Channel.GROUPS,
                event.groupName,
                "${event.by} added you to the group"
            )

            is GroupEvent.NewExpense -> Triple(
                Channel.EXPENSES,
                event.groupName,
                "${event.by} added ${event.title}. Your share is ${event.myShare}."
            )

            is GroupEvent.ExpenseChanged -> Triple(
                Channel.EXPENSE_CHANGES,
                event.groupName,
                if (event.deleted) {
                    "${event.by} deleted ${event.title}"
                } else {
                    "${event.by} changed ${event.title}"
                }
            )

            is GroupEvent.WheelResult -> Triple(
                Channel.WHEEL,
                event.groupName,
                "${event.payer} ${if (event.payer == "You") "pay" else "pays"} for " +
                    "${event.title} (${event.amount}): the wheel decided"
            )

            is GroupEvent.SpinRequested -> Triple(
                Channel.WHEEL,
                event.groupName,
                "${event.by} wants to spin for ${event.title} (${event.amount}). Are you in?"
            )

            is GroupEvent.SpinFellBack -> Triple(
                Channel.WHEEL,
                event.groupName,
                (
                    event.decliner?.let { "$it said no to the spin" }
                        ?: "Not everyone agreed in 24 hours"
                    ) +
                    ", so ${event.title} is split as usual. ${event.payer} paid."
            )

            is GroupEvent.JackpotWon -> Triple(
                Channel.WHEEL,
                event.groupName,
                if (event.winner == "You") {
                    "You won the ${event.amount} jackpot!"
                } else {
                    "${event.winner} won the ${event.amount} jackpot. Send them what you put in."
                }
            )

            is GroupEvent.GroupChanged -> Triple(Channel.GROUPS, event.groupName, event.text)

            is GroupEvent.GroupDeleted -> Triple(
                Channel.GROUPS,
                event.groupName,
                "${event.by} deleted the group"
            )

            is GroupEvent.RemovedFromGroup -> Triple(
                Channel.GROUPS,
                event.groupName,
                "${event.by} removed you from the group"
            )

            is GroupEvent.Reminder -> Triple(
                Channel.REMINDERS,
                event.groupName,
                "${event.from} reminded you to pay ${event.amount}"
            )
        }
        val notification = NotificationCompat.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_wheel)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openGroup(event.groupId))
            .build()
        NotificationManagerCompat.from(context).notify(nextId++, notification)
    }

    private fun openGroup(groupId: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_GROUP_ID, groupId)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            groupId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private var nextId = 1

    companion object {
        const val EXTRA_GROUP_ID = "com.example.splendit.GROUP_ID"
    }
}
