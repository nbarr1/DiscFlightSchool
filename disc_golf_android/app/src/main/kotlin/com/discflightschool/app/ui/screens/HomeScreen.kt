package com.discflightschool.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.discflightschool.app.LocalAppContainer
import com.discflightschool.app.R
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.NavigationCard
import com.discflightschool.app.ui.components.readableWidth
import com.discflightschool.app.ui.theme.AppColors

/**
 * Unified offline home hub for Analyze Throw (Form + Flight), My Bag,
 * Disc Roulette (with live active-round resume), Knowledge Base, and Privacy Policy.
 */
@Composable
fun HomeScreen(
    onOpenFormCoach: () -> Unit,
    onOpenHistory: () -> Unit = {},
    onOpenBag: () -> Unit,
    onOpenRoulette: () -> Unit,
    onResumeRound: () -> Unit = {},
    onOpenKnowledgeBase: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
) {
    val container = LocalAppContainer.current
    val currentRound by container.scoringRepository.currentRound.collectAsStateWithLifecycle()
    val bagDiscs by container.bagRepository.discs.collectAsStateWithLifecycle()
    val throwSessions by container.throwSessionRepository.sessions.collectAsStateWithLifecycle()

    val activeRound = currentRound?.takeIf { !it.isComplete }
    val activeBagCount = bagDiscs.count { it.inBag }

    Scaffold(
        topBar = {
            AppTopBar(title = "Disc Flight School") {
                IconButton(onClick = onOpenPrivacyPolicy) {
                    Icon(Icons.Default.PrivacyTip, contentDescription = "Privacy policy")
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
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(12.dp))
            Image(
                painter = painterResource(R.drawable.ic_disc_golf_basket),
                contentDescription = null,
                modifier = Modifier.size(72.dp),
            )
            Spacer(Modifier.height(18.dp))
            Text(
                "What do you want to work on?",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "100% offline · on-device form, flight & bag analytics",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(22.dp))

            if (activeRound != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = AppColors.Roulette.copy(alpha = 0.14f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.5.dp, AppColors.Roulette, RoundedCornerShape(14.dp))
                        .clickable(onClickLabel = "Resume active round", onClick = onResumeRound),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = AppColors.Roulette,
                            modifier = Modifier.size(28.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            val currentHoleNum = activeRound.playerNames
                                .minOfOrNull { activeRound.currentHole(it) }
                                ?.coerceAtMost(activeRound.coursePars.size)
                                ?: 1
                            val totalHoles = activeRound.coursePars.size
                            val playerCount = activeRound.playerNames.size
                            Text(
                                "Resume active round",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = AppColors.Roulette,
                            )
                            Text(
                                "Hole $currentHoleNum of $totalHoles · $playerCount " +
                                    if (playerCount == 1) "player" else "players",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = AppColors.Roulette,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            NavigationCard(
                title = "Analyze Throw",
                description = "Form biomechanics, 3/4-angle flight tracker & coaching cues",
                icon = Icons.Default.AccessibilityNew,
                accent = AppColors.FormCoach,
                onClick = onOpenFormCoach,
            )

            if (throwSessions.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onOpenHistory,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        Icons.Default.History,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (throwSessions.size == 1) {
                            "Review 1 saved throw"
                        } else {
                            "Review throw history (${throwSessions.size})"
                        },
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            NavigationCard(
                title = "My Bag",
                description = if (activeBagCount > 0) {
                    "$activeBagCount ${if (activeBagCount == 1) "disc" else "discs"} in bag · 350+ offline molds"
                } else {
                    "Build your bag from 350+ offline molds"
                },
                icon = Icons.Default.Album,
                accent = AppColors.Info,
                onClick = onOpenBag,
            )
            Spacer(Modifier.height(16.dp))
            NavigationCard(
                title = "Disc Roulette",
                description = "Random shot challenges and weighted scored rounds",
                icon = Icons.Default.Casino,
                accent = AppColors.Roulette,
                onClick = onOpenRoulette,
            )
            Spacer(Modifier.height(16.dp))
            NavigationCard(
                title = "Knowledge Base",
                description = "Step-by-step drills, flight physics & research FAQ",
                icon = Icons.AutoMirrored.Filled.MenuBook,
                accent = AppColors.KnowledgeBase,
                onClick = onOpenKnowledgeBase,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
