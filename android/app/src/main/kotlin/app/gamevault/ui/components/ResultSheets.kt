package app.gamevault.ui.components
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.gamevault.R
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultTextButton
import app.gamevault.ui.components.VaultTonalButton

/** Finished-game outcome for the shared result sheet. */
enum class ResultStatus { WON, LOST, DRAW, GAME_OVER }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultSheet(
    gameId: String,
    status: ResultStatus,
    titleOverride: String? = null,
    line: app.gamevault.ui.components.ResultLine?,
    onDismiss: () -> Unit,
    onPlayAgain: () -> Unit,
    onChangeSetup: () -> Unit,
    onExit: () -> Unit,
) {
    val title = titleOverride ?: stringResource(
        when (status) {
            ResultStatus.WON -> R.string.result_you_won
            ResultStatus.LOST -> R.string.result_defeat
            ResultStatus.DRAW -> R.string.result_draw_title
            ResultStatus.GAME_OVER -> R.string.result_game_complete
        },
    )
    val summary = resultLineText(line).ifBlank {
        stringResource(
            when (status) {
                ResultStatus.WON -> R.string.result_summary_won
                ResultStatus.LOST -> R.string.result_summary_lost
                ResultStatus.DRAW -> R.string.result_summary_draw
                ResultStatus.GAME_OVER -> R.string.result_summary_game_over
            },
        )
    }
    val stackButtons = LocalDensity.current.fontScale > 1.3f
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(24.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
            ) {
                GameCover(gameId, Modifier.size(72.dp), cornerRadius = 18.dp)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stacked = stackButtons || maxWidth < 400.dp
                val primary: @Composable (Modifier) -> Unit = { buttonModifier ->
                    VaultButton(
                        onClick = onPlayAgain,
                        modifier = buttonModifier.heightIn(min = 56.dp),
                    ) {
                        Text(stringResource(R.string.play_again), maxLines = 1)
                    }
                }
                val secondary: @Composable (Modifier) -> Unit = { buttonModifier ->
                    VaultTonalButton(
                        onClick = onChangeSetup,
                        modifier = buttonModifier.heightIn(min = 56.dp),
                    ) {
                        Text(stringResource(R.string.menu_new_setup), maxLines = 1)
                    }
                }
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                ) {
                    if (stacked) {
                        primary(Modifier.fillMaxWidth())
                        secondary(Modifier.fillMaxWidth())
                    } else {
                        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                            primary(Modifier.weight(1f))
                            secondary(Modifier.weight(1f))
                        }
                    }
                    VaultTextButton(onClick = onExit, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.result_back_to_games))
                    }
                }
            }
        }
    }
}

sealed class ResultLine {
    data class Streak(val before: Int, val after: Int, val newBest: Boolean = false) : ResultLine()
    data class StreakEnded(val before: Int) : ResultLine()

    /** A format string resource plus its arguments, resolved at composition (see [resultLineText]). */
    class Record(@StringRes val resId: Int, vararg val args: Any) : ResultLine() {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Record) return false
            return resId == other.resId && args.contentEquals(other.args)
        }

        override fun hashCode(): Int = 31 * resId + args.contentHashCode()
    }
}

@Composable
internal fun resultLineText(line: ResultLine?): String = when (line) {
    is ResultLine.Streak -> stringResource(
        if (line.newBest) R.string.result_new_best_streak else R.string.result_win_streak,
        line.after,
    )

    is ResultLine.StreakEnded -> stringResource(R.string.result_streak_ended_count, line.before)

    is ResultLine.Record -> stringResource(line.resId, *line.args)

    null -> ""
}
