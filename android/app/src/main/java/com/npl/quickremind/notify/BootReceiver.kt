package com.npl.quickremind.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.npl.quickremind.data.ReminderRepository
import com.npl.quickremind.widget.QuickRemindWidgetProvider

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            ReminderScheduler.createChannel(context)
            val repo = ReminderRepository(context)
            val items = repo.loadAll()
            items.filter { !it.isCompleted && !it.isDeleted }.forEach {
                ReminderScheduler.schedule(context, it)
            }
            DailyBriefingWorker.scheduleDailyAt8AM(context, repo.loadConfig().morningBriefing)
            QuickRemindWidgetProvider.refreshAll(context)
        }
    }
}
