package dev.learnlang.app.data

/** CEFR levels; scoring mirrors server/src/learnlang/placement.py. */
object Levels {
    val all = listOf("A1", "A2", "B1", "B2", "C1", "C2")
    val tested = listOf("A1", "A2", "B1", "B2", "C1")

    val descriptions = mapOf(
        "A1" to "入門：認得最基本的單字和簡單句子",
        "A2" to "基礎：看得懂簡短的日常訊息",
        "B1" to "中級：看得懂一般工作郵件和通知（TOEIC 約 550 分以上）",
        "B2" to "中高級：能讀較長的商業文章（TOEIC 約 785 分以上）",
        "C1" to "高級：幾乎所有商業文件都沒問題（TOEIC 約 945 分以上）",
        "C2" to "精通：接近母語人士",
    )

    /** results: (level, correct) per item → placed level. Two failed levels in a row stop the climb. */
    fun score(results: List<Pair<String, Boolean>>, passMin: Int): String {
        val correct = tested.associateWith { lv -> results.count { it.first == lv && it.second } }
        var placed = "A1"
        var misses = 0
        for (lv in tested) {
            if ((correct[lv] ?: 0) >= passMin) { placed = lv; misses = 0 }
            else if (++misses == 2) break
        }
        return placed
    }
}
