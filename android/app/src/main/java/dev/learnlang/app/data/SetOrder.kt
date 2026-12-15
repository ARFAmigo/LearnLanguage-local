package dev.learnlang.app.data

/** How often a set was finished: one log line per finished set, under its own id. */
fun PracticeSet.timesDone(log: List<ResultLog>): Int = log.count { it.id == -1000 - id * 10 }

/** The set list on the phone (#27): sets begun but not handed in first, then sets never done,
 *  then the ones done fewest times. Within each group the order stays as it was. */
fun List<PracticeSet>.unfinishedFirst(log: List<ResultLog>, drafts: Map<Int, String>): List<PracticeSet> =
    withIndex().sortedWith(compareBy(
        { if (drafts[it.value.id] != null) 0 else 1 },
        { it.value.timesDone(log) },
        { it.index },
    )).map { it.value }
