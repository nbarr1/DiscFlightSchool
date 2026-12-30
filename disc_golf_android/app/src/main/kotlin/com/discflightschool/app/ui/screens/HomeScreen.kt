package com.discflightschool.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.discflightschool.app.R
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.NavigationCard
import com.discflightschool.app.ui.components.readableWidth
import com.discflightschool.app.ui.theme.AppColors

/** Home hub for Form Coach, My Bag, Disc Roulette, Knowledge Base, and Privacy Policy. */
@Composable
fun HomeScreen(
    onOpenFormCoach: () -> Unit,
    onOpenBag: () -> Unit,
    onOpenRoulette: () -> Unit,
    onOpenKnowledgeBase: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
) {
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
            Spacer(Modifier.height(16.dp))
            Image(
                painter = painterResource(R.drawable.ic_disc_golf_basket),
                contentDescription = null,
                modifier = Modifier.size(80.dp),
            )
            Spacer(Modifier.height(24.dp))
            // The app bar already names the app; the headline says what the
            // screen is for instead of repeating it.
            Text(
                "What do you want to work on?",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(32.dp))

            NavigationCard(
                title = "Form Coach",
                description = "Analyze and improve your throwing form",
                icon = Icons.Default.AccessibilityNew,
                accent = AppColors.FormCoach,
                onClick = onOpenFormCoach,
            )
            Spacer(Modifier.height(16.dp))
            NavigationCard(
                title = "My Bag",
                description = "Manage your discs for throws and roulette",
                icon = Icons.Default.Album,
                accent = AppColors.Info,
                onClick = onOpenBag,
            )
            Spacer(Modifier.height(16.dp))
            NavigationCard(
                title = "Disc Roulette",
                description = "Random shot challenges and scored rounds",
                icon = Icons.Default.Casino,
                accent = AppColors.Roulette,
                onClick = onOpenRoulette,
            )
            Spacer(Modifier.height(16.dp))
            NavigationCard(
                title = "Knowledge Base",
                description = "Research-backed tips and FAQ",
                icon = Icons.AutoMirrored.Filled.MenuBook,
                accent = AppColors.KnowledgeBase,
                onClick = onOpenKnowledgeBase,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
