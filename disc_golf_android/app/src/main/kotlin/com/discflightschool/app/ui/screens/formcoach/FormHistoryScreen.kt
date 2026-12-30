package com.discflightschool.app.ui.screens.formcoach

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.discflightschool.app.LocalAppContainer
import com.discflightschool.app.ui.Formatting
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.EmptyState
import com.discflightschool.app.ui.components.readableWidth
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.core.data.ThrowHistoryAnalytics
import com.discflightschool.core.data.ThrowHistoryStats
import com.discflightschool.core.model.ThrowSessionSummary
import com.discflightschool.core.model.ThrowTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Unified throw history (Form + Flight + Disc): filterable by throw type,
 * personal bag disc, and observed 2-D flight curve, with form score & distance
 * trends over time and 1-tap reopen even after deleting the source `.mp4`.
 */
@Composable
fun FormHistoryScreen(
    onBack: () -> Unit,
    onOpenSession: () -> Unit = {},
) {
    val container = LocalAppContainer.current
    val repository = container.throwSessionRepository
    val sessions by repository.sessions.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var confirmClear by remember { mutableStateOf(false) }
    var sessionToDelete by remember { mutableStateOf<ThrowSessionSummary?>(null) }
    var selectedThrowType by remember { mutableStateOf<String?>(null) }
    var selectedDiscKey by remember { mutableStateOf<String?>(null) }
    var selectedFlightCurve by remember { mutableStateOf<String?>(null) }

    val showThrowTypeFilter = remember(sessions) { ThrowHistoryAnalytics.hasBothThrowTypes(sessions) }
    val discFilters = remember(sessions) { ThrowHistoryAnalytics.discFacets(sessions) }
    val curveFilters = remember(sessions) { ThrowHistoryAnalytics.flightCurveFacets(sessions) }

    val activeThrowType = selectedThrowType?.takeIf { showThrowTypeFilter }
    val activeDiscKey = selectedDiscKey?.takeIf { key -> discFilters.any { it.key == key } }
    val activeFlightCurve = selectedFlightCurve?.takeIf { curve -> curve in curveFilters }
    val hasActiveFilters = activeThrowType != null || activeDiscKey != null || activeFlightCurve != null

    val visibleSessions = remember(sessions, activeThrowType, activeDiscKey, activeFlightCurve) {
        ThrowHistoryAnalytics.filter(
            sessions = sessions,
            throwType = activeThrowType,
            discKey = activeDiscKey,
            flightCurve = activeFlightCurve,
        )
    }

    val stats = remember(visibleSessions) { ThrowHistoryAnalytics.summarize(visibleSessions) }
    val backhandScores = remember(visibleSessions) {
        ThrowHistoryAnalytics.formScoreTrend(visibleSessions, ThrowTypes.BACKHAND, n = 10)
    }
    val forehandScores = remember(visibleSessions) {
        ThrowHistoryAnalytics.formScoreTrend(visibleSessions, ThrowTypes.FOREHAND, n = 10)
    }
    val distanceTrend = remember(visibleSessions) {
        ThrowHistoryAnalytics.distanceTrendFeet(visibleSessions, n = 12)
    }

    Scaffold(
        topBar = {
            AppTopBar(title = "Throw history", onBack = onBack) {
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
                title = "No throws recorded yet",
                message = "Analyze a throw video to start tracking your form, flight curves, and distance over time.",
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
            if (showThrowTypeFilter) {
                item(key = "throw_type_filters") {
                    LazyRow(
                        modifier = Modifier.readableWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "type_all") {
                            FilterChip(
                                selected = activeThrowType == null,
                                onClick = { selectedThrowType = null },
                                label = { Text("All throws") },
                            )
                        }
                        item(key = "type_bh") {
                            FilterChip(
                                selected = activeThrowType == ThrowTypes.BACKHAND,
                                onClick = {
                                    selectedThrowType = if (activeThrowType == ThrowTypes.BACKHAND) {
                                        null
                                    } else {
                                        ThrowTypes.BACKHAND
                                    }
                                },
                                label = { Text("Backhand") },
                            )
                        }
                        item(key = "type_fh") {
                            FilterChip(
                                selected = activeThrowType == ThrowTypes.FOREHAND,
                                onClick = {
                                    selectedThrowType = if (activeThrowType == ThrowTypes.FOREHAND) {
                                        null
                                    } else {
                                        ThrowTypes.FOREHAND
                                    }
                                },
                                label = { Text("Forehand") },
                            )
                        }
                    }
                }
            }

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
                        items(discFilters, key = { it.key }) { option ->
                            FilterChip(
                                selected = activeDiscKey == option.key,
                                onClick = {
                                    selectedDiscKey = if (activeDiscKey == option.key) null else option.key
                                },
                                label = { Text(option.label) },
                            )
                        }
                    }
                }
            }

            if (curveFilters.isNotEmpty()) {
                item(key = "curve_filters") {
                    LazyRow(
                        modifier = Modifier.readableWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "all_curves") {
                            FilterChip(
                                selected = activeFlightCurve == null,
                                onClick = { selectedFlightCurve = null },
                                label = { Text("All flight curves") },
                            )
                        }
                        items(curveFilters, key = { it }) { curve ->
                            FilterChip(
                                selected = activeFlightCurve == curve,
                                onClick = {
                                    selectedFlightCurve = if (activeFlightCurve == curve) null else curve
                                },
                                label = { Text(curve) },
                            )
                        }
                    }
                }
            }

            if (visibleSessions.isEmpty()) {
                item(key = "empty_filtered") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .readableWidth()
                            .fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "No throws match these filters",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "Try clearing one of the active throw, disc, or flight-curve filters.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            if (hasActiveFilters) {
                                OutlinedButton(
                                    onClick = {
                                        selectedThrowType = null
                                        selectedDiscKey = null
                                        selectedFlightCurve = null
                                    },
                                ) {
                                    Text("Clear filters")
                                }
                            }
                        }
                    }
                }
            } else {
                item(key = "history_summary") {
                    HistorySummaryStrip(
                        stats = stats,
                        modifier = Modifier.readableWidth(),
                    )
                }

                if (backhandScores.isNotEmpty()) {
                    item(key = "trend_backhand") {
                        TrendSection(
                            scores = backhandScores,
                            label = "Backhand form",
                            modifier = Modifier.readableWidth(),
                        )
                    }
                }
                if (forehandScores.isNotEmpty()) {
                    item(key = "trend_forehand") {
                        TrendSection(
                            scores = forehandScores,
                            label = "Forehand form",
                            modifier = Modifier.readableWidth(),
                        )
                    }
                }
                if (distanceTrend.size >= 2) {
                    item(key = "trend_distance") {
                        DistanceTrendSection(
                            distancesFeet = distanceTrend,
                            modifier = Modifier.readableWidth(),
                        )
                    }
                }
                if (backhandScores.isNotEmpty() || forehandScores.isNotEmpty() || distanceTrend.size >= 2) {
                    item(key = "trend_divider") {
                        HorizontalDivider(Modifier.readableWidth())
                    }
                }

                items(visibleSessions, key = { it.id }) { session ->
                    SessionCard(
                        session = session,
                        onOpen = if (session.hasDetail) {
                            {
                                scope.launch {
                                    val detail = withContext(Dispatchers.IO) {
                                        repository.loadDetail(session.id)
                                    }
                                    if (detail != null && detail.formFrames.isNotEmpty()) {
                                        container.workbench.loadSavedSession(session, detail)
                                        onOpenSession()
                                    }
                                }
                            }
                        } else {
                            null
                        },
                        onDelete = { sessionToDelete = session },
                        modifier = Modifier.readableWidth(),
                    )
                }
            }
        }
    }

    sessionToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { sessionToDelete = null },
            title = { Text("Delete throw?") },
            text = {
                Text(
                    "Remove the saved throw from ${Formatting.dateTime(target.date)}? " +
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
            text = { Text("Delete all saved throws? This cannot be undone.") },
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
private fun HistorySummaryStrip(
    stats: ThrowHistoryStats,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SummaryStatTile(
            label = "Throws",
            value = stats.totalCount.toString(),
            caption = if (stats.trackedFlightCount > 0) "${stats.trackedFlightCount} tracked" else "Form only",
            modifier = Modifier.weight(1f),
        )
        SummaryStatTile(
            label = "Avg form",
            value = stats.avgFormScore?.let(Formatting::decimal) ?: "—",
            caption = "0–100 scale",
            valueColor = stats.avgFormScore?.let(Formatting::scoreColor)
                ?: MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        val thirdLabel = if (stats.bestDistanceFeet != null) "Best dist" else "Top curve"
        val thirdValue = stats.bestDistanceFeet?.let {
            "${PostureAnalysisController.formatDistanceInput(it)} ft"
        } ?: (stats.topFlightCurve ?: "—")
        val thirdCaption = if (stats.bestDistanceFeet != null) {
            stats.topFlightCurve ?: "Self-reported"
        } else {
            "Observed 2-D"
        }
        SummaryStatTile(
            label = thirdLabel,
            value = thirdValue,
            caption = thirdCaption,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SummaryStatTile(
    label: String,
    value: String,
    caption: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                textAlign = TextAlign.Center,
            )
            Text(
                caption,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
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
            values = scores,
            minBound = 0.0,
            maxBound = 100.0,
            lineColor = AppColors.Info,
            description = when (scores.size) {
                1 -> "1 scored throw: ${Formatting.decimal(scores.first())}"
                else -> "Form score trend over ${scores.size} throws, from ${Formatting.decimal(scores.first())} " +
                    "to ${Formatting.decimal(scores.last())}"
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                if (scores.size == 1) "1 throw" else "${scores.size} throws",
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

@Composable
private fun DistanceTrendSection(
    distancesFeet: List<Double>,
    modifier: Modifier = Modifier,
) {
    if (distancesFeet.size < 2) return
    val minDist = (distancesFeet.minOrNull() ?: 0.0)
    val maxDist = (distancesFeet.maxOrNull() ?: 100.0)
    val pad = ((maxDist - minDist) * 0.15).coerceAtLeast(15.0)
    val lo = (minDist - pad).coerceAtLeast(0.0)
    val hi = maxDist + pad

    Column(modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
        Text(
            "Self-reported distance trend",
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
        )
        Spacer(Modifier.height(6.dp))
        TrendChart(
            values = distancesFeet,
            minBound = lo,
            maxBound = hi,
            lineColor = AppColors.Good,
            description = "Distance trend over ${distancesFeet.size} throws, from " +
                "${PostureAnalysisController.formatDistanceInput(distancesFeet.first())} ft to " +
                "${PostureAnalysisController.formatDistanceInput(distancesFeet.last())} ft",
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "Best: ${PostureAnalysisController.formatDistanceInput(maxDist)} ft",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Latest: ${PostureAnalysisController.formatDistanceInput(distancesFeet.last())} ft",
                style = MaterialTheme.typography.labelSmall,
                color = AppColors.Good,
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

/** Chronological line/area chart plotted against `[minBound, maxBound]`. */
@Composable
private fun TrendChart(
    values: List<Double>,
    minBound: Double,
    maxBound: Double,
    lineColor: Color,
    description: String,
    modifier: Modifier = Modifier,
) {
    val line = remember { Path() }
    val fill = remember { Path() }
    val span = (maxBound - minBound).coerceAtLeast(1.0)

    Canvas(modifier.semantics { contentDescription = description }) {
        if (values.isEmpty() || size.width <= 0f || size.height <= 0f) return@Canvas

        fun yFor(value: Double): Float {
            val normalized = ((value - minBound) / span).coerceIn(0.0, 1.0)
            return size.height - normalized.toFloat() * size.height
        }

        if (values.size == 1) {
            val center = Offset(size.width / 2f, yFor(values.first()))
            drawCircle(
                color = lineColor.copy(alpha = 0.2f),
                radius = 8.dp.toPx(),
                center = center,
            )
            drawCircle(
                color = lineColor,
                radius = 4.dp.toPx(),
                center = center,
            )
            return@Canvas
        }

        val stepX = size.width / (values.size - 1)
        line.reset()
        fill.reset()
        values.forEachIndexed { index, value ->
            val x = index * stepX
            val y = yFor(value)
            if (index == 0) {
                line.moveTo(x, y)
                fill.moveTo(x, size.height)
                fill.lineTo(x, y)
            } else {
                line.lineTo(x, y)
                fill.lineTo(x, y)
            }
        }
        fill.lineTo((values.size - 1) * stepX, size.height)
        fill.close()

        drawPath(fill, lineColor.copy(alpha = 0.16f))
        drawPath(line, lineColor, style = Stroke(width = 2.dp.toPx()))

        values.forEachIndexed { index, value ->
            drawCircle(
                lineColor,
                radius = 3.dp.toPx(),
                center = Offset(index * stepX, yFor(value)),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionCard(
    session: ThrowSessionSummary,
    onOpen: (() -> Unit)?,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val score = session.formScore
    val color = score?.let(Formatting::scoreColor)
        ?: MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onOpen != null) {
                    Modifier.clickable(onClickLabel = "Review saved throw", onClick = onOpen)
                } else {
                    Modifier
                },
            ),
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
                val footerText = buildString {
                    append("${session.frameCount} frames analyzed")
                    if (session.hasDetail && session.videoPath == null) {
                        append(" · Video removed (analytics kept)")
                    } else if (session.hasDetail) {
                        append(" · Tap to review")
                    }
                }
                Text(
                    footerText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.DeleteOutline,
                    contentDescription = "Delete throw",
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
