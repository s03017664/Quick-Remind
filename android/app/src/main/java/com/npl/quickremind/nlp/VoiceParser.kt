package com.npl.quickremind.nlp

import com.npl.quickremind.data.IconMapper
import com.npl.quickremind.data.ReminderCategory
import com.npl.quickremind.data.ReminderItem
import com.npl.quickremind.data.RepeatRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.net.HttpURLConnection
import java.net.URL
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

@Serializable
private data class AiParsedDto(
    val title: String,
    val category: String = "DO",
    val dueDate: String? = null,
    val dueTime: String? = null,
    val repeatRule: String = "NONE",
    val advanceNotifyDays: Int = 0,
    val notes: String = ""
)

data class VoiceParseOutcome(
    val items: List<ReminderItem>,
    val usedAi: Boolean,
    val fallbackNote: String? = null
)

object VoiceParser {
    private val buyKeywords = listOf("買", "入貨", "補貨", "訂購", "網購", "超市", "要買")
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 雙引擎入口：
     * - 預設（useAi = false 或無 Key）：即時使用強化離線廣東話引擎（0.1秒，免 VPN）
     * - 開啟 AI 且有 Key：優先呼叫 Gemini Flash 解析；若無 VPN / 逾時 / 失敗，自動無縫跌落離線引擎
     */
    suspend fun parseSmart(
        rawText: String,
        useAi: Boolean,
        apiKey: String,
        today: LocalDate = LocalDate.now()
    ): VoiceParseOutcome {
        if (useAi && apiKey.isNotBlank()) {
            val aiResult = callGemini(rawText, apiKey, today)
            if (aiResult.isSuccess) {
                val parsed = aiResult.getOrDefault(emptyList())
                if (parsed.isNotEmpty()) {
                    return VoiceParseOutcome(items = parsed, usedAi = true)
                }
            }
            val offline = parseMultipleOffline(rawText, today)
            return VoiceParseOutcome(
                items = offline,
                usedAi = false,
                fallbackNote = "AI 連線失敗（可能未開 VPN），已自動改用離線廣東話引擎"
            )
        }
        return VoiceParseOutcome(items = parseMultipleOffline(rawText, today), usedAi = false)
    }

    private suspend fun callGemini(
        rawText: String,
        apiKey: String,
        today: LocalDate
    ): Result<List<ReminderItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val dowMap = mapOf(
                DayOfWeek.MONDAY to "星期一", DayOfWeek.TUESDAY to "星期二",
                DayOfWeek.WEDNESDAY to "星期三", DayOfWeek.THURSDAY to "星期四",
                DayOfWeek.FRIDAY to "星期五", DayOfWeek.SATURDAY to "星期六",
                DayOfWeek.SUNDAY to "星期日"
            )
            val prompt = """
你是香港廣東話待辦與購物提醒解析助手。
今日日期：${today}（${dowMap[today.dayOfWeek]}）。
請把以下語音文字拆解成 JSON 陣列（只輸出純 JSON 陣列，不要 markdown 標記）：
欄位：
- title: 乾淨簡短的事項名稱（去除日期、時間及「記得/我要/買」等贅字）
- category: "BUY"（購物/買嘢/補貨）或 "DO"（待辦/工作/交文件）
- dueDate: "YYYY-MM-DD" 或 null（沒提日期就是 null）
- dueTime: "HH:mm" 或 null（沒提時間就是 null）
- repeatRule: "NONE" | "DAILY" | "WEEKLY" | "MONTHLY"
- advanceNotifyDays: 0 | 1 | 3
- notes: 補充備註（若無則 ""）

語音內容：$rawText
            """.trimIndent()

            val body = buildJsonObject {
                put("contents", buildJsonArray {
                    add(buildJsonObject {
                        put("parts", buildJsonArray {
                            add(buildJsonObject { put("text", prompt) })
                        })
                    })
                })
                put("generationConfig", buildJsonObject {
                    put("responseMimeType", "application/json")
                    put("temperature", 0.1)
                })
            }.toString()

            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent?key=$apiKey")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 6000
                readTimeout = 8000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                doOutput = true
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            val resp = conn.inputStream.bufferedReader().readText()
            val root = json.parseToJsonElement(resp).jsonObject
            val rawJsonText = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("content")?.jsonObject?.get("parts")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("text")?.jsonPrimitive?.content
                ?.replace("```json", "")?.replace("```", "")?.trim()
                ?: error("Empty AI response")

