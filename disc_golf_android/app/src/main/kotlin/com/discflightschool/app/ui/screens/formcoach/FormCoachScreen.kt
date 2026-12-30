package com.discflightschool.app.ui.screens.formcoach

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.discflightschool.app.LocalAppContainer
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.SectionCard
import com.discflightschool.app.ui.components.readableWidth
import com.discflightschool.app.ui.components.rememberVideoPickers
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.core.model.ThrowTypes
import kotlinx.coroutines.launch

/**
 * The entry point for form analysis: pick who to compare against, then bring a
 * video in.
 *
 * Throw type is chosen before the pro, because not every player in the baseline
 * database has data for every throw type — picking the type first keeps the
 * list honest rather than offering a comparison that has nothing behind it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormCoachScreen(
    onBack: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenBag: () -> Unit,
    onVideoSelected: () -> Unit,
    onOpenAnalysis: () -> Unit,
) {
    val container = LocalAppContainer.current
    val workbench = container.workbench
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val allBagDiscs by container.bagRepository.discs.collectAsStateWithLifecycle()
    val activeBagDiscs = remember(allBagDiscs) { allBagDiscs.filter { it.inBag } }

    var playersWithBackhand by remember { mutableStateOf<List<String>>(emptyList()) }
    var playersWithForehand by remember { mutableStateOf<List<String>>(emptyList()) }
    var playersLoaded by remember { mutableStateOf(false) }
    var proMenuExpanded by remember { mutableStateOf(false) }
    var discMenuExpanded by remember { mutableStateOf(false) }

    var storedCount by remember { mutableIntStateOf(0) }
    var storedBytes by remember { mutableLongStateOf(0L) }
    var showStoredVideos by remember { mutableStateOf(false) }

    // Handedness and throw type are remembered across launches rather than
    // resetting to a right-handed backhand every time the process starts.
    val preferences = container.appPreferences
    var throwType by remember {
        mutableStateOf(
            preferences.preferredThrowType
                .takeIf { it == ThrowTypes.BACKHAND || it == ThrowTypes.FOREHAND }
                ?: ThrowTypes.BACKHAND,
        )
    }
    var selectedPro by remember { mutableStateOf(workbench.proPlayer) }
    var selectedBagDiscId by remember { mutableStateOf(workbench.selectedBagDiscId) }
    var isLeftHanded by remember { mutableStateOf(preferences.isLeftHanded) }

    LaunchedEffect(activeBagDiscs) {
        if (selectedBagDiscId != null && activeBagDiscs.none { it.id == selectedBagDiscId }) {
            selectedBagDiscId = null
        }
    }

    suspend fun refreshStorageSummary() {
        val (count, bytes) = container.videoLibrary.storedVideoCountAndBytes()
        storedCount = count
        storedBytes = bytes
    }

    LaunchedEffect(Unit) {
        val database = container.proBaselineRepository.database()
        if (database != null) {
            playersWithBackhand = database.playerNames.filter {
                database.hasThrowType(it, ThrowTypes.BACKHAND)
            }
            playersWithForehand = database.playerNames.filter {
                database.hasThrowType(it, ThrowTypes.FOREHAND)
            }
        }
        val validForCurrent = if (throwType == ThrowTypes.BACKHAND) {
            playersWithBackhand
        } else {
            playersWithForehand
        }
        if (selectedPro != null && selectedPro !in validForCurrent) {
            selectedPro = null
        }
        playersLoaded = true
        refreshStorageSummary()
    }

    val filteredPlayers = if (throwType == ThrowTypes.BACKHAND) {
        playersWithBackhand
    } else {
        playersWithForehand
    }

    fun startSession(videoPath: String) {
        workbench.startFormSession(
            videoPath = videoPath,
            proPlayer = selectedPro,
            throwType = throwType,
            isLeftHanded = isLeftHanded,
            bagDiscId = selectedBagDiscId,
        )
        onVideoSelected()
    }

    val pickers = rememberVideoPickers(
        onVideoReady = { path -> startSession(path) },
        onFailed = { message -> scope.launch { snackbarHostState.showSnackbar(message) } },
    )
    val isImporting = pickers.isImporting

    Scaffold(
        topBar = {
            AppTopBar(title = "Form Coach", onBack = onBack) {
                IconButton(onClick = onOpenHistory) {
                    Icon(Icons.Default.History, contentDescription = "Session history")
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .readableWidth()
                .padding(16.dp),
        ) {
            SectionCard(title = "Throw setup", accent = AppColors.FormCoach) {
                Column {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = throwType == ThrowTypes.BACKHAND,
                            onClick = {
                                throwType = ThrowTypes.BACKHAND
                                preferences.preferredThrowType = ThrowTypes.BACKHAND
                                if (selectedPro != null && selectedPro !in playersWithBackhand) {
                                    selectedPro = null
                                }
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        ) {
                            Text("Backhand")
                        }
                        SegmentedButton(
                            selected = throwType == ThrowTypes.FOREHAND,
                            onClick = {
                                throwType = ThrowTypes.FOREHAND
                                preferences.preferredThrowType = ThrowTypes.FOREHAND
                                if (selectedPro != null && selectedPro !in playersWithForehand) {
                                    selectedPro = null
                                }
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        ) {
                            Text("Forehand")
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    if (!playersLoaded) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    } else {
                        ExposedDropdownMenuBox(
                            expanded = proMenuExpanded,
                            onExpandedChange = { proMenuExpanded = it },
                        ) {
                            OutlinedTextField(
                                value = selectedPro ?: "Target form range (recommended)",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Reference target") },
                                trailingIcon = {
                                    ExposedDropdownMenuDefaults.TrailingIcon(proMenuExpanded)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                            )
                            ExposedDropdownMenu(
                                expanded = proMenuExpanded,
                                onDismissRequest = { proMenuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Target form range (recommended)") },
                                    onClick = {
                                        selectedPro = null
                                        proMenuExpanded = false
                                    },
                                )
                                filteredPlayers.forEach { player ->
                                    DropdownMenuItem(
                                        text = { Text("Compare vs $player") },
                                        onClick = {
                                            selectedPro = player
                                            proMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    if (activeBagDiscs.isEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Disc thrown (optional)", fontWeight = FontWeight.Medium)
                                Text(
                                    "Add discs to My Bag to tag throws and filter your history by mold.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = onOpenBag) {
                                Text("Open bag")
                            }
                        }
                    } else {
                        val selectedDisc = remember(selectedBagDiscId, activeBagDiscs) {
                            activeBagDiscs.firstOrNull { it.id == selectedBagDiscId }
                        }
                        ExposedDropdownMenuBox(
                            expanded = discMenuExpanded,
                            onExpandedChange = { discMenuExpanded = it },
                        ) {
                            OutlinedTextField(
                                value = selectedDisc?.labelWithPlastic ?: "No disc selected",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Disc thrown (optional)") },
                                trailingIcon = {
                                    ExposedDropdownMenuDefaults.TrailingIcon(discMenuExpanded)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                            )
                            ExposedDropdownMenu(
                                expanded = discMenuExpanded,
                                onDismissRequest = { discMenuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("No disc selected") },
                                    onClick = {
                                        selectedBagDiscId = null
                                        workbench.selectedBagDiscId = null
                                        discMenuExpanded = false
                                    },
                                )
                                activeBagDiscs.forEach { disc ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(disc.labelWithPlastic)
                                                Text(
                                                    "${disc.category} · ${disc.flightNumbersLabel}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        },
                                        onClick = {
                                            selectedBagDiscId = disc.id
                                            workbench.selectedBagDiscId = disc.id
                                            discMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = onOpenBag) {
                                Text("Manage my bag")
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(
                                value = isLeftHanded,
                                role = Role.Switch,
                                onValueChange = {
                                    isLeftHanded = it
                                    preferences.isLeftHanded = it
                                },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Left-handed thrower", fontWeight = FontWeight.Medium)
                            Text(
                                "Mirrors the angle analysis, so the throwing arm is always " +
                                    "scored as the dominant one.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = isLeftHanded,
                            onCheckedChange = null,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            SectionCard(title = "Filming setup (3/4 rear angle)", accent = AppColors.Info) {
                Text(
                    "Set your phone on a tripod behind the tee and 25–35° to your open " +
                        "(chest) side so your full body stays in frame from reach-back " +
                        "through follow-through in good light.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(20.dp))

            Button(
                onClick = { pickers.pickFromLibrary() },
                enabled = !isImporting,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (isImporting) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Importing video...")
                } else {
                    Icon(Icons.Default.VideoLibrary, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Upload form video")
                }
            }

            Spacer(Modifier.height(12.dp))

            FilledTonalButton(
                onClick = { pickers.recordVideo() },
                enabled = !isImporting,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Videocam, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Record form video")
            }

            val lastAnalysis = workbench.analysis
            if (lastAnalysis != null) {
                Spacer(Modifier.height(20.dp))
                SectionCard(title = "Last analysis", accent = AppColors.FormCoach) {
                    Column {
                        if (lastAnalysis.isFailed) {
                            Text(
                                lastAnalysis.failureReason
                                    ?: "Pose detection could not measure the last video.",
                                color = AppColors.Warning,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            Text(
                                "${lastAnalysis.frames.size} frames analyzed" +
                                    (workbench.proPlayer?.let { " · compared with $it" } ?: ""),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onOpenAnalysis) {
                            Text(if (lastAnalysis.isFailed) "View filming tips" else "View analysis")
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            SectionCard(title = "Stored videos", accent = AppColors.FormCoach) {
                Column {
                    Text(
                        if (storedCount == 0) {
                            "No saved videos in app storage."
                        } else {
                            "$storedCount saved ${if (storedCount == 1) "video" else "videos"} · " +
                                formatVideoSize(storedBytes)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { showStoredVideos = true },
                        enabled = storedCount > 0,
                    ) {
                        Text("Manage stored videos")
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showStoredVideos) {
        StoredVideosDialog(
            videoLibrary = container.videoLibrary,
            workbench = workbench,
            throwSessionRepository = container.throwSessionRepository,
            onChanged = { scope.launch { refreshStorageSummary() } },
            onDismiss = { showStoredVideos = false },
        )
    }
}
