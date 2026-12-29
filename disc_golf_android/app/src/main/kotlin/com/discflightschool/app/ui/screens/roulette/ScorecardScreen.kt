package com.discflightschool.app.ui.screens.roulette

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.discflightschool.app.ui.components.readableWidth
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Button
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.discflightschool.app.LocalAppContainer
import com.discflightschool.app.ui.Formatting
import com.discflightschool.app.ui.components.AppTopBar
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.filled.SportsGolf
import com.discflightschool.app.ui.components.EmptyState
import com.discflightschool.app.ui.components.SectionCard
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.core.model.HoleScore
import com.discflightschool.core.model.ScoredRound

/**
 * The scorecard for the round in progress, or a saved one by id.
 *
 * Each hole tile opens the throws behind it: a 4 taken with three 2.5x
 * challenges is a different hole from a 4 taken flat-footed, and the weighted
 * total only makes sense if you can see which one it was.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScorecardScreen(
    onBack: () -> Unit,
    onFinish: () -> Unit,
    savedRoundId: String? = null,
) {
    val container = LocalAppContainer.current
    val scoring = container.scoringRepository
    val currentRound by scoring.currentRound.collectAsStateWithLifecycle()
    val savedRounds by scoring.savedRounds.collectAsStateWithLifecycle()

    val round = if (savedRoundId != null) {
        savedRounds.firstOrNull { it.id == savedRoundId }
    } else {
        currentRound
    }

    var detailScore by remember { mutableStateOf<HoleScore?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    if (round == null) {
        Scaffold(topBar = { AppTopBar(title = "Scorecard", onBack = onBack) }) { padding ->
            EmptyState(
                icon = Icons.Default.SportsGolf,
                title = "No round to show",
                message = "Finish or start a scored round to view its scorecard.",
                modifier = Modifier.padding(padding),
                action = { Button(onClick = onBack) { Text("Back") } },
            )
        }
        return
    }

    fun finish() {
        scoring.clearCurrentRound()
        container.roundPlayState.clear()
        onFinish()
    }

    val isCompletedLiveRound = round.isComplete && savedRoundId == null
    BackHandler(enabled = isCompletedLiveRound) { finish() }

    Scaffold(
        topBar = {
            AppTopBar(
                title = "Scorecard",
                onBack = if (isCompletedLiveRound) ::finish else onBack,
            ) {
                if (isCompletedLiveRound) {
                    IconButton(onClick = { finish() }) {
                        Icon(Icons.Default.Home, contentDescription = "Finish and go home")
                    }
                } else if (savedRoundId != null) {
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete round")
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .readableWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (round.isComplete) "Final scorecard" else "Current scorecard",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Started: ${Formatting.dateTime(round.startedAt)}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            round.completedAt?.let {
                Text(
                    "Completed: ${Formatting.dateTime(it)}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(Modifier.height(24.dp))

            round.playerNames.forEach { player ->
                PlayerScorecard(
                    round = round,
                    playerName = player,
                    onHoleClick = { detailScore = it },
                )
                Spacer(Modifier.height(16.dp))
            }

            if (round.isComplete) {
                Spacer(Modifier.height(8.dp))
                Leaderboard(round)
                // The end of a round deserves more than an app-bar icon.
                if (savedRoundId == null) {
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Home, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Finish round")
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDelete && savedRoundId != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete round") },
            text = { Text("Permanently delete this saved round and its scorecard?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        scoring.deleteRound(savedRoundId)
                        onBack()
                    },
                ) {
                    Text("Delete", color = AppColors.Bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }

    detailScore?.let { score ->
        ModalBottomSheet(onDismissRequest = { detailScore = null }) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                Text(
                    "Hole ${score.holeNumber} — ${score.strokes} strokes (par ${score.par})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                score.throws.forEach { record ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .background(
                                    if (record.isPutt) {
                                        AppColors.KnowledgeBase.copy(alpha = 0.24f)
                                    } else {
                                        AppColors.Roulette.copy(alpha = 0.24f)
                                    },
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "${record.throwNumber}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = if (record.isPutt) {
                                record.challenge.puttStyleDescription
                            } else {
                                with(record.challenge) {
                                    "${shotTypeDescription.substringBefore(" - ")} · " +
                                        "${discName ?: "Any"} · ${powerModifier.displayName} · " +
                                        hindrance.displayName
                                }
                            },
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "${Formatting.decimal(record.multiplier)}x",
                            fontWeight = FontWeight.Bold,
                            color = Formatting.difficultyColor(record.multiplier),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "Average multiplier: ${Formatting.decimal(score.averageMultiplier, 2)}x",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerScorecard(
    round: ScoredRound,
    playerName: String,
    onHoleClick: (HoleScore) -> Unit,
) {
    val playerScores = round.scores.filter { it.playerName == playerName }
    val scoreToPar = round.rawScoreToPar(playerName)
    val playedPar = if (round.isComplete) round.totalPar else playerScores.sumOf { it.par }

    SectionCard {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    playerName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.Roulette,
                )
                Box(
                    modifier = Modifier
                        .background(scoreColor(scoreToPar), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        Formatting.scoreToPar(scoreToPar),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.background,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            if (playerScores.isNotEmpty()) {
                Text(
                    "Hole by hole",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    playerScores.forEach { score ->
                        HoleTile(score, modifier = Modifier.width(56.dp)) { onHoleClick(score) }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceAround,
            ) {
                StatColumn("Strokes", "${round.totalRawStrokes(playerName)}")
                StatColumn(if (round.isComplete) "Par" else "Thru par", "$playedPar")
                StatColumn("Score", Formatting.scoreToPar(scoreToPar))
                if (round.useWeighting) {
                    StatColumn(
                        "Weighted",
                        Formatting.decimal(round.totalWeightedScore(playerName)),
                    )
                }
            }
        }
    }
}

@Composable
private fun HoleTile(
    score: HoleScore,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val color = scoreColor(score.strokes - score.par)
    // onSurfaceVariant falls to 3.8-4.1:1 on the score tints inside the card;
    // a softened onSurface keeps the labels secondary and above 5:1 on all of them.
    val labelColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.2f))
            .border(1.dp, color, RoundedCornerShape(4.dp))
            .clickable(
                onClickLabel = "Show the throws on hole ${score.holeNumber}",
                onClick = onClick,
            )
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "${score.holeNumber}",
            style = MaterialTheme.typography.labelSmall,
            color = labelColor,
        )
        Text(
            "${score.strokes}",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            // The tile's border and tint carry the score colour; the number
            // itself stays high-contrast on every tint.
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            "${Formatting.decimal(score.averageMultiplier)}x",
            style = MaterialTheme.typography.labelSmall,
            color = labelColor,
        )
    }
}

@Composable
private fun StatColumn(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Leaderboard(round: ScoredRound) {
    val standings = round.playerNames
        .map { player ->
            Triple(
                player,
                round.rawScoreToPar(player),
                round.totalWeightedScore(player),
            )
        }
        .sortedBy { if (round.useWeighting) it.third else it.second.toDouble() }

    SectionCard(accent = AppColors.Warning) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.EmojiEvents,
                    contentDescription = null,
                    tint = AppColors.Warning,
                    modifier = Modifier.size(32.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    "Final standings",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            standings.forEachIndexed { index, (player, raw, weighted) ->
                val isWinner = index == 0
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .background(
                            if (isWinner) {
                                AppColors.Warning.copy(alpha = 0.16f)
                            } else {
                                Color.White.copy(alpha = 0.04f)
                            },
                            RoundedCornerShape(8.dp),
                        )
                        .border(
                            width = if (isWinner) 2.dp else 1.dp,
                            color = if (isWinner) AppColors.Warning else AppColors.Muted,
                            shape = RoundedCornerShape(8.dp),
                        )
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .background(
                                if (isWinner) AppColors.Warning else AppColors.Muted,
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${index + 1}",
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.background,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        player,
                        modifier = Modifier.weight(1f),
                        fontWeight = if (isWinner) FontWeight.Bold else FontWeight.Normal,
                    )
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            Formatting.scoreToPar(raw),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        if (round.useWeighting) {
                            Text(
                                "Weighted: ${Formatting.decimal(weighted)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
