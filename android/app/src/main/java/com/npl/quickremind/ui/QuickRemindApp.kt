package com.npl.quickremind.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.npl.quickremind.data.*
import com.npl.quickremind.nlp.VoiceParser
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickRemindApp(
    widthSizeClass: WindowWidthSizeClass,
    items: List<ReminderItem>,
    presets: List<QuickBuyPreset>,
    config: AppConfig,
    syncStatus: String,
    autoLaunchVoice: Boolean,
    onVoiceConsumed: () -> Unit,
    onAddBatch: (List<ReminderItem>) -> Unit,
    onUpdate: (ReminderItem) -> Unit,
    onCompleteWithRepeat: (ReminderItem) -> Unit,
    onSoftDelete: (ReminderItem) -> Unit,
    onRestoreItem: (ReminderItem) -> Unit,
    onPermanentDelete: (String) -> Unit,
    onEmptyTrash: () -> Unit,
    onSavePresets: (List<QuickBuyPreset>) -> Unit,
    onExportJson: () -> Unit,
    onExportCsv: () -> Unit,
    onImportJson: () -> Unit,
    onSaveConfig: (AppConfig) -> Unit,
    onGistSyncNow: () -> Unit,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit
) {
    val context = LocalContext.current
    var filterCategory by remember { mutableStateOf<ReminderCategory?>(null) }
    var timeFilter by remember { mutableStateOf(TimeFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var sortOption by remember { mutableStateOf(SortOption.DUE_DATE) }
    var showCompleted by remember { mutableStateOf(false) }
    var showTrashDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showVoiceTipsDialog by remember { mutableStateOf(false) }
    var showPresetDialog by remember { mutableStateOf(false) }
    var selectedItem by remember { mutableStateOf<ReminderItem?>(null) }
    var editingItem by remember { mutableStateOf<ReminderItem?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var isParsingVoice by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            scope.launch {
                isParsingVoice = true
                val outcome = VoiceParser.parseSmart(
                    rawText = spoken,
                    useAi = config.useGeminiAi,
                    apiKey = config.geminiApiKey
                )
                isParsingVoice = false
                onAddBatch(outcome.items)
                selectedItem = outcome.items.firstOrNull()
                val engineTag = if (outcome.usedAi) "✨ AI 解析" else "⚡ 離線解析"
                val msg = outcome.fallbackNote ?: "$engineTag：已新增 ${outcome.items.size} 項提醒"
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(msg)
            }
        }
    }

    fun launchVoice() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "yue-Hant-HK")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "例：12月5號前 做 出中六化學卷 同埋 買 狗尿板")
        }
        voiceLauncher.launch(intent)
    }

    LaunchedEffect(autoLaunchVoice) {
        if (autoLaunchVoice) {
            onVoiceConsumed()
            launchVoice()
        }
    }

    val today = LocalDate.now()
    val weekEnd = today.plusDays(7)

    val activeItems = remember(items, filterCategory, timeFilter, searchQuery, sortOption) {
        items.filter { item ->
            !item.isCompleted && !item.isDeleted &&
                (filterCategory == null || item.category == filterCategory) &&
                (searchQuery.isBlank() ||
                    item.title.contains(searchQuery.trim(), ignoreCase = true) ||
                    item.notes.contains(searchQuery.trim(), ignoreCase = true)) &&
                when (timeFilter) {
                    TimeFilter.ALL -> true
                    TimeFilter.OVERDUE -> item.dueDate?.let { LocalDate.parse(it).isBefore(today) } == true
                    TimeFilter.TODAY -> item.dueDate == today.toString()
                    TimeFilter.THIS_WEEK -> item.dueDate?.let {
                        val d = LocalDate.parse(it)
                        !d.isBefore(today) && !d.isAfter(weekEnd)
                    } == true
                }
        }.sortedWith(
            compareByDescending<ReminderItem> { it.isPinned }.then(
                when (sortOption) {
                    SortOption.DUE_DATE -> compareBy(nullsLast()) { it.dueDate }
                    SortOption.CREATED_AT -> compareByDescending { it.createdAt }
                    SortOption.NAME -> compareBy { it.title }
                }
            )
        )
    }

    val completedItems = remember(items, searchQuery) {
        items.filter {
            it.isCompleted && !it.isDeleted &&
                (searchQuery.isBlank() || it.title.contains(searchQuery.trim(), ignoreCase = true))
        }
    }
    val trashItems = remember(items) { items.filter { it.isDeleted } }
    val isExpanded = widthSizeClass != WindowWidthSizeClass.Compact

    fun triggerDeleteWithUndo(item: ReminderItem) {
        onSoftDelete(item)
        if (selectedItem?.id == item.id) selectedItem = null
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val res = snackbarHostState.showSnackbar(
                message = "已移至垃圾桶：${item.resolvedIcon()} ${item.title}",
                actionLabel = "復原",
                duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed) onRestoreItem(item)
        }
    }

    fun triggerCompleteWithUndo(item: ReminderItem) {
        onCompleteWithRepeat(item)
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val res = snackbarHostState.showSnackbar(
                message = "已完成：${item.resolvedIcon()} ${item.title}",
                actionLabel = "復原",
                duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed) {
                onUpdate(item.copy(isCompleted = false, completedAt = null, updatedAt = System.currentTimeMillis()))
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("快記提醒 v1.6", fontWeight = FontWeight.Bold)
                        val engineHint = if (config.useGeminiAi && config.geminiApiKey.isNotBlank()) "✨ AI 語音" else "⚡ 離線免 VPN"
                        val sub = listOf(engineHint, syncStatus).filter { it.isNotBlank() }.joinToString(" • ")
                        Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                },
                actions = {
                    IconButton(onClick = { showVoiceTipsDialog = true }) { Icon(Icons.Default.HelpOutline, "語音講法貼士") }
                    IconButton(onClick = { showSettingsDialog = true }) { Icon(Icons.Default.Settings, "同步與雙引擎設定") }
                    IconButton(onClick = { showTrashDialog = true }) {
                        BadgedBox(badge = { if (trashItems.isNotEmpty()) Badge { Text("${trashItems.size}") } }) {
                            Icon(Icons.Default.DeleteOutline, "垃圾桶")
                        }
                    }
                    IconButton(onClick = onToggleTheme) {
                        Icon(if (isDarkTheme) Icons.Default.LightMode else Icons.Default.DarkMode, "主題")
                    }
                    IconButton(onClick = onExportJson) { Icon(Icons.Default.FileUpload, "匯出 JSON") }
                    IconButton(onClick = onImportJson) { Icon(Icons.Default.FileDownload, "匯入 JSON") }
                }
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallFloatingActionButton(
                    onClick = { showAddDialog = true },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                ) { Icon(Icons.Default.Add, "手動新增") }
                ExtendedFloatingActionButton(
                    onClick = { if (!isParsingVoice) launchVoice() },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = Color.White,
                    icon = { Icon(Icons.Default.Mic, "語音輸入") },
                    text = { Text(if (isParsingVoice) "解析中..." else "語音快記", fontWeight = FontWeight.Bold) }
                )
            }
        }
    ) { padding ->
        Row(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (isExpanded) {
                NavigationRail {
                    NavigationRailItem(selected = filterCategory == null, onClick = { filterCategory = null }, icon = { Icon(Icons.Default.List, null) }, label = { Text("全部") })
                    NavigationRailItem(selected = filterCategory == ReminderCategory.DO, onClick = { filterCategory = ReminderCategory.DO }, icon = { Icon(Icons.Default.TaskAlt, null) }, label = { Text("要做") })
                    NavigationRailItem(selected = filterCategory == ReminderCategory.BUY, onClick = { filterCategory = ReminderCategory.BUY }, icon = { Icon(Icons.Default.ShoppingCart, null) }, label = { Text("要買") })
                }
            }

            Column(modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = 12.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜尋事項或備註關鍵字...") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) { Icon(Icons.Default.Close, "清除") }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                )

                // 常用購物快捷列
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp)
                ) {
                    Text("⚡ 快捷買：", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    presets.forEach { preset ->
                        AssistChip(
                            onClick = {
                                val nowMs = System.currentTimeMillis()
                                onAddBatch(
                                    listOf(
                                        ReminderItem(
                                            title = preset.title,
                                            icon = preset.icon,
                                            category = ReminderCategory.BUY,
                                            createdAt = nowMs,
                                            updatedAt = nowMs
                                        )
                                    )
                                )
                                scope.launch {
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                    snackbarHostState.showSnackbar("已加入購物清單：${preset.icon} ${preset.title}")
                                }
                            },
                            label = { Text("${preset.icon} ${preset.title}") }
                        )
                    }
                    AssistChip(onClick = { showPresetDialog = true }, label = { Text("+ 自訂") })
                }

                // 分類 + 時間篩選
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp)
                ) {
                    if (!isExpanded) {
                        FilterChip(selected = filterCategory == null, onClick = { filterCategory = null }, label = { Text("全部") })
                        FilterChip(selected = filterCategory == ReminderCategory.DO, onClick = { filterCategory = ReminderCategory.DO }, label = { Text("要做") })
                        FilterChip(selected = filterCategory == ReminderCategory.BUY, onClick = { filterCategory = ReminderCategory.BUY }, label = { Text("要買") })
                    }
                    FilterChip(selected = timeFilter == TimeFilter.ALL, onClick = { timeFilter = TimeFilter.ALL }, label = { Text("不限") })
                    FilterChip(selected = timeFilter == TimeFilter.OVERDUE, onClick = { timeFilter = TimeFilter.OVERDUE }, label = { Text("🔴 過期") })
                    FilterChip(selected = timeFilter == TimeFilter.TODAY, onClick = { timeFilter = TimeFilter.TODAY }, label = { Text("🟠 今日") })
                    FilterChip(selected = timeFilter == TimeFilter.THIS_WEEK, onClick = { timeFilter = TimeFilter.THIS_WEEK }, label = { Text("本週") })
                }

                // 排序
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                    FilterChip(selected = sortOption == SortOption.DUE_DATE, onClick = { sortOption = SortOption.DUE_DATE }, label = { Text("快到期") })
                    FilterChip(selected = sortOption == SortOption.CREATED_AT, onClick = { sortOption = SortOption.CREATED_AT }, label = { Text("輸入日期") })
                    FilterChip(selected = sortOption == SortOption.NAME, onClick = { sortOption = SortOption.NAME }, label = { Text("名稱") })
                }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                    items(activeItems, key = { it.id }) { item ->
                        ReminderCard(
                            item = item,
                            today = today,
                            onToggleComplete = { triggerCompleteWithUndo(item) },
                            onSnoozeOneDay = {
                                val next = (item.dueDate?.let { LocalDate.parse(it) } ?: LocalDate.now()).plusDays(1)
                                onUpdate(item.copy(dueDate = next.toString(), updatedAt = System.currentTimeMillis()))
                            },
                            onDelete = { triggerDeleteWithUndo(item) },
                            onClick = {
                                selectedItem = item
                                if (!isExpanded) editingItem = item
                            }
                        )
                    }

                    if (completedItems.isNotEmpty()) {
                        item {
                            TextButton(onClick = { showCompleted = !showCompleted }) {
                                Text("已完成紀錄 (${completedItems.size}) ${if (showCompleted) "▲" else "▼"}")
                            }
                        }
                        if (showCompleted) {
                            items(completedItems, key = { it.id }) { item ->
                                ReminderCard(
                                    item = item,
                                    today = today,
                                    onToggleComplete = { onUpdate(item.copy(isCompleted = false, completedAt = null, updatedAt = System.currentTimeMillis())) },
                                    onSnoozeOneDay = {},
                                    onDelete = { triggerDeleteWithUndo(item) },
                                    onClick = { selectedItem = item }
                                )
                            }
                        }
                    }
                    item { Spacer(Modifier.height(80.dp)) }
                }
            }

            if (isExpanded) {
                VerticalDivider()
                Box(modifier = Modifier.weight(0.85f).fillMaxHeight().padding(18.dp)) {
                    selectedItem?.let { item ->
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center
                                ) { Text(item.resolvedIcon(), fontSize = 26.sp) }
                                Text(item.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            }
                            Text("類別：${if (item.category == ReminderCategory.BUY) "🛒 要買" else "✅ 要做"}")
                            Text("到期日：${item.dueDate ?: "無指定"} ${item.dueTime ?: ""}")
                            Text("重複：${repeatLabel(item.repeatRule)} • 預警：${if (item.advanceNotifyDays == 0) "當日" else "提前 ${item.advanceNotifyDays} 日"}")

                            if (item.notes.isNotBlank()) {
                                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                                    Text("📝 備註：\n${item.notes}", modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            if (item.linkUrl.isNotBlank()) {
                                OutlinedButton(onClick = {
                                    val url = if (item.linkUrl.startsWith("http")) item.linkUrl else "https://${item.linkUrl}"
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                }) {
                                    Icon(Icons.Default.OpenInNew, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("開啟連結")
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { editingItem = item }) { Text("✏️ 編輯 / 換 Icon") }
                                OutlinedButton(onClick = {
                                    val updated = item.copy(isPinned = !item.isPinned, updatedAt = System.currentTimeMillis())
                                    onUpdate(updated)
                                    selectedItem = updated
                                }) { Text(if (item.isPinned) "取消置頂" else "置頂") }
                            }
                            OutlinedButton(onClick = { triggerDeleteWithUndo(item) }) { Text("🗑️ 移至垃圾桶") }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                            OutlinedButton(onClick = onExportCsv) { Text("📊 匯出 CSV 表格") }
                        }
                    } ?: Text("點選左側項目檢視詳情或更換 Icon，或按右下角「語音快記」。", Modifier.align(Alignment.Center))
                }
            }
        }
    }

    if (showAddDialog) {
        ItemEditorDialog(
            initial = null,
            onDismiss = { showAddDialog = false },
            onConfirm = { newItem -> onAddBatch(listOf(newItem)); showAddDialog = false }
        )
    }

    editingItem?.let { target ->
        ItemEditorDialog(
            initial = target,
            onDismiss = { editingItem = null },
            onConfirm = { updated -> onUpdate(updated); selectedItem = updated; editingItem = null }
        )
    }

    if (showPresetDialog) {
        PresetManagerDialog(
            presets = presets,
            onDismiss = { showPresetDialog = false },
            onSave = { updated -> onSavePresets(updated); showPresetDialog = false }
        )
    }

    if (showVoiceTipsDialog) {
        AlertDialog(
            onDismissRequest = { showVoiceTipsDialog = false },
            title = { Text("🎙️ 語音最準講法公式") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("公式：[日期／重複] + [時間(可選)] + [買/做] + [事項]", fontWeight = FontWeight.Bold)
                    Text("• 無日期購物：「買 狗尿板」")
                    Text("• 指定日期：「12月5號前 出中六化學卷」")
                    Text("• 相對日期：「下星期三 下午3點 開會」")
                    Text("• 口語日期：「月尾 交水電費」、「大後日 洗車」")
                    Text("• 重複＋預警：「每月1號 買狗糧 提前1日」")
                    Text("• 一次講多項：用「同埋」或「仲有」隔開，例如：「買狗尿板 同埋 聽日 交中六化學卷」")
                }
            },
            confirmButton = { Button(onClick = { showVoiceTipsDialog = false }) { Text("明白") } }
        )
    }

    if (showTrashDialog) {
        AlertDialog(
            onDismissRequest = { showTrashDialog = false },
            title = { Text("🗑️ 垃圾桶 (${trashItems.size})") },
            text = {
                if (trashItems.isEmpty()) Text("垃圾桶目前是空的。")
                else LazyColumn(modifier = Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(trashItems, key = { it.id }) { tItem ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("${tItem.resolvedIcon()} ${tItem.title}", modifier = Modifier.weight(1f))
                            TextButton(onClick = { onRestoreItem(tItem) }) { Text("復原") }
                            TextButton(onClick = { onPermanentDelete(tItem.id) }) { Text("清除") }
                        }
                    }
                }
            },
            confirmButton = {
                if (trashItems.isNotEmpty()) TextButton(onClick = { onEmptyTrash(); showTrashDialog = false }) { Text("清空全部") }
            },
            dismissButton = { TextButton(onClick = { showTrashDialog = false }) { Text("關閉") } }
        )
    }

    if (showSettingsDialog) {
        var token by remember { mutableStateOf(config.token) }
        var gistId by remember { mutableStateOf(config.gistId) }
        var sharedBuyGistId by remember { mutableStateOf(config.sharedBuyGistId) }
        var autoSync by remember { mutableStateOf(config.autoSync) }
        var morningBriefing by remember { mutableStateOf(config.morningBriefing) }
        var useGeminiAi by remember { mutableStateOf(config.useGeminiAi) }
        var geminiApiKey by remember { mutableStateOf(config.geminiApiKey) }

        AlertDialog(
            onDismissRequest = { showSettingsDialog = false },
            title = { Text("⚙️ 雙引擎語音、同步與簡報") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text("🎙️ 語音解析引擎", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = useGeminiAi, onCheckedChange = { useGeminiAi = it })
                        Text("啟用 Gemini AI 語音解析（需開 VPN，預設關閉；失敗會自動轉離線）", style = MaterialTheme.typography.bodySmall)
                    }
                    if (useGeminiAi) {
                        OutlinedTextField(value = geminiApiKey, onValueChange = { geminiApiKey = it }, label = { Text("Gemini API Key (AIza...)") }, singleLine = true)
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text("☁️ GitHub Gist 雲端同步", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(value = token, onValueChange = { token = it }, label = { Text("GitHub Token (需勾選 gist)") }, singleLine = true)
                    OutlinedTextField(value = gistId, onValueChange = { gistId = it }, label = { Text("個人主 Gist ID（首次留空自動建立）") }, singleLine = true)
                    OutlinedTextField(
                        value = sharedBuyGistId,
                        onValueChange = { sharedBuyGistId = it },
                        label = { Text("👨‍👩‍👦 家庭共享「要買」Gist ID（選填）") },
                        singleLine = true
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = autoSync, onCheckedChange = { autoSync = it })
                        Text("開啟自動靜默雙向同步")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = morningBriefing, onCheckedChange = { morningBriefing = it })
                        Text("☀️ 每日 08:00 發送「今日待辦簡報」")
                    }
                    Button(
                        onClick = {
                            onSaveConfig(AppConfig(token, gistId, sharedBuyGistId, autoSync, morningBriefing, useGeminiAi, geminiApiKey))
                            onGistSyncNow()
                            showSettingsDialog = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("🔄 立即智能雙向同步") }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onSaveConfig(AppConfig(token, gistId, sharedBuyGistId, autoSync, morningBriefing, useGeminiAi, geminiApiKey))
                    showSettingsDialog = false
                }) { Text("儲存") }
            },
            dismissButton = { TextButton(onClick = { showSettingsDialog = false }) { Text("取消") } }
        )
    }
}

