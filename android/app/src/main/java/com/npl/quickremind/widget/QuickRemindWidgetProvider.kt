package com.npl.quickremind.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.npl.quickremind.MainActivity
import com.npl.quickremind.R
import com.npl.quickremind.data.ReminderRepository
import com.npl.quickremind.data.RepeatRule
import com.npl.quickremind.notify.ReminderScheduler
import java.time.LocalDate
import java.util.UUID

class QuickRemindWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) updateWidget(context, appWidgetManager, appWidgetId)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_WIDGET_TICK) {
            val itemId = intent.getStringExtra(EXTRA_ITEM_ID) ?: return
            val repo = ReminderRepository(context)
            val all = repo.loadAll()
            val target = all.find { it.id == itemId } ?: return
            val nowMs = System.currentTimeMillis()
            val updated = all.map {
                if (it.id == itemId) it.copy(isCompleted = true, completedAt = nowMs, updatedAt = nowMs) else it
            }.toMutableList()

            ReminderScheduler.cancel(context, itemId)

            if (target.repeatRule != RepeatRule.NONE) {
                val baseDate = target.dueDate?.let { LocalDate.parse(it) } ?: LocalDate.now()
                val nextDate = when (target.repeatRule) {
                    RepeatRule.DAILY -> baseDate.plusDays(1)
                    RepeatRule.WEEKLY -> baseDate.plusWeeks(1)
                    RepeatRule.MONTHLY -> baseDate.plusMonths(1)
                    RepeatRule.NONE -> baseDate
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
            refreshAll(context)
        }
    }

    companion object {
        const val ACTION_WIDGET_TICK = "com.npl.quickremind.ACTION_WIDGET_TICK"
        const val EXTRA_ITEM_ID = "extra_item_id"

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, QuickRemindWidgetProvider::class.java))
            ids.forEach { updateWidget(context, manager, it) }
        }

        private fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val active = ReminderRepository(context).loadAll()
                .filter { !it.isCompleted && !it.isDeleted }
                .sortedWith(compareByDescending<com.npl.quickremind.data.ReminderItem> { it.isPinned }.thenBy(nullsLast()) { it.dueDate })

            val today = LocalDate.now().toString()
            val dueToday = active.count { it.dueDate == today }

            val views = RemoteViews(context.packageName, R.layout.widget_quick_remind)
            views.setTextViewText(R.id.widget_summary, "今日 $dueToday • 待辦 ${active.size}")
            views.setViewVisibility(R.id.widget_empty, if (active.isEmpty()) View.VISIBLE else View.GONE)

            val rows = listOf(
                Triple(R.id.widget_row_1, R.id.widget_text_1, R.id.widget_tick_1),
                Triple(R.id.widget_row_2, R.id.widget_text_2, R.id.widget_tick_2),
                Triple(R.id.widget_row_3, R.id.widget_text_3, R.id.widget_tick_3)
            )

            rows.forEachIndexed { idx, (rowId, textId, tickId) ->
                val item = active.getOrNull(idx)
                if (item == null) {
                    views.setViewVisibility(rowId, View.GONE)
                } else {
                    views.setViewVisibility(rowId, View.VISIBLE)
                    val dateHint = item.dueDate?.let { " (${it.substring(5)})" } ?: ""
                    views.setTextViewText(textId, "${item.resolvedIcon()} ${item.title}$dateHint")

                    val tickIntent = Intent(context, QuickRemindWidgetProvider::class.java).apply {
                        action = ACTION_WIDGET_TICK
                        putExtra(EXTRA_ITEM_ID, item.id)
                    }
                    val tickPending = PendingIntent.getBroadcast(
                        context, (widgetId * 10) + idx + 1, tickIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(tickId, tickPending)
                }
            }

            val voiceIntent = Intent(context, MainActivity::class.java).apply {
                putExtra("launch_voice", true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val voicePending = PendingIntent.getActivity(
                context, 999, voiceIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_voice_btn, voicePending)

            manager.updateAppWidget(widgetId, views)
        }
    }
}
