package com.npl.quickremind

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.lifecycleScope
import com.npl.quickremind.data.*
import com.npl.quickremind.notify.DailyBriefingWorker
import com.npl.quickremind.notify.ReminderScheduler
import com.npl.quickremind.sync.GistSyncManager
import com.npl.quickremind.ui.QuickRemindApp
import com.npl.quickremind.widget.QuickRemindWidgetProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID

private val LightColors = lightColorScheme(
    primary = Color(0xFF4F46E5),
    secondary = Color(0xFF7C3AED),
    background = Color(0xFFF8FAFC),
    surface = Color(0xFFFFFFFF)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF818CF8),
    secondary = Color(0xFFA78BFA),
    background = Color(0xFF0F172A),
    surface = Color(0xFF1E293B)
)

class MainActivity : ComponentActivity() {
    private lateinit var repo: ReminderRepository
    private var itemsState = mutableStateOf<List<ReminderItem>>(emptyList())
    private var presetsState = mutableStateOf<List<QuickBuyPreset>>(emptyList())
    private var configState = mutableStateOf(AppConfig())
    private var syncStatusState = mutableStateOf("")
    private var pendingImportItems = mutableStateOf<List<ReminderItem>?>(null)
    private var debounceSyncJob: Job? = null

    private val exportJsonLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri?.let {
            contentResolver.openOutputStream(it)?.use { os ->
                os.write(repo.exportJson(itemsState.value).toByteArray())
            }
            Toast.makeText(this, "已匯出 JSON 備份", Toast.LENGTH_SHORT).show()
        }
    }

    private val exportCsvLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        uri?.let {
            contentResolver.openOutputStream(it)?.use { os ->
                os.write(repo.exportCsv(itemsState.value).toByteArray())
            }
            Toast.makeText(this, "已匯出 CSV 表格", Toast.LENGTH_SHORT).show()
        }
    }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            val raw = contentResolver.openInputStream(it)?.bufferedReader()?.readText() ?: return@let
            repo.parseImportJson(raw).onSuccess { imported ->
                pendingImportItems.value = imported
            }.onFailure {
                Toast.makeText(this, "匯入失敗：JSON 格式錯誤", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    private fun persist(updated: List<ReminderItem>, triggerAutoSync: Boolean = true) {
        itemsState.value = updated
        repo.saveAll(updated)
        updated.forEach { ReminderScheduler.schedule(this, it) }
        QuickRemindWidgetProvider.refreshAll(this)
        if (triggerAutoSync) scheduleDebouncedSync()
    }

    private fun scheduleDebouncedSync() {
        val cfg = configState.value
        if (!cfg.autoSync || cfg.token.isBlank()) return
        debounceSyncJob?.cancel()
        debounceSyncJob = lifecycleScope.launch {
            syncStatusState.value = "☁️ 等待同步..."
            delay(3000)
            runBidirectionalSync(silent = true)
        }
    }

    private fun runBidirectionalSync(silent: Boolean) {
        val cfg = configState.value
        if (cfg.token.isBlank()) {
            if (!silent) Toast.makeText(this, "請先填寫 GitHub Token", Toast.LENGTH_SHORT).show()
            return
        }
        syncStatusState.value = "☁️ 同步中..."
        lifecycleScope.launch {
            GistSyncManager.syncBidirectional(cfg, itemsState.value)
                .onSuccess { res ->
                    if (res.gistId != cfg.gistId || res.sharedBuyGistId != cfg.sharedBuyGistId) {
                        val updatedCfg = cfg.copy(gistId = res.gistId, sharedBuyGistId = res.sharedBuyGistId)
                        configState.value = updatedCfg
                        repo.saveConfig(updatedCfg)
                    }
                    persist(res.mergedItems, triggerAutoSync = false)
                    val hhmm = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
                    val modeHint = if (res.sharedBuyGistId.isNotBlank()) "家庭共享" else "已同步"
                    syncStatusState.value = "☁️ $modeHint $hhmm"
                    if (!silent) Toast.makeText(this@MainActivity, "智能雙向同步完成（共 ${res.mergedItems.size} 項）", Toast.LENGTH_SHORT).show()
                }
                .onFailure { err ->
                    syncStatusState.value = "⚠️ 同步失敗"
                    if (!silent) Toast.makeText(this@MainActivity, err.message ?: "同步失敗", Toast.LENGTH_LONG).show()
                }
        }
    }

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = ReminderRepository(this)
        ReminderScheduler.createChannel(this)
        itemsState.value = repo.loadAll()
        presetsState.value = repo.loadPresets()
        configState.value = repo.loadConfig()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        DailyBriefingWorker.scheduleDailyAt8AM(this, configState.value.morningBriefing)

        if (configState.value.autoSync && configState.value.token.isNotBlank() && configState.value.gistId.isNotBlank()) {
            runBidirectionalSync(silent = true)
        }

        val launchVoiceFromWidget = intent?.getBooleanExtra("launch_voice", false) == true

        setContent {
            val windowSizeClass = calculateWindowSizeClass(this)
            val systemDark = isSystemInDarkTheme()
            var isDark by remember { mutableStateOf(systemDark) }
            var autoVoice by remember { mutableStateOf(launchVoiceFromWidget) }

            MaterialTheme(colorScheme = if (isDark) DarkColors else LightColors) {
                QuickRemindApp(
                    widthSizeClass = windowSizeClass.widthSizeClass,
                    items = itemsState.value,
                    presets = presetsState.value,
                    config = configState.value,
                    syncStatus = syncStatusState.value,
                    autoLaunchVoice = autoVoice,
                    onVoiceConsumed = { autoVoice = false },
                    onAddBatch = { batch -> persist(batch + itemsState.value) },
                    onUpdate = { updatedItem ->
                        persist(itemsState.value.map { if (it.id == updatedItem.id) updatedItem else it })
                    },
                    onCompleteWithRepeat = { item ->
                        val nowMs = System.currentTimeMillis()
                        val completed = item.copy(isCompleted = true, completedAt = nowMs, updatedAt = nowMs)
                        val list = itemsState.value.map { if (it.id == item.id) completed else it }.toMutableList()
                        if (item.repeatRule != RepeatRule.NONE) {
                            val baseDate = item.dueDate?.let { LocalDate.parse(it) } ?: LocalDate.now()
                            val nextDate = when (item.repeatRule) {
                                RepeatRule.DAILY -> baseDate.plusDays(1)
                                RepeatRule.WEEKLY -> baseDate.plusWeeks(1)
                                RepeatRule.MONTHLY -> baseDate.plusMonths(1)
                                RepeatRule.NONE -> baseDate
                            }
                            list.add(
                                0,
                                item.copy(
                                    id = UUID.randomUUID().toString(),
                                    dueDate = nextDate.toString(),
                                    isCompleted = false,
                                    completedAt = null,
                                    createdAt = nowMs,
                                    updatedAt = nowMs
                                )
                            )
                        }
                        persist(list)
                    },
                    onSoftDelete = { item ->
                        val nowMs = System.currentTimeMillis()
                        ReminderScheduler.cancel(this, item.id)
                        persist(itemsState.value.map {
                            if (it.id == item.id) it.copy(isDeleted = true, deletedAt = nowMs, updatedAt = nowMs) else it
                        })
                    },
                    onRestoreItem = { item ->
                        val nowMs = System.currentTimeMillis()
                        persist(itemsState.value.map {
                            if (it.id == item.id) it.copy(isDeleted = false, deletedAt = null, updatedAt = nowMs) else it
                        })
                    },
                    onPermanentDelete = { id ->
                        ReminderScheduler.cancel(this, id)
                        persist(itemsState.value.filterNot { it.id == id })
                    },
                    onEmptyTrash = {
                        itemsState.value.filter { it.isDeleted }.forEach { ReminderScheduler.cancel(this, it.id) }
                        persist(itemsState.value.filterNot { it.isDeleted })
                    },
                    onSavePresets = { updated ->
                        presetsState.value = updated
                        repo.savePresets(updated)
                    },
                    onExportJson = { exportJsonLauncher.launch("QuickRemind-v1.6-${LocalDate.now()}.json") },
                    onExportCsv = { exportCsvLauncher.launch("QuickRemind-v1.6-${LocalDate.now()}.csv") },
                    onImportJson = { importLauncher.launch(arrayOf("application/json")) },
                    onSaveConfig = { cfg ->
                        configState.value = cfg
                        repo.saveConfig(cfg)
                        DailyBriefingWorker.scheduleDailyAt8AM(this, cfg.morningBriefing)
                    },
                    onGistSyncNow = { runBidirectionalSync(silent = false) },
                    isDarkTheme = isDark,
                    onToggleTheme = { isDark = !isDark }
                )

                pendingImportItems.value?.let { imported ->
                    AlertDialog(
                        onDismissRequest = { pendingImportItems.value = null },
                        title = { Text("匯入 ${imported.size} 項紀錄") },
                        text = { Text("請選擇要「智能合併」至現有清單，還是「覆蓋」全部資料？") },
                        confirmButton = {
                            Button(onClick = {
                                persist(ReminderMerger.merge(itemsState.value, imported))
                                pendingImportItems.value = null
                                Toast.makeText(this, "已按時間戳智能合併匯入", Toast.LENGTH_SHORT).show()
                            }) { Text("智能合併") }
                        },
                        dismissButton = {
                            OutlinedButton(onClick = {
                                persist(imported)
                                pendingImportItems.value = null
                                Toast.makeText(this, "已覆蓋匯入", Toast.LENGTH_SHORT).show()
                            }) { Text("覆蓋") }
                        }
                    )
                }
            }
        }
    }
}
