package app.gamevault.ui.stats

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.gamevault.R
import app.gamevault.core.StatEntry

/**
 * Structured stat lines for stats buckets (bucket names come from the core:
 * `ai:easy|medium|hard` and `local`). The pure builders return counts/labels
 * only; English wording lives in string resources and is resolved at
 * composition ([statTitleText], [statSummaryText], [statDetailText]) so
 * translators can reorder a line. [LineData.resolved] packages the combined
 * "Title: summary" line as a string-resource id + format args for
 * `ResultLine.Record` callers, which build their lines outside composition.
 *
 * Rendered English is unchanged, e.g.:
 * - "Vs AI · Hard: 3 won, 1 lost, 2 drawn"
 * - "Two players: X won 4, O won 2, 1 draw"
 */
object StatLabels {
    /** Bucket title, structured. [VsAi.difficulty] is the capitalised bucket suffix. */
    sealed interface Title {
        data class VsAi(val difficulty: String) : Title
        data object TwoPlayers : Title
        data class Other(val name: String) : Title
    }

    /** Bucket summary counts (plus seat labels for local play), structured. */
    sealed interface Summary {
        data class VsAi(val won: Int, val lost: Int, val drawn: Int) : Summary
        data class Local(
            val firstSeat: String,
            val firstWon: Int,
            val secondSeat: String,
            val secondWon: Int,
            val drawn: Int,
        ) : Summary
        data class Played(val played: Int) : Summary
    }

    /** Streak detail for an AI bucket; [currentStreak] is null when no streak is running. */
    data class Detail(val currentStreak: Int?, val bestStreak: Int)

    /** The combined "Title: summary" line, structured. */
    data class LineData(val title: Title, val summary: Summary)

    /**
     * [LineData] as a string-resource id + format args for the combined line.
     * Invariant: [title] and [summary] come from the same bucket (see [line]),
     * so the VsAi/TwoPlayers/Other title always pairs with its summary kind.
     */
    data class ResolvedLine(@StringRes val resId: Int, val args: List<Any>)

    /** Order on screen: AI easiest first, then two-player, then anything else. */
    fun sortKey(bucket: String): Int = when (bucket) {
        "ai:easy" -> 0
        "ai:medium" -> 1
        "ai:hard" -> 2
        "local" -> 3
        else -> 10
    }

    fun title(bucket: String): Title = when {
        bucket.startsWith("ai:") -> Title.VsAi(bucket.removePrefix("ai:").replaceFirstChar { it.uppercase() })
        bucket == "local" -> Title.TwoPlayers
        else -> Title.Other(bucket.replaceFirstChar { it.uppercase() })
    }

    fun summary(
        entry: StatEntry,
        seatLabels: List<String>,
    ): Summary = when {
        entry.bucket.startsWith("ai:") -> Summary.VsAi(entry.won.toInt(), entry.lost.toInt(), entry.drawn.toInt())

        // "local" is also where 1-seat solo games record (e.g. EmojiGuess);
        // they have no second seat (catalog seatLabels is empty/short for
        // solo-only games), so they get a played count below instead of
        // fabricated "Player 1 won …, Player 2 won …" seats.
        entry.bucket == "local" && seatLabels.size >= 2 -> Summary.Local(
            firstSeat = seatLabels.getOrElse(0) { "Player 1" },
            firstWon = entry.won.toInt(),
            secondSeat = seatLabels.getOrElse(1) { "Player 2" },
            secondWon = entry.lost.toInt(),
            drawn = entry.drawn.toInt(),
        )

        else -> Summary.Played(entry.played.toInt())
    }

    fun line(
        entry: StatEntry,
        seatLabels: List<String>,
    ): LineData {
        // Keep the title paired with the summary kind (see ResolvedLine):
        // a solo game in the "local" bucket pairs its Played summary with
        // an Other title named for the bucket, not TwoPlayers.
        val lineTitle =
            if (entry.bucket == "local" && seatLabels.size < 2) {
                Title.Other(entry.bucket.replaceFirstChar { it.uppercase() })
            } else {
                title(entry.bucket)
            }
        return LineData(lineTitle, summary(entry, seatLabels))
    }

    /** Extra detail worth showing, such as streaks; null when there is nothing to add. */
    fun detail(entry: StatEntry): Detail? {
        if (!entry.bucket.startsWith("ai:") || entry.bestStreak == 0u) return null
        val current = entry.currentStreak.toInt().takeIf { it > 0 }
        return Detail(currentStreak = current, bestStreak = entry.bestStreak.toInt())
    }

    /** Totals across buckets: (won, drawn, lost). For local play, won means seat 1 won. */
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
    fun visible(entries: List<StatEntry>): List<StatEntry> = entries.filter { it.played > 0u }.sortedBy { sortKey(it.bucket) }
}

fun StatLabels.LineData.resolved(): StatLabels.ResolvedLine = when (val s = summary) {
    is StatLabels.Summary.VsAi -> StatLabels.ResolvedLine(
        R.string.stats_line_vs_ai,
        listOf((title as StatLabels.Title.VsAi).difficulty, s.won, s.lost, s.drawn),
    )

    is StatLabels.Summary.Local -> StatLabels.ResolvedLine(
        if (s.drawn == 1) R.string.stats_line_local_one else R.string.stats_line_local_other,
        listOf(s.firstSeat, s.firstWon, s.secondSeat, s.secondWon, s.drawn),
    )

    is StatLabels.Summary.Played -> StatLabels.ResolvedLine(
        R.string.stats_line_other,
        listOf((title as StatLabels.Title.Other).name, s.played),
    )
}

@Composable
fun statTitleText(title: StatLabels.Title): String = when (title) {
    is StatLabels.Title.VsAi -> stringResource(
        R.string.stats_title_vs_ai,
        when (title.difficulty.lowercase()) {
            "easy" -> stringResource(R.string.difficulty_easy)
            "medium" -> stringResource(R.string.difficulty_medium)
            "hard" -> stringResource(R.string.difficulty_hard)
            "expert" -> stringResource(R.string.common_difficulty_expert)
            else -> title.difficulty
        },
    )

    StatLabels.Title.TwoPlayers -> stringResource(R.string.stats_title_two_players)

    is StatLabels.Title.Other -> title.name
}

@Composable
fun statSummaryText(summary: StatLabels.Summary): String = when (summary) {
    is StatLabels.Summary.VsAi -> stringResource(R.string.stats_ai_summary, summary.won, summary.lost, summary.drawn)

    is StatLabels.Summary.Local -> pluralStringResource(
        R.plurals.stats_local_summary,
        summary.drawn,
        summary.firstSeat,
        summary.firstWon,
        summary.secondSeat,
        summary.secondWon,
        summary.drawn,
    )

    is StatLabels.Summary.Played -> stringResource(R.string.stats_played_count, summary.played)
}

@Composable
fun statDetailText(detail: StatLabels.Detail): String = if (detail.currentStreak != null) {
    stringResource(R.string.stats_detail_current_best, detail.currentStreak, detail.bestStreak)
} else {
    stringResource(R.string.stats_detail_best, detail.bestStreak)
}
