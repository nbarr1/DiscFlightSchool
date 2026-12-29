package com.discflightschool.app.ui.screens.roulette

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.SportsGolf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.discflightschool.app.LocalAppContainer
import com.discflightschool.app.ui.Formatting
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.EmptyState
import com.discflightschool.app.ui.components.readableWidth
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.core.model.RouletteResult
import com.discflightschool.core.model.ScoredRound

/** Every spin and completed scored round recorded on the device, newest first. */
@Composable
fun RouletteHistoryScreen(
    onBack: () -> Unit,
    onOpenRound: (String) -> Unit,
) {
    val container = LocalAppContainer.current
    val history by container.rouletteHistoryRepository.history.collectAsStateWithLifecycle()
    val savedRounds by container.scoringRepository.savedRounds.collectAsStateWithLifecycle()
    val stats = remember(savedRounds) { container.scoringRepository.statistics() }
    var selectedTab by remember { mutableIntStateOf(0) }
    var confirmClearSpins by remember { mutableStateOf(false) }
    var confirmClearRounds by remember { mutableStateOf(false) }
    var roundPendingDelete by remember { mutableStateOf<ScoredRound?>(null) }

    Scaffold(
        topBar = {
            AppTopBar(title = "Roulette history", onBack = onBack) {
                if (selectedTab == 0 && history.isNotEmpty()) {
                    IconButton(onClick = { confirmClearSpins = true }) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "Clear spin history")
                    }
                } else if (selectedTab == 1 && savedRounds.isNotEmpty()) {
                    IconButton(onClick = { confirmClearRounds = true }) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "Clear round history")
                    }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .readableWidth(),
        ) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Spins (${history.size})") },
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Rounds (${savedRounds.size})") },
                )
            }

            if (selectedTab == 0) {
                if (history.isEmpty()) {
                    EmptyState(
                        icon = Icons.Default.Casino,
                        title = "No spins yet",
                        message = "Head to Disc Roulette and spin to start your log.",
                    )
                } else {
                    SummaryBar(
                        total = history.size,
                        averageDifficulty = history.sumOf { it.difficultyMultiplier } / history.size,
                    )
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(history) { result -> SpinCard(result) }
                    }
                }
            } else {
                if (savedRounds.isEmpty()) {
                    EmptyState(
                        icon = Icons.Default.SportsGolf,
                        title = "No completed rounds yet",
                        message = "Finish a scored round to review scorecards and stats here.",
                    )
                } else {
                    RoundsSummaryBar(
                        totalRounds = stats.totalRounds,
                        playerCount = stats.playerRoundsPlayed.size,
                        bestAverage = stats.playerAverages.values.minOrNull(),
                    )
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(savedRounds.reversed(), key = { it.id }) { round ->
                            SavedRoundCard(
                                round = round,
                                onClick = { onOpenRound(round.id) },
                                onDelete = { roundPendingDelete = round },
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmClearSpins) {
        AlertDialog(
            onDismissRequest = { confirmClearSpins = false },
            title = { Text("Clear spin history") },
            text = { Text("This permanently deletes every saved spin.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        container.rouletteHistoryRepository.clearHistory()
                        confirmClearSpins = false
                    },
                ) {
                    Text("Clear", color = AppColors.Bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearSpins = false }) { Text("Cancel") }
            },
        )
    }

    if (confirmClearRounds) {
        AlertDialog(
            onDismissRequest = { confirmClearRounds = false },
            title = { Text("Clear round history") },
            text = { Text("This permanently deletes every completed round and its scorecard.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        container.scoringRepository.clearSavedRounds()
                        confirmClearRounds = false
                    },
                ) {
                    Text("Clear", color = AppColors.Bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearRounds = false }) { Text("Cancel") }
            },
        )
    }

    roundPendingDelete?.let { round ->
        AlertDialog(
            onDismissRequest = { roundPendingDelete = null },
            title = { Text("Delete round") },
            text = {
                Text(
                    "Permanently delete the ${round.coursePars.size}-hole round for " +
                        "${round.playerNames.joinToString(", ")}?",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        container.scoringRepository.deleteRound(round.id)
                        roundPendingDelete = null
                    },
                ) {
                    Text("Delete", color = AppColors.Bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { roundPendingDelete = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SummaryBar(total: Int, averageDifficulty: Double) {
    Surface(
        color = AppColors.Roulette.copy(alpha = 0.12f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            StatChip("$total", "Total spins", Icons.Default.Casino)
            StatChip(Formatting.decimal(averageDifficulty, 2), "Avg difficulty", Icons.Default.BarChart)
        }
    }
}

@Composable
private fun RoundsSummaryBar(totalRounds: Int, playerCount: Int, bestAverage: Double?) {
    Surface(
        color = AppColors.Roulette.copy(alpha = 0.12f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            StatChip("$totalRounds", "Rounds", Icons.Default.SportsGolf)
            StatChip("$playerCount", "Players", Icons.Default.BarChart)
            if (bestAverage != null) {
                StatChip(
                    Formatting.decimal(bestAverage, 1),
                    "Best avg",
                    Icons.Default.BarChart,
                )
            }
        }
    }
}

@Composable
private fun StatChip(
    value: String,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = AppColors.Roulette, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(value, fontWeight = FontWeight.Bold)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SavedRoundCard(
    round: ScoredRound,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, top = 8.dp, end = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    round.playerNames.joinToString(", "),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${round.coursePars.size} holes · Par ${round.totalPar} · " +
                        Formatting.relativeDate(round.completedAt ?: round.startedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = "Delete round for ${round.playerNames.joinToString(", ")}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SpinCard(result: RouletteResult) {
    val difficulty = result.difficultyMultiplier
    val color = Formatting.difficultyColor(difficulty)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .widthIn(min = 44.dp)
                    .heightIn(min = 44.dp)
                    .background(color.copy(alpha = 0.16f), CircleShape)
                    .border(1.5.dp, color, CircleShape)
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    Formatting.decimal(difficulty),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelLarge,
                    color = color,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (result.isPutt) {
                        result.puttStyleDescription
                    } else {
                        "${result.shotTypeDescription} · ${result.discName ?: "Any"}"
                    },
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!result.isPutt) {
                    Text(
                        "${result.powerModifier.displayName} · ${result.hindrance.displayName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                Formatting.relativeDate(result.timestamp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
