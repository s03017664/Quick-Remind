package com.npl.quickremind.notify

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.npl.quickremind.MainActivity
import com.npl.quickremind.data.ReminderRepository
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

class DailyBriefingWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): Result {
        val repo = ReminderRepository(applicationContext)
        if (!repo.loadConfig().morningBriefing) return Result.success()

        val active = repo.loadAll().filter { !it.isCompleted && !it.isDeleted }
        val today = LocalDate.now()
        val overdue = active.filter { it.dueDate != null && LocalDate.parse(it.dueDate).isBefore(today) }
        val dueToday = active.filter { it.dueDate == today.toString() }

        if (overdue.isEmpty() && dueToday.isEmpty()) return Result.success()

        val preview = (dueToday + overdue).take(3).joinToString("、") { "${it.resolvedIcon()}${it.title}" }
        val summary = buildString {
            if (dueToday.isNotEmpty()) append("今日到期 ${dueToday.size} 項")
            if (overdue.isNotEmpty()) {
                if (isNotEmpty()) append(" • ")
                append("已過期 ${overdue.size} 項")
            }
            if (preview.isNotBlank()) append("：$preview")
        }

        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            applicationContext, 800, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        ReminderScheduler.createChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, ReminderScheduler.BRIEFING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("☀️ 早安！今日待辦簡報")
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()

        applicationContext.getSystemService(NotificationManager::class.java).notify(8001, notification)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "quick_remind_daily_briefing"

        fun scheduleDailyAt8AM(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val now = LocalDateTime.now()
            var next8AM = LocalDateTime.of(now.toLocalDate(), LocalTime.of(8, 0))
            if (!next8AM.isAfter(now)) next8AM = next8AM.plusDays(1)
            val initialDelayMinutes = Duration.between(now, next8AM).toMinutes().coerceAtLeast(1)

            val request = PeriodicWorkRequestBuilder<DailyBriefingWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(initialDelayMinutes, TimeUnit.MINUTES)
                .build()

            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