            val dtos = json.decodeFromString<List<AiParsedDto>>(rawJsonText)
            val nowMs = System.currentTimeMillis()
            dtos.filter { it.title.isNotBlank() }.map { dto ->
                val cat = if (dto.category.uppercase() == "BUY") ReminderCategory.BUY else ReminderCategory.DO
                val rep = runCatching { RepeatRule.valueOf(dto.repeatRule.uppercase()) }.getOrDefault(RepeatRule.NONE)
                val validDate = dto.dueDate?.takeIf { Regex("^\d{4}-\d{2}-\d{2}$").matches(it) }
                val validTime = dto.dueTime?.takeIf { Regex("^\d{2}:\d{2}$").matches(it) }
                ReminderItem(
                    title = dto.title.trim(),
                    icon = IconMapper.infer(dto.title.trim(), cat),
                    notes = dto.notes.trim(),
                    category = cat,
                    dueDate = validDate,
                    dueTime = validTime,
                    repeatRule = rep,
                    advanceNotifyDays = dto.advanceNotifyDays.coerceIn(0, 3),
                    createdAt = nowMs,
                    updatedAt = nowMs
                )
            }
        }
    }

    /**
     * 強化版離線廣東話語音解析（免 VPN、免 API、0.1秒即出）
     */
    fun parseMultipleOffline(rawText: String, today: LocalDate = LocalDate.now()): List<ReminderItem> {
        val segments = rawText
            .split(Regex("[、，,；;]|同埋|仲有|跟住|另外|順便"))
            .map { it.trim() }
            .filter { it.length >= 2 }

        if (segments.isEmpty()) return listOf(parseSingleOffline(rawText, today))
        return segments.map { parseSingleOffline(it, today) }
    }

    private fun chineseNumToInt(str: String): Int? {
        str.toIntOrNull()?.let { return it }
        val digits = mapOf('零' to 0, '一' to 1, '二' to 2, '兩' to 2, '两' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
        if (str == "十") return 10
        if (str.contains('十')) {
            val parts = str.split('十')
            val tens = if (parts[0].isEmpty()) 1 else (digits[parts[0][0]] ?: return null)
            val ones = if (parts.size > 1 && parts[1].isNotEmpty()) (digits[parts[1][0]] ?: 0) else 0
            return tens * 10 + ones
        }
        return if (str.length == 1) digits[str[0]] else null
    }

    private fun normalizeChineseDates(input: String): String {
        var s = input
        // 轉中文月份與日期（例：十二月五號 -> 12月5號）
        val cnNum = "[一二兩两三四五六七八九十]{1,3}"
        s = Regex("($cnNum)\s*月\s*($cnNum)\s*([號日号]?)").replace(s) { m ->
            val mo = chineseNumToInt(m.groupValues[1]) ?: return@replace m.value
            val da = chineseNumToInt(m.groupValues[2]) ?: return@replace m.value
            "${mo}月${da}${m.groupValues[3]}"
        }
        s = Regex("($cnNum)\s*([日天])\s*後").replace(s) { m ->
            val n = chineseNumToInt(m.groupValues[1]) ?: return@replace m.value
            "${n}日後"
        }
        s = Regex("($cnNum)\s*(?:個?禮拜|個?星期|週|周)\s*後").replace(s) { m ->
            val n = chineseNumToInt(m.groupValues[1]) ?: return@replace m.value
            "${n}星期後"
        }
        s = Regex("($cnNum)\s*點").replace(s) { m ->
            val h = chineseNumToInt(m.groupValues[1]) ?: return@replace m.value
            "${h}點"
        }
        return s
    }

    fun parseSingleOffline(rawText: String, today: LocalDate = LocalDate.now()): ReminderItem {
        var text = normalizeChineseDates(rawText.trim())

        // 1. 類別判斷（支援開頭明確指定「買」或「做」）
        val category = when {
            Regex("^(?:要?做|待辦)[:：\s]?").containsMatchIn(text) -> ReminderCategory.DO
            buyKeywords.any { text.contains(it) } -> ReminderCategory.BUY
            else -> ReminderCategory.DO
        }

        // 2. 週期性重複判斷
        var repeatRule = RepeatRule.NONE
        when {
            Regex("每日|每天").containsMatchIn(text) -> { repeatRule = RepeatRule.DAILY; text = text.replace(Regex("每日|每天"), " ") }
            Regex("每星期|每禮拜|每週|每周").containsMatchIn(text) -> { repeatRule = RepeatRule.WEEKLY; text = text.replace(Regex("每星期|每禮拜|每週|每周"), " ") }
            Regex("每月|每個月").containsMatchIn(text) -> { repeatRule = RepeatRule.MONTHLY; text = text.replace(Regex("每月|每個月"), " ") }
        }

        // 3. 提前預警判斷
        var advanceDays = 0
        val advMatch = Regex("提前\s*([13一三])\s*[日天]").find(text)
        if (advMatch != null) {
            advanceDays = chineseNumToInt(advMatch.groupValues[1]) ?: 0
            text = text.replace(advMatch.value, " ")
        }

        // 4. 強化廣東話日期解析
        var parsedDate: LocalDate? = null
        var defaultTimeHint: String? = null

        val monthDayRegex = Regex("""(\d{1,2})\s*月\s*(\d{1,2})\s*[號日号]?(?:之前|前|當日)?""")
        val nextMonthDayRegex = Regex("""下個?月\s*(\d{1,2})\s*[號日号]?(?:之前|前)?""")
        val afterDaysRegex = Regex("""(\d{1,2})\s*[日天]後""")
        val afterWeeksRegex = Regex("""(\d{1,2})\s*(?:個?禮拜|個?星期|週|周)後""")

        when {
            monthDayRegex.containsMatchIn(text) -> {
                val m = monthDayRegex.find(text)!!
                val mo = m.groupValues[1].toInt().coerceIn(1, 12)
                val da = m.groupValues[2].toInt().coerceIn(1, 31)
                var candidate = runCatching { LocalDate.of(today.year, mo, da) }.getOrNull()
                if (candidate != null && candidate.isBefore(today)) candidate = candidate.plusYears(1)
                parsedDate = candidate
                text = text.replace(m.value, " ")
            }
            nextMonthDayRegex.containsMatchIn(text) -> {
                val m = nextMonthDayRegex.find(text)!!
                val nextMo = today.plusMonths(1)
                val da = m.groupValues[1].toInt().coerceIn(1, nextMo.lengthOfMonth())
                parsedDate = nextMo.withDayOfMonth(da)
                text = text.replace(m.value, " ")
            }
            Regex("下個?月頭|下月初").containsMatchIn(text) -> {
                parsedDate = today.plusMonths(1).withDayOfMonth(1)
                text = text.replace(Regex("下個?月頭|下月初"), " ")
            }
            Regex("月尾|月底").containsMatchIn(text) -> {
                parsedDate = today.withDayOfMonth(today.lengthOfMonth())
                text = text.replace(Regex("月尾|月底"), " ")
            }
            afterDaysRegex.containsMatchIn(text) -> {
                val m = afterDaysRegex.find(text)!!
                parsedDate = today.plusDays(m.groupValues[1].toLong())
                text = text.replace(m.value, " ")
            }
            afterWeeksRegex.containsMatchIn(text) -> {
                val m = afterWeeksRegex.find(text)!!
                parsedDate = today.plusWeeks(m.groupValues[1].toLong())
                text = text.replace(m.value, " ")
            }
            Regex("大後日|大後天").containsMatchIn(text) -> {
                parsedDate = today.plusDays(3)
                text = text.replace(Regex("大後日|大後天"), " ")
            }
            Regex("後日|後天").containsMatchIn(text) -> {
                parsedDate = today.plusDays(2)
                text = text.replace(Regex("後日|後天"), " ")
            }
            Regex("聽朝|明早").containsMatchIn(text) -> {
                parsedDate = today.plusDays(1)
                defaultTimeHint = "09:00"
                text = text.replace(Regex("聽朝|明早"), " ")
            }
            Regex("聽晚|明晚").containsMatchIn(text) -> {
                parsedDate = today.plusDays(1)
                defaultTimeHint = "20:00"
                text = text.replace(Regex("聽晚|明晚"), " ")
            }
            Regex("聽日|明日|明天").containsMatchIn(text) -> {
                parsedDate = today.plusDays(1)
                text = text.replace(Regex("聽日|明日|明天"), " ")
            }
            Regex("今晚").containsMatchIn(text) -> {
                parsedDate = today
                defaultTimeHint = "20:00"
                text = text.replace(Regex("今晚"), " ")
            }
            Regex("今朝|今日|今天").containsMatchIn(text) -> {
                parsedDate = today
                text = text.replace(Regex("今朝|今日|今天"), " ")
            }
            else -> {
                val weekRegex = Regex("(下下?|今個?)?(?:星期|禮拜|周)([一二三四五六日天])(?:之前|前)?")
                val wMatch = weekRegex.find(text)
                if (wMatch != null) {
                    val prefix = wMatch.groupValues[1]
                    val dow = when (wMatch.groupValues[2]) {
                        "一" -> DayOfWeek.MONDAY
                        "二" -> DayOfWeek.TUESDAY
                        "三" -> DayOfWeek.WEDNESDAY
                        "四" -> DayOfWeek.THURSDAY
                        "五" -> DayOfWeek.FRIDAY
                        "六" -> DayOfWeek.SATURDAY
                        else -> DayOfWeek.SUNDAY
                    }
                    var target = today.with(TemporalAdjusters.nextOrSame(dow))
                    if (prefix == "下" && !target.isAfter(today.plusDays(6))) target = target.plusWeeks(1)
                    if (prefix == "下下") target = target.plusWeeks(2)
                    parsedDate = target
                    text = text.replace(wMatch.value, " ")
                }
            }
        }

        if (repeatRule != RepeatRule.NONE && parsedDate == null) parsedDate = today

        // 5. 時間解析（預設 null，有講先入）
        var parsedTime: String? = defaultTimeHint
        val timeRegex = Regex("""(朝早|早上|上午|晏晝|下午|夜晚|晚上)?\s*(\d{1,2})\s*(?:點|:|時)\s*(半|\d{1,2})?\s*分?""")
        val tMatch = timeRegex.find(text)
        if (tMatch != null) {
            val period = tMatch.groupValues[1]
            var hour = tMatch.groupValues[2].toInt().coerceIn(0, 23)
            val minRaw = tMatch.groupValues[3]
            val minute = when {
                minRaw == "半" -> 30
                minRaw.isNotEmpty() -> minRaw.toInt().coerceIn(0, 59)
                else -> 0
            }
            if (period in listOf("晏晝", "下午", "夜晚", "晚上") && hour in 1..11) hour += 12
            parsedTime = "%02d:%02d".format(hour, minute)
            text = text.replace(tMatch.value, " ")
        }

        val cleanedTitle = text
            .replace(Regex("^(?:我要|我想|記得|幫我記低|記低|提醒我|要在|要喺|要|去買|要買|買|要做|做|待辦)[:：\s]*"), "")
            .replace(Regex("^(?:之前|前)?要"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { rawText.trim() }

        val nowMs = System.currentTimeMillis()
        return ReminderItem(
            title = cleanedTitle,
            icon = IconMapper.infer(cleanedTitle, category),
            category = category,
            dueDate = parsedDate?.format(DateTimeFormatter.ISO_LOCAL_DATE),
            dueTime = parsedTime,
            repeatRule = repeatRule,
            advanceNotifyDays = advanceDays,
            createdAt = nowMs,
            updatedAt = nowMs
        )
    }
}
