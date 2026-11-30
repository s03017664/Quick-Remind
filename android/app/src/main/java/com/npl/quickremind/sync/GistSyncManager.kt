package com.npl.quickremind.sync

import com.npl.quickremind.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.net.HttpURLConnection
import java.net.URL

data class SyncResult(
    val gistId: String,
    val sharedBuyGistId: String,
    val mergedItems: List<ReminderItem>
)

object GistSyncManager {
    private const val PERSONAL_FILE = "quickremind_data.json"
    private const val SHARED_BUY_FILE = "quickremind_shared_buy.json"
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    suspend fun syncBidirectional(
        config: AppConfig,
        localItems: List<ReminderItem>
    ): Result<SyncResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.token.isNotBlank()) { "請先填寫 GitHub Token（需勾選 gist 權限）" }

            if (config.sharedBuyGistId.isBlank()) {
                val merged = if (config.gistId.isNotBlank()) {
                    ReminderMerger.merge(localItems, downloadRaw(config.token, config.gistId, PERSONAL_FILE))
                } else localItems
                val finalId = uploadRaw(config.token, config.gistId, PERSONAL_FILE, "QuickRemind v1.6 Cloud Sync", merged)
                SyncResult(gistId = finalId, sharedBuyGistId = "", mergedItems = merged)
            } else {
                val localDo = localItems.filter { it.category == ReminderCategory.DO }
                val localBuy = localItems.filter { it.category == ReminderCategory.BUY }

                val mergedDo = if (config.gistId.isNotBlank()) {
                    ReminderMerger.merge(localDo, downloadRaw(config.token, config.gistId, PERSONAL_FILE))
                } else localDo
                val finalPersonalId = uploadRaw(config.token, config.gistId, PERSONAL_FILE, "QuickRemind v1.6 Personal DO", mergedDo)

                val remoteBuy = downloadRaw(config.token, config.sharedBuyGistId, SHARED_BUY_FILE)
                val mergedBuy = ReminderMerger.merge(localBuy, remoteBuy)
                val finalSharedId = uploadRaw(config.token, config.sharedBuyGistId, SHARED_BUY_FILE, "QuickRemind v1.6 Shared Family BUY", mergedBuy)

                SyncResult(
                    gistId = finalPersonalId,
                    sharedBuyGistId = finalSharedId,
                    mergedItems = (mergedDo + mergedBuy).sortedByDescending { it.createdAt }
                )
            }
        }
    }

    private fun uploadRaw(token: String, gistId: String, fileName: String, desc: String, items: List<ReminderItem>): String {
        val payloadStr = json.encodeToString(BackupPayload(items = items))
        val bodyJson = buildJsonObject {
            put("description", desc)
            if (gistId.isBlank()) put("public", false)
            put("files", buildJsonObject {
                put(fileName, buildJsonObject { put("content", payloadStr) })
            })
        }.toString()

        val endpoint = if (gistId.isBlank()) "https://api.github.com/gists" else "https://api.github.com/gists/$gistId"
        val method = if (gistId.isBlank()) "POST" else "PATCH"

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            doOutput = true
        }
        conn.outputStream.use { it.write(bodyJson.toByteArray(Charsets.UTF_8)) }

        val code = conn.responseCode
        val resp = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.readText().orEmpty()
        if (code !in 200..299) error("上傳失敗 (HTTP $code)：請檢查 Token 是否已勾選 gist 權限")
        val obj = json.parseToJsonElement(resp).jsonObject
        return obj["id"]?.jsonPrimitive?.content ?: gistId
    }

    private fun downloadRaw(token: String, gistId: String, fileName: String): List<ReminderItem> {
        val conn = (URL("https://api.github.com/gists/$gistId").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        val code = conn.responseCode
        val resp = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.readText().orEmpty()
        if (code !in 200..299) error("下載失敗 (HTTP $code)：請檢查 Gist ID 或 Token")
        val root = json.parseToJsonElement(resp).jsonObject
        val content = root["files"]?.jsonObject?.get(fileName)?.jsonObject
            ?.get("content")?.jsonPrimitive?.content
            ?: return emptyList()
        return json.decodeFromString<BackupPayload>(content).items
    }
}
