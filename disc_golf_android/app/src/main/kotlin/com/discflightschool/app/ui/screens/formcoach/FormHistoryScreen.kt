package com.discflightschool.app.ui.screens.formcoach

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.discflightschool.app.LocalAppContainer
import com.discflightschool.app.ui.Formatting
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.EmptyState
import com.discflightschool.app.ui.components.readableWidth
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.core.data.ThrowSessionRepository
import com.discflightschool.core.model.ThrowSessionSummary
import com.discflightschool.core.model.ThrowTypes

/** Every saved throw session, with a score trend per throw type and optional disc filtering. */
@Composable
fun FormHistoryScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val repository = container.throwSessionRepository
    val sessions by repository.sessions.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }
    var sessionToDelete by remember { mutableStateOf<ThrowSessionSummary?>(null) }
    var selectedDiscKey by remember { mutableStateOf<String?>(null) }

    val discFilters = remember(sessions) {
        val seen = LinkedHashMap<String, String>()
        sessions.forEach { session ->
            val disc = session.disc ?: return@forEach
            val key = disc.bagDiscId ?: "name:${disc.labelWithPlastic}"
            seen.putIfAbsent(key, disc.labelWithPlastic)
        }
        seen.entries.map { it.key to it.value }
    }
    val activeDiscKey = selectedDiscKey?.takeIf { key -> discFilters.any { it.first == key } }
    val visibleSessions = remember(sessions, activeDiscKey) {
        if (activeDiscKey == null) {
            sessions
        } else {
            sessions.filter { session ->
                val disc = session.disc ?: return@filter false
                (disc.bagDiscId ?: "name:${disc.labelWithPlastic}") == activeDiscKey
            }
        }
    }

    val backhandScores = remember(visibleSessions) {
        ThrowSessionRepository.trendOf(visibleSessions, ThrowTypes.BACKHAND, n = 10)
            .mapNotNull { it.formScore }
    }
    val forehandScores = remember(visibleSessions) {
        ThrowSessionRepository.trendOf(visibleSessions, ThrowTypes.FOREHAND, n = 10)
            .mapNotNull { it.formScore }
    }

    Scaffold(
        topBar = {
            AppTopBar(title = "Form history", onBack = onBack) {
                if (sessions.isNotEmpty()) {
                    IconButton(onClick = { confirmClear = true }) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "Clear history")
                    }
                }
            }
        },
    ) { padding ->
        if (sessions.isEmpty()) {
            EmptyState(
                icon = Icons.Default.History,
                title = "No sessions recorded yet",
                message = "Analyze a form video to start tracking progress.",
                modifier = Modifier.padding(padding),
            )
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (discFilters.isNotEmpty()) {
                item(key = "disc_filters") {
                    LazyRow(
                        modifier = Modifier.readableWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "all_discs") {
                            FilterChip(
                                selected = activeDiscKey == null,
                                onClick = { selectedDiscKey = null },
                                label = { Text("All discs") },
                            )
                        }
                        items(discFilters, key = { it.first }) { (key, label) ->
                            FilterChip(
                                selected = activeDiscKey == key,
                                onClick = {
                                    selectedDiscKey = if (activeDiscKey == key) null else key
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }

            if (backhandScores.isNotEmpty()) {
                item(key = "trend_backhand") {
                    TrendSection(
                        scores = backhandScores,
                        label = "Backhand",
                        modifier = Modifier.readableWidth(),
                    )
                }
            }
            if (forehandScores.isNotEmpty()) {
                item(key = "trend_forehand") {
                    TrendSection(
                        scores = forehandScores,
                        label = "Forehand",
                        modifier = Modifier.readableWidth(),
                    )
                }
            }
            if (backhandScores.isNotEmpty() || forehandScores.isNotEmpty()) {
                item(key = "trend_divider") {
                    HorizontalDivider(Modifier.readableWidth())
                }
            }

            items(visibleSessions, key = { it.id }) { session ->
                SessionCard(
                    session = session,
                    onDelete = { sessionToDelete = session },
                    modifier = Modifier.readableWidth(),
                )
            }
        }
    }

    sessionToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { sessionToDelete = null },
            title = { Text("Delete session?") },
            text = {
                Text(
                    "Remove the saved session from ${Formatting.dateTime(target.date)}? " +
                        "This cannot be undone.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        repository.deleteSession(target.id)
                        sessionToDelete = null
                    },
                ) {
                    Text("Delete", color = AppColors.Bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { sessionToDelete = null }) { Text("Cancel") }
            },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear history") },
            text = { Text("Delete all saved form sessions? This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        repository.clearAll()
                        container.formHistoryRepository.clearHistory()
                        confirmClear = false
                    },
                ) {
                    Text("Clear", color = AppColors.Bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun TrendSection(
    scores: List<Double>,
    label: String,
    modifier: Modifier = Modifier,
) {
    if (scores.isEmpty()) return

    Column(modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
        Text(
            "$label trend",
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
        )
        Spacer(Modifier.height(6.dp))
        TrendChart(
            scores = scores,
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                if (scores.size == 1) "1 session" else "${scores.size} sessions",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Latest: ${Formatting.decimal(scores.last())}",
                style = MaterialTheme.typography.labelSmall,
                color = Formatting.scoreColor(scores.last()),
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

/**
 * A square of at least [min] that grows to fit its content, so the score ring
 * stays round when large font sizes make the number and caption taller.
 */
private fun Modifier.squareAtLeast(min: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    val side = maxOf(min.roundToPx(), placeable.width, placeable.height)
    layout(side, side) {
        placeable.place((side - placeable.width) / 2, (side - placeable.height) / 2)
    }
}

/** Scores over time, plotted against the full 0-100 range. */
@Composable
private fun TrendChart(scores: List<Double>, modifier: Modifier = Modifier) {
    val description = when (scores.size) {
        0 -> "No scores yet"
        1 -> "1 scored session: ${Formatting.decimal(scores.first())}"
        else -> "Score trend over ${scores.size} sessions, from ${Formatting.decimal(scores.first())} " +
            "to ${Formatting.decimal(scores.last())}"
    }
    val line = remember { Path() }
    val fill = remember { Path() }

    Canvas(modifier.semantics { contentDescription = description }) {
        if (scores.isEmpty() || size.width <= 0f || size.height <= 0f) return@Canvas

        fun yFor(score: Double): Float {
            val clamped = score.coerceIn(0.0, 100.0)
            return size.height - (clamped / 100.0).toFloat() * size.height
        }

        if (scores.size == 1) {
            val center = Offset(size.width / 2f, yFor(scores.first()))
            drawCircle(
                color = AppColors.Info.copy(alpha = 0.2f),
                radius = 8.dp.toPx(),
                center = center,
            )
            drawCircle(
                color = AppColors.Info,
                radius = 4.dp.toPx(),
                center = center,
            )
            return@Canvas
        }

        val stepX = size.width / (scores.size - 1)
        line.reset()
        fill.reset()
        scores.forEachIndexed { index, score ->
            val x = index * stepX
            val y = yFor(score)
            if (index == 0) {
                line.moveTo(x, y)
                fill.moveTo(x, size.height)
                fill.lineTo(x, y)
            } else {
                line.lineTo(x, y)
                fill.lineTo(x, y)
            }
        }
        fill.lineTo((scores.size - 1) * stepX, size.height)
        fill.close()

        drawPath(fill, AppColors.Info.copy(alpha = 0.16f))
        drawPath(line, AppColors.Info, style = Stroke(width = 2.dp.toPx()))

        scores.forEachIndexed { index, score ->
            drawCircle(
                AppColors.Info,
                radius = 3.dp.toPx(),
                center = Offset(index * stepX, yFor(score)),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionCard(
    session: ThrowSessionSummary,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val score = session.formScore
    val color = score?.let(Formatting::scoreColor)
        ?: MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .squareAtLeast(56.dp)
                    .border(2.5.dp, color, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        score?.toInt()?.toString() ?: "—",
                        fontWeight = FontWeight.Bold,
                        color = color,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        score?.let(::scoreLabelShort) ?: "Unscored",
                        style = MaterialTheme.typography.labelSmall,
                        color = color,
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    Formatting.dateTime(session.date),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Chip(
                        if (session.throwType == ThrowTypes.BACKHAND) "Backhand" else "Forehand",
                        AppColors.FormCoach,
                    )
                    session.disc?.let { disc ->
                        Chip(
                            "${disc.labelWithPlastic} · ${disc.flightNumbersLabel}",
                            AppColors.Good,
                        )
                    }
                    session.proPlayer?.let {
                        Chip("vs $it", AppColors.Accent)
                    }
                    session.distanceFeet?.takeIf { it.isFinite() && it > 0.0 }?.let { feet ->
                        Chip(
                            "${PostureAnalysisController.formatDistanceInput(feet)} ft",
                            AppColors.Info,
                        )
                    }
                    session.flightSummary?.flightCurve?.let { curve ->
                        Chip(curve, AppColors.Accent)
                    }
                    session.flightSummary?.hangTimeSeconds?.let { hangSec ->
                        val prefix = if (session.flightSummary?.hangTimeTruncated == true) "≥" else ""
                        Chip(
                            "$prefix${Formatting.decimal(hangSec)}s hang",
                            AppColors.Good,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "${session.frameCount} frames analyzed",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.DeleteOutline,
                    contentDescription = "Delete session",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Chip(label: String, color: Color) {
    Box(
        modifier = Modifier
            .background(color.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
            .border(1.dp, color.copy(alpha = 0.48f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

private fun scoreLabelShort(score: Double): String = when {
    score >= 90 -> "Excellent"
    score >= 80 -> "Good"
    score >= 70 -> "Fair"
    score >= 60 -> "Work"
    else -> "Poor"
}
