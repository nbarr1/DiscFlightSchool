package com.discflightschool.app.ui.screens.formcoach

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.discflightschool.app.LocalAppContainer
import com.discflightschool.app.ui.Formatting
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.EmptyState
import com.discflightschool.app.ui.components.LoadingState
import com.discflightschool.app.ui.components.SectionCard
import com.discflightschool.app.ui.components.readableWidth
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.posture.AngleTargetRange
import com.discflightschool.core.posture.CompositeFormTargets
import com.discflightschool.core.posture.PostureMath
import com.discflightschool.core.posture.TargetPhaseComparison

/**
 * Phase-by-phase breakdown of the user's angles against either the default
 * [CompositeFormTargets] (all five phases including `plant`) or an optionally
 * chosen individual pro reference.
 *
 * Uses the same ±1-frame window and unified 1.5 pts/deg scoring rate as
 * [PostureAnalysisController] so both screens always agree.
 */
@Composable
fun PhaseComparisonScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val workbench = container.workbench

    val analysis = workbench.analysis
    val proName = workbench.proPlayer
    val phaseFrames = workbench.phaseFrameIndices

    var proPhaseAngles by remember { mutableStateOf<Map<String, Map<String, Double>>?>(null) }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(proName, workbench.throwType) {
        if (proName == null) {
            proPhaseAngles = emptyMap()
        } else {
            val database = container.proBaselineRepository.database()
            proPhaseAngles = database?.phaseAnglesWithFallback(proName, workbench.throwType)?.angles
                ?: emptyMap()
        }
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = if (proName != null) "vs $proName" else "Target form breakdown",
                onBack = onBack,
            )
        },
    ) { padding ->
        if (analysis == null || analysis.isFailed || analysis.frames.isEmpty()) {
            EmptyState(
                icon = Icons.AutoMirrored.Filled.CompareArrows,
                title = if (analysis?.isFailed == true) "Analysis unavailable" else "No analysis available",
                message = analysis?.failureReason
                    ?: "Analyze a valid form video before viewing phase details.",
                modifier = Modifier.padding(padding),
            ) {
                Button(onClick = onBack) { Text("Go back") }
            }
            return@Scaffold
        }

        val angles = proPhaseAngles
        if (proName != null && angles == null) {
            LoadingState("Loading pro data...", Modifier.padding(padding))
            return@Scaffold
        }

        val comparisons: List<Pair<String, List<TargetPhaseComparison>>> = remember(
            analysis,
            workbench.throwType,
            phaseFrames,
            proName,
            angles,
        ) {
            if (proName != null && angles != null) {
                val userPhaseAngles = PostureMath.extractUserPhaseAngles(
                    frames = analysis.frames,
                    throwType = workbench.throwType,
                    phaseFrameIndices = phaseFrames.ifEmpty { null },
                    windowRadius = 1,
                )
                ProBaselineDatabase.phaseNames(workbench.throwType).mapNotNull { phase ->
                    val userAngles = userPhaseAngles[phase] ?: return@mapNotNull null
                    val proAngles = angles[phase].orEmpty()
                    val rows = PostureMath.comparePhaseAngles(userAngles, proAngles).map { row ->
                        TargetPhaseComparison(
                            angleKey = row.angleKey,
                            userAngle = row.userAngle,
                            targetMin = row.proAngle,
                            targetMax = row.proAngle,
                            targetIdeal = row.proAngle,
                        )
                    }
                    phase to rows
                }
            } else {
                val userPhaseAngles = PostureMath.extractAllPhaseAngles(
                    frames = analysis.frames,
                    throwType = workbench.throwType,
                    phaseFrameIndices = phaseFrames.ifEmpty { null },
                    windowRadius = 1,
                )
                CompositeFormTargets.targetsFor(workbench.throwType).mapNotNull { (phase, targets) ->
                    val userAngles = userPhaseAngles[phase] ?: return@mapNotNull null
                    phase to CompositeFormTargets.compareWithTargets(userAngles, targets)
                }
            }
        }

        if (comparisons.none { it.second.isNotEmpty() }) {
            EmptyState(
                icon = Icons.AutoMirrored.Filled.CompareArrows,
                title = "Nothing to compare yet",
                message = "Not enough joint landmarks were measured clearly at the throw phases.",
                modifier = Modifier.padding(padding),
            ) {
                Button(onClick = onBack) { Text("Go back") }
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "overall_score") {
                OverallScoreCard(
                    phases = comparisons.map { it.second },
                    proName = proName,
                    modifier = Modifier.readableWidth(),
                )
            }

            items(comparisons.size, key = { comparisons[it].first }) { index ->
                val (phase, rows) = comparisons[index]
                PhaseCard(
                    phase = phase,
                    rows = rows,
                    isLeftHanded = workbench.isLeftHanded,
                    targetColumnLabel = if (proName != null) "Pro" else "Target",
                    expanded = expanded[phase] ?: true,
                    onToggle = { expanded[phase] = !(expanded[phase] ?: true) },
                    modifier = Modifier.readableWidth(),
                )
            }
        }
    }
}

