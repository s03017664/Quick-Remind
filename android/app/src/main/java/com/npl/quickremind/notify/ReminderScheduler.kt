package com.npl.quickremind.notify

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.npl.quickremind.MainActivity
import com.npl.quickremind.data.ReminderItem
import com.npl.quickremind.data.ReminderRepository
import com.npl.quickremind.data.RepeatRule
import com.npl.quickremind.widget.QuickRemindWidgetProvider
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

object ReminderScheduler {
    const val CHANNEL_ID = "quick_remind_due"
    const val BRIEFING_CHANNEL_ID = "quick_remind_briefing"

    fun createChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "到期事項提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "當待辦或購物項目到期或提前預警時彈出通知"
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(BRIEFING_CHANNEL_ID, "每日 08:00 待辦簡報", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "每日早上自動彙報今日到期與已過期事項"
            }
        )
    }

    fun schedule(context: Context, item: ReminderItem) {
        cancel(context, item.id)
        if (item.isCompleted || item.isDeleted) return
        val dueDateStr = item.dueDate ?: return

        val date = LocalDate.parse(dueDateStr)
        val time = item.dueTime?.let { LocalTime.parse(it) } ?: LocalTime.of(9, 0)

        scheduleAlarm(
            context = context,
            requestCode = item.id.hashCode(),
            itemId = item.id,
            triggerDateTime = LocalDateTime.of(date, time),
            title = "${item.resolvedIcon()} ${item.title}",
            prefix = if (item.category.name == "BUY") "購物清單" else "待辦事項"
        )

        if (item.advanceNotifyDays > 0) {
            val advDate = date.minusDays(item.advanceNotifyDays.toLong())
            scheduleAlarm(
                context = context,
                requestCode = (item.id + "_adv").hashCode(),
                itemId = item.id,
                triggerDateTime = LocalDateTime.of(advDate, LocalTime.of(9, 0)),
                title = "${item.resolvedIcon()} ${item.title}（${item.advanceNotifyDays} 日後到期）",
                prefix = "預警提醒"
            )
        }
    }

    private fun scheduleAlarm(
        context: Context,
        requestCode: Int,
        itemId: String,
        triggerDateTime: LocalDateTime,
        title: String,
        prefix: String
    ) {
        val triggerMillis = triggerDateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (triggerMillis <= System.currentTimeMillis()) return

        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra("title", title)
            putExtra("prefix", prefix)
            putExtra("item_id", itemId)
            putExtra("id", requestCode)
        }
        val pending = PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarm = context.getSystemService(AlarmManager::class.java)
        runCatching {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pending)
        }
    }

    fun cancel(context: Context, itemId: String) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        listOf(itemId.hashCode(), (itemId + "_adv").hashCode()).forEach { code ->
            val pending = PendingIntent.getBroadcast(
                context, code, Intent(context, ReminderReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarm.cancel(pending)
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra("title") ?: "有提醒事項到期"
        val prefix = intent.getStringExtra("prefix") ?: "提醒"
        val itemId = intent.getStringExtra("item_id") ?: ""
        val notifId = intent.getIntExtra("id", 0)

        val openPending = PendingIntent.getActivity(
            context, notifId,
            Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val donePending = PendingIntent.getBroadcast(
            context, notifId + 101,
            Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_COMPLETE
                putExtra("item_id", itemId)
                putExtra("notif_id", notifId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozePending = PendingIntent.getBroadcast(
            context, notifId + 202,
            Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_SNOOZE_1D
                putExtra("item_id", itemId)
                putExtra("notif_id", notifId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("快記提醒・$prefix")
            .setContentText(title)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.checkbox_on_background, "✓ 已完成", donePending)
            .addAction(android.R.drawable.ic_menu_recent_history, "⏰ 延後 1 日", snoozePending)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        context.getSystemService(NotificationManager::class.java).notify(notifId, notification)
    }
}

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val itemId = intent.getStringExtra("item_id") ?: return
        val notifId = intent.getIntExtra("notif_id", 0)
        val repo = ReminderRepository(context)
        val all = repo.loadAll()
        val target = all.find { it.id == itemId } ?: return
        val nowMs = System.currentTimeMillis()

        when (intent.action) {
            ACTION_COMPLETE -> {
                val updated = all.map {
                    if (it.id == itemId) it.copy(isCompleted = true, completedAt = nowMs, updatedAt = nowMs) else it
                }.toMutableList()
                ReminderScheduler.cancel(context, itemId)

                if (target.repeatRule != RepeatRule.NONE) {
                    val base = target.dueDate?.let { LocalDate.parse(it) } ?: LocalDate.now()
                    val nextDate = when (target.repeatRule) {
                        RepeatRule.DAILY -> base.plusDays(1)
                        RepeatRule.WEEKLY -> base.plusWeeks(1)
                        RepeatRule.MONTHLY -> base.plusMonths(1)
                        RepeatRule.NONE -> base
                    }
                    val nextItem = target.copy(
                        id = UUID.randomUUID().toString(),
                        dueDate = nextDate.toString(),
                        isCompleted = false,
                        completedAt = null,
                        createdAt = nowMs,
                        updatedAt = nowMs
                    )
                    updated.add(0, nextItem)
                    ReminderScheduler.schedule(context, nextItem)
                }
                repo.saveAll(updated)
            }
            ACTION_SNOOZE_1D -> {
                val nextDate = (target.dueDate?.let { LocalDate.parse(it) } ?: LocalDate.now()).plusDays(1)
                val snoozed = target.copy(dueDate = nextDate.toString(), updatedAt = nowMs)
                val updated = all.map { if (it.id == itemId) snoozed else it }
                repo.saveAll(updated)
                ReminderScheduler.schedule(context, snoozed)
            }
        }
        QuickRemindWidgetProvider.refreshAll(context)
        context.getSystemService(NotificationManager::class.java).cancel(notifId)
    }

    companion object {
        const val ACTION_COMPLETE = "com.npl.quickremind.ACTION_NOTIF_COMPLETE"
        const val ACTION_SNOOZE_1D = "com.npl.quickremind.ACTION_NOTIF_SNOOZE_1D"
    }
}
