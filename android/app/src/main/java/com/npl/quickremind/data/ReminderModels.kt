package com.npl.quickremind.data

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class ReminderCategory {
    DO,  // 要做
    BUY  // 要買
}

@Serializable
enum class RepeatRule {
    NONE,
    DAILY,
    WEEKLY,
    MONTHLY
}

@Serializable
enum class SortOption {
    DUE_DATE,
    CREATED_AT,
    NAME
}

enum class TimeFilter {
    ALL,
    OVERDUE,
    TODAY,
    THIS_WEEK
}

@Serializable
data class QuickBuyPreset(
    val title: String,
    val icon: String = "🛒"
)

@Serializable
data class ReminderItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val icon: String = "",
    val notes: String = "",
    val linkUrl: String = "",
    val category: ReminderCategory = ReminderCategory.DO,
    val dueDate: String? = null,        // "YYYY-MM-DD"
    val dueTime: String? = null,        // "HH:mm"
    val repeatRule: RepeatRule = RepeatRule.NONE,
    val advanceNotifyDays: Int = 0,     // 0 = 當日, 1 = 提前1日, 3 = 提前3日
    val isCompleted: Boolean = false,
    val isPinned: Boolean = false,
    val isDeleted: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val deletedAt: Long? = null
) {
    fun resolvedIcon(): String = icon.ifBlank { IconMapper.infer(title, category) }
}

@Serializable
data class BackupPayload(
    val app: String = "QuickRemind",
    val version: String = "1.6",
    val exportedAt: Long = System.currentTimeMillis(),
    val items: List<ReminderItem>
)

@Serializable
data class AppConfig(
    val token: String = "",
    val gistId: String = "",
    val sharedBuyGistId: String = "",
    val autoSync: Boolean = true,
    val morningBriefing: Boolean = true,
    val useGeminiAi: Boolean = false,   // 預設關閉（免 VPN 離線優先）
    val geminiApiKey: String = ""       // 選填：有開 VPN 時啟用 Gemini AI 語音解析
)

object ReminderMerger {
    fun merge(local: List<ReminderItem>, remote: List<ReminderItem>): List<ReminderItem> {
        val map = LinkedHashMap<String, ReminderItem>()
        for (item in remote) map[item.id] = item
        for (item in local) {
            val existing = map[item.id]
            if (existing == null) {
                map[item.id] = item
            } else {
                val localTs = maxOf(item.updatedAt, item.createdAt, item.completedAt ?: 0L, item.deletedAt ?: 0L)
                val remoteTs = maxOf(existing.updatedAt, existing.createdAt, existing.completedAt ?: 0L, existing.deletedAt ?: 0L)
                if (localTs >= remoteTs) map[item.id] = item
            }
        }
        return map.values.sortedByDescending { it.createdAt }
    }
}
