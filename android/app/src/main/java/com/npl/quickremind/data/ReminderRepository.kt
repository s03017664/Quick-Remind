package com.npl.quickremind.data

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class ReminderRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    private val file: File get() = File(context.filesDir, "reminders.json")
    private val prefs get() = context.getSharedPreferences("quickremind_prefs", Context.MODE_PRIVATE)

    private val defaultPresets = listOf(
        QuickBuyPreset("狗尿板", "🐶"),
        QuickBuyPreset("狗糧", "🦴"),
        QuickBuyPreset("紙巾", "🧻"),
        QuickBuyPreset("鮮奶", "🥛"),
        QuickBuyPreset("洗衣液", "🧴")
    )

    fun loadAll(): List<ReminderItem> {
        if (!file.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<ReminderItem>>(file.readText())
        }.getOrDefault(emptyList())
    }

    fun saveAll(items: List<ReminderItem>) {
        file.writeText(json.encodeToString(items))
    }

    fun loadPresets(): List<QuickBuyPreset> {
        val raw = prefs.getString("quick_buy_presets", null) ?: return defaultPresets
        return runCatching { json.decodeFromString<List<QuickBuyPreset>>(raw) }.getOrDefault(defaultPresets)
    }

    fun savePresets(presets: List<QuickBuyPreset>) {
        prefs.edit().putString("quick_buy_presets", json.encodeToString(presets)).apply()
    }

    fun exportJson(items: List<ReminderItem>): String {
        return json.encodeToString(BackupPayload(items = items))
    }

    fun exportCsv(items: List<ReminderItem>): String {
        val header = "Icon,Title,Notes,LinkUrl,Category,DueDate,DueTime,Repeat,AdvanceDays,Completed,Deleted,UpdatedAt\n"
        val rows = items.joinToString("\n") { i ->
            val safeTitle = i.title.replace("\"", "\"\"")
            val safeNotes = i.notes.replace("\"", "\"\"").replace("\n", " ")
            val safeLink = i.linkUrl.replace("\"", "\"\"")
            "\"${i.resolvedIcon()}\",\"$safeTitle\",\"$safeNotes\",\"$safeLink\",${i.category},${i.dueDate ?: ""},${i.dueTime ?: ""},${i.repeatRule},${i.advanceNotifyDays},${i.isCompleted},${i.isDeleted},${i.updatedAt}"
        }
        return "\uFEFF$header$rows"
    }

    fun parseImportJson(raw: String): Result<List<ReminderItem>> = runCatching {
        val payload = json.decodeFromString<BackupPayload>(raw)
        payload.items
    }

    fun loadConfig(): AppConfig = AppConfig(
        token = prefs.getString("gist_token", "") ?: "",
        gistId = prefs.getString("gist_id", "") ?: "",
        sharedBuyGistId = prefs.getString("shared_buy_gist_id", "") ?: "",
        autoSync = prefs.getBoolean("gist_auto", true),
        morningBriefing = prefs.getBoolean("morning_briefing", true),
        useGeminiAi = prefs.getBoolean("use_gemini_ai", false),
        geminiApiKey = prefs.getString("gemini_api_key", "") ?: ""
    )

    fun saveConfig(config: AppConfig) {
        prefs.edit()
            .putString("gist_token", config.token.trim())
            .putString("gist_id", config.gistId.trim())
            .putString("shared_buy_gist_id", config.sharedBuyGistId.trim())
            .putBoolean("gist_auto", config.autoSync)
            .putBoolean("morning_briefing", config.morningBriefing)
            .putBoolean("use_gemini_ai", config.useGeminiAi)
            .putString("gemini_api_key", config.geminiApiKey.trim())
            .apply()
    }
}
