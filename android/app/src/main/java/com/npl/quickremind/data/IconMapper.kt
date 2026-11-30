package com.npl.quickremind.data

object IconMapper {
    val palette: List<String> = listOf(
        "📌", "🛒", "🐶", "🦴", "🧪", "📝",
        "📚", "🏫", "🚗", "⛽", "💊", "🧻",
        "🥛", "🍎", "🧴", "🏠", "💰", "📅",
        "📞", "💻", "✈️", "🎁", "🎂", "⚡"
    )

    fun infer(title: String, category: ReminderCategory): String {
        val t = title.lowercase()
        return when {
            listOf("狗", "柴犬", "尿板", "寵物", "獸醫").any { t.contains(it) } -> "🐶"
            listOf("狗糧", "零食", "罐頭").any { t.contains(it) } -> "🦴"
            listOf("化學", "實驗", "試劑", "chem").any { t.contains(it) } -> "🧪"
            listOf("卷", "試卷", "測驗", "功課", "評分", "改簿").any { t.contains(it) } -> "📝"
            listOf("書", "筆記", "教材", "溫習").any { t.contains(it) } -> "📚"
            listOf("學校", "會議", "家長日", "外評", "資訊日").any { t.contains(it) } -> "🏫"
            listOf("入油", "油站").any { t.contains(it) } -> "⛽"
            listOf("車", "泊車", "洗車", "保養", "stepwgn").any { t.contains(it) } -> "🚗"
            listOf("藥", "杜蟲", "心絲蟲", "醫生", "診所").any { t.contains(it) } -> "💊"
            listOf("紙巾", "廁紙", "濕紙巾").any { t.contains(it) } -> "🧻"
            listOf("奶", "咖啡", "茶", "水", "飲品").any { t.contains(it) } -> "🥛"
            listOf("生果", "菜", "肉", "蛋", "米", "麵包", "超市").any { t.contains(it) } -> "🍎"
            listOf("洗衣", "清潔", "洗潔精", "沐浴", "洗頭").any { t.contains(it) } -> "🧴"
            listOf("交費", "電費", "水費", "銀行", "轉帳", "按揭").any { t.contains(it) } -> "💰"
            listOf("電話", "聯絡", "覆機", "whatsapp").any { t.contains(it) } -> "📞"
            listOf("電腦", "app", "程式", "github", "nas", "備份").any { t.contains(it) } -> "💻"
            listOf("旅行", "機票", "酒店", "珠海", "日本").any { t.contains(it) } -> "✈️"
            listOf("禮物", "生日", "蛋糕").any { t.contains(it) } -> "🎁"
            category == ReminderCategory.BUY -> "🛒"
            else -> "📌"
        }
    }
}
