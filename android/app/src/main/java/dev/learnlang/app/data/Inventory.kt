package dev.learnlang.app.data

data class Shelf(val part: Int, val title: String, val ids: List<Int>, val remaining: Int) {
    val total get() = ids.size
}

fun AppState.inventory(bundled: List<PracticeSet>, audioSize: Int): List<Shelf> {
    val log = coach.activeLog().map { it.id }.toSet()
    val library = bundled + coach.exercises
    val names = listOf("應答問題","簡短對話","簡短獨白","單句填空","段落填空","閱讀理解","綜合短文")
    return names.mapIndexed { index, title ->
        val part = index+2
        val ids = when(part) {
            2 -> (0 until audioSize).map(::audioLogId) + library.filter { it.part == 2 }.map { audioLogId(it.id) }
            5 -> available5().flatMap { it.questions }.map { it.id }
            8 -> packs.flatMap { it.questions }.map { it.id }
            else -> library.filter { it.part == part }.flatMap { item ->
                item.questions.indices.map { -1000 - item.id*10 - it }
            }
        }
        Shelf(part,title,ids,ids.count { it !in log && it !in answers })
    }
}