private fun repeatLabel(rule: RepeatRule) = when (rule) {
    RepeatRule.NONE -> "不重複"
    RepeatRule.DAILY -> "每日"
    RepeatRule.WEEKLY -> "每週"
    RepeatRule.MONTHLY -> "每月"
}

@Composable
private fun ReminderCard(
    item: ReminderItem,
    today: LocalDate,
    onToggleComplete: () -> Unit,
    onSnoozeOneDay: () -> Unit,
    onDelete: () -> Unit,
    onClick: () -> Unit
) {
    val parsedDue = item.dueDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val statusColor = when {
        item.isCompleted -> Color(0xFF10B981)
        parsedDue != null && parsedDue.isBefore(today) -> Color(0xFFEF4444)
        parsedDue != null && parsedDue == today -> Color(0xFFF59E0B)
        item.category == ReminderCategory.BUY -> Color(0xFF8B5CF6)
        else -> Color(0xFF4F46E5)
    }

    ElevatedCard(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = item.isCompleted, onCheckedChange = { onToggleComplete() })

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(statusColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) { Text(item.resolvedIcon(), fontSize = 20.sp) }

            Column(modifier = Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(
                    text = (if (item.isPinned) "📌 " else "") + item.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textDecoration = if (item.isCompleted) TextDecoration.LineThrough else null
                )
                val meta = buildString {
                    append(if (item.category == ReminderCategory.BUY) "要買" else "要做")
                    item.dueDate?.let { append(" • $it") }
                    item.dueTime?.let { append(" $it") }
                    if (item.repeatRule != RepeatRule.NONE) append(" • 🔁${repeatLabel(item.repeatRule)}")
                    if (item.advanceNotifyDays > 0) append(" • 🔔提前${item.advanceNotifyDays}日")
                    if (item.notes.isNotBlank()) append(" • 📝")
                    if (item.linkUrl.isNotBlank()) append(" • 🔗")
                }
                Text(meta, style = MaterialTheme.typography.bodySmall, color = statusColor)
            }
            if (!item.isCompleted && item.dueDate != null) {
                TextButton(onClick = onSnoozeOneDay) { Text("+1日") }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.DeleteOutline, "刪除", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ItemEditorDialog(
    initial: ReminderItem?,
    onDismiss: () -> Unit,
    onConfirm: (ReminderItem) -> Unit
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }
    var linkUrl by remember { mutableStateOf(initial?.linkUrl ?: "") }
    var category by remember { mutableStateOf(initial?.category ?: ReminderCategory.DO) }
    var selectedIcon by remember { mutableStateOf(initial?.icon ?: "") }
    var dueDate by remember { mutableStateOf(initial?.dueDate ?: "") }
    var dueTime by remember { mutableStateOf(initial?.dueTime ?: "") }
    var repeatRule by remember { mutableStateOf(initial?.repeatRule ?: RepeatRule.NONE) }
    var advanceDays by remember { mutableIntStateOf(initial?.advanceNotifyDays ?: 0) }

    val previewIcon = selectedIcon.ifBlank { IconMapper.infer(title, category) }
    val today = LocalDate.now()

    fun openDatePicker() {
        val base = runCatching { LocalDate.parse(dueDate) }.getOrDefault(today)
        DatePickerDialog(context, { _, y, m, d ->
            dueDate = "%04d-%02d-%02d".format(y, m + 1, d)
        }, base.year, base.monthValue - 1, base.dayOfMonth).show()
    }

    fun openTimePicker() {
        val base = runCatching { LocalTime.parse(dueTime) }.getOrDefault(LocalTime.of(9, 0))
        TimePickerDialog(context, { _, h, min ->
            dueTime = "%02d:%02d".format(h, min)
        }, base.hour, base.minute, true).show()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新增提醒" else "編輯提醒與備註") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("事項名稱") }, singleLine = true)

                Text("選擇事項 Icon（目前：$previewIcon）", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    IconMapper.palette.forEach { emoji ->
                        val isSel = previewIcon == emoji
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(if (isSel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .border(
                                    width = if (isSel) 2.dp else 1.dp,
                                    color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    shape = CircleShape
                                )
                                .clickable { selectedIcon = emoji },
                            contentAlignment = Alignment.Center
                        ) { Text(emoji, fontSize = 18.sp) }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = category == ReminderCategory.DO, onClick = { category = ReminderCategory.DO }, label = { Text("要做") })
                    FilterChip(selected = category == ReminderCategory.BUY, onClick = { category = ReminderCategory.BUY }, label = { Text("要買") })
                }

                Text("到期日與時間", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    AssistChip(onClick = { dueDate = today.toString() }, label = { Text("今日") })
                    AssistChip(onClick = { dueDate = today.plusDays(1).toString() }, label = { Text("聽日") })
                    AssistChip(onClick = { dueDate = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).toString() }, label = { Text("下週一") })
                    if (dueDate.isNotEmpty() || dueTime.isNotEmpty()) {
                        AssistChip(onClick = { dueDate = ""; dueTime = "" }, label = { Text("清除") })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { openDatePicker() }, modifier = Modifier.weight(1f)) {
                        Text(if (dueDate.isBlank()) "📅 揀日期" else "📅 $dueDate")
                    }
                    OutlinedButton(onClick = { openTimePicker() }, modifier = Modifier.weight(1f)) {
                        Text(if (dueTime.isBlank()) "⏰ 揀時間" else "⏰ $dueTime")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    RepeatRule.entries.forEach { r ->
                        FilterChip(selected = repeatRule == r, onClick = { repeatRule = r }, label = { Text(repeatLabel(r)) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "當日", 1 to "提前1日", 3 to "提前3日").forEach { (d, lbl) ->
                        FilterChip(selected = advanceDays == d, onClick = { advanceDays = d }, label = { Text(lbl) })
                    }
                }

                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("📝 備註（選填）") }, maxLines = 3)
                OutlinedTextField(value = linkUrl, onValueChange = { linkUrl = it }, label = { Text("🔗 參考／網購連結（選填）") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = {
                if (title.isNotBlank()) {
                    val nowMs = System.currentTimeMillis()
                    val finalIcon = selectedIcon.ifBlank { IconMapper.infer(title.trim(), category) }
                    onConfirm(
                        (initial ?: ReminderItem(title = title.trim())).copy(
                            title = title.trim(),
                            icon = finalIcon,
                            notes = notes.trim(),
                            linkUrl = linkUrl.trim(),
                            category = category,
                            dueDate = dueDate.trim().ifEmpty { null },
                            dueTime = dueTime.trim().ifEmpty { null },
                            repeatRule = repeatRule,
                            advanceNotifyDays = advanceDays,
                            updatedAt = nowMs
                        )
                    )
                }
            }) { Text("儲存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun PresetManagerDialog(
    presets: List<QuickBuyPreset>,
    onDismiss: () -> Unit,
    onSave: (List<QuickBuyPreset>) -> Unit
) {
    var list by remember { mutableStateOf(presets) }
    var newTitle by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("⚡ 管理常用購物快捷鍵") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = newTitle, onValueChange = { newTitle = it }, label = { Text("新增常用項目") }, modifier = Modifier.weight(1f), singleLine = true)
                    Button(onClick = {
                        if (newTitle.isNotBlank()) {
                            list = list + QuickBuyPreset(newTitle.trim(), IconMapper.infer(newTitle.trim(), ReminderCategory.BUY))
                            newTitle = ""
                        }
                    }) { Text("加入") }
                }
                LazyColumn(modifier = Modifier.heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(list) { preset ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("${preset.icon} ${preset.title}", modifier = Modifier.weight(1f))
                            TextButton(onClick = { list = list - preset }) { Text("移除") }
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(list) }) { Text("完成") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