/** Unified score from mean degrees outside target band (1.5 pts per degree). */
private fun matchPercent(rows: List<TargetPhaseComparison>): Double {
    if (rows.isEmpty()) return 0.0
    return rows.sumOf { row ->
        (100.0 - row.difference * AngleTargetRange.DEFAULT_PENALTY_PER_DEGREE).coerceIn(0.0, 100.0)
    } / rows.size
}

@Composable
private fun OverallScoreCard(
    phases: List<List<TargetPhaseComparison>>,
    proName: String?,
    modifier: Modifier = Modifier,
) {
    val rows = phases.flatten()
    val averageOutside = if (rows.isEmpty()) 0.0 else rows.sumOf { it.difference } / rows.size
    val match = matchPercent(rows)

    SectionCard(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (proName != null) "Overall match vs $proName" else "Overall target form score",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "${match.toInt()}%",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = matchColor(match),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (proName != null) {
                    "Average difference: ${Formatting.degrees(averageOutside)} across ${rows.size} angles " +
                        "(±1-frame phase window)"
                } else {
                    "Average outside target band: ${Formatting.degrees(averageOutside)} across " +
                        "${rows.size} measurements (angles inside range score 100%)"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PhaseCard(
    phase: String,
    rows: List<TargetPhaseComparison>,
    isLeftHanded: Boolean,
    targetColumnLabel: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val match = matchPercent(rows)

    SectionCard(modifier = modifier) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics {
                        stateDescription = if (expanded) "Expanded" else "Collapsed"
                    }
                    .clickable(
                        role = Role.Button,
                        onClickLabel = if (expanded) "Collapse" else "Expand",
                        onClick = onToggle,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        Formatting.phaseLabel(phase),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Phase score: ${match.toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = matchColor(match),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Icon(
                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            AnimatedVisibility(expanded) {
                Column(Modifier.padding(top = 8.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        HeaderCell("Angle", 2.3f)
                        HeaderCell("You", 1.0f, TextAlign.Center)
                        HeaderCell(targetColumnLabel, 1.5f, TextAlign.Center)
                        HeaderCell("Off", 1.0f, TextAlign.Center)
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    rows.forEach { row ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                        ) {
                            BodyCell(Formatting.angleLabel(row.angleKey, isLeftHanded), 2.3f)
                            BodyCell("${row.userAngle.toInt()}°", 1.0f, TextAlign.Center)
                            BodyCell(
                                if (row.isPointTarget) {
                                    "${row.targetIdeal.toInt()}°"
                                } else {
                                    "${row.targetMin.toInt()}–${row.targetMax.toInt()}°"
                                },
                                1.5f,
                                TextAlign.Center,
                            )
                            BodyCell(
                                text = if (row.difference < 0.5) "In" else "${row.difference.toInt()}°",
                                weight = 1.0f,
                                align = TextAlign.Center,
                                color = differenceColor(row.difference),
                                bold = true,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.HeaderCell(
    text: String,
    weight: Float,
    align: TextAlign = TextAlign.Start,
) {
    Text(
        text,
        modifier = Modifier.weight(weight),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        textAlign = align,
    )
}

@Composable
private fun RowScope.BodyCell(
    text: String,
    weight: Float,
    align: TextAlign = TextAlign.Start,
    color: Color = AppColors.OnSurface,
    bold: Boolean = false,
) {
    Text(
        text,
        modifier = Modifier.weight(weight),
        style = MaterialTheme.typography.bodySmall,
        textAlign = align,
        color = color,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
    )
}

private fun differenceColor(difference: Double): Color = when {
    difference < 8 -> AppColors.Good
    difference < 20 -> AppColors.Warning
    else -> AppColors.Bad
}

private fun matchColor(match: Double): Color = when {
    match >= 85 -> AppColors.Good
    match >= 70 -> AppColors.Warning
    else -> AppColors.Bad
}
