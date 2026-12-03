package app.gamevault.ui.stats

import app.gamevault.core.StatEntry

/**
 * Plain-language lines for stats buckets (bucket names come from the core:
 * `ai:easy|medium|hard` and `local`). Pure, so it is unit-tested.
 *
 * - "Vs AI · Hard: 3 won, 1 lost, 2 drawn"
 * - "Two players: X won 4, O won 2, 1 draw"
 */
object StatLabels {
    /** Order on screen: AI easiest first, then two-player, then anything else. */
    fun sortKey(bucket: String): Int = when (bucket) {
        "ai:easy" -> 0
        "ai:medium" -> 1
        "ai:hard" -> 2
        "local" -> 3
        else -> 10
    }

    fun title(bucket: String): String = when {
        bucket.startsWith("ai:") -> "Vs AI · " + bucket.removePrefix("ai:").replaceFirstChar { it.uppercase() }
        bucket == "local" -> "Two players"
        else -> bucket.replaceFirstChar { it.uppercase() }
    }

    fun summary(entry: StatEntry, seatLabels: List<String>): String = when {
        entry.bucket.startsWith("ai:") ->
            "${entry.won} won, ${entry.lost} lost, ${entry.drawn} drawn"
        entry.bucket == "local" -> {
            val a = seatLabels.getOrElse(0) { "Player 1" }
            val b = seatLabels.getOrElse(1) { "Player 2" }
            "$a won ${entry.won}, $b won ${entry.lost}, ${entry.drawn} ${if (entry.drawn == 1u) "draw" else "draws"}"
        }
        else -> "${entry.played} played"
    }

    fun line(entry: StatEntry, seatLabels: List<String>): String =
        "${title(entry.bucket)}: ${summary(entry, seatLabels)}"

    /** Extra detail worth showing, such as streaks; null when there is nothing to add. */
    fun detail(entry: StatEntry): String? {
        if (!entry.bucket.startsWith("ai:") || entry.bestStreak == 0u) return null
        val current = if (entry.currentStreak > 0u) "Current streak ${entry.currentStreak} · " else ""
        return "${current}Best streak ${entry.bestStreak}"
    }

    /** Totals across buckets: (won, drawn, lost). For local play "won" means seat 1 won. */
    fun totals(entries: List<StatEntry>): Triple<Int, Int, Int> = Triple(
        entries.sumOf { it.won.toInt() },
        entries.sumOf { it.drawn.toInt() },
        entries.sumOf { it.lost.toInt() },
    )

    /** Win rate against the AI in whole percent, or null when no AI games were played. */
    fun aiWinRate(entries: List<StatEntry>): Int? {
        val ai = entries.filter { it.bucket.startsWith("ai:") }
        val played = ai.sumOf { it.played.toInt() }
        if (played == 0) return null
        return (ai.sumOf { it.won.toInt() } * 100 + played / 2) / played
    }

    /** Buckets with at least one finished game, in display order. */
    fun visible(entries: List<StatEntry>): List<StatEntry> =
        entries.filter { it.played > 0u }.sortedBy { sortKey(it.bucket) }
}
