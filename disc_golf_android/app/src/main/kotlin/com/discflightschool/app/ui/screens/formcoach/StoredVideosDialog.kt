package com.discflightschool.app.ui.screens.formcoach

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.discflightschool.app.data.VideoLibrary
import com.discflightschool.app.ui.WorkbenchState
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.core.data.ThrowSessionRepository
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Format a byte count into a compact human-readable KB or MB string. */
internal fun formatVideoSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return if (safe < 1024L * 1024L) {
        val kb = if (safe == 0L) 0.0 else (safe / 1024.0).coerceAtLeast(1.0)
        String.format(Locale.US, "%.0f KB", kb)
    } else {
        String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
    }
}

/**
 * Dialog listing videos saved in app storage so the user can inspect storage
 * usage and delete individual clips or clear all stored videos.
 */
@Composable
internal fun StoredVideosDialog(
    videoLibrary: VideoLibrary,
    workbench: WorkbenchState,
    throwSessionRepository: ThrowSessionRepository? = null,
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<List<File>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var confirmDeleteAll by remember { mutableStateOf(false) }

    suspend fun reloadFiles() {
        files = withContext(Dispatchers.IO) { videoLibrary.storedVideos() }
        loaded = true
    }

    LaunchedEffect(Unit) { reloadFiles() }

    val totalBytes = files.sumOf { it.length().coerceAtLeast(0L) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Stored videos") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (!loaded) {
                    Text(
                        "Checking saved videos...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (files.isEmpty()) {
                    Text(
                        "No videos are currently saved in app storage.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        "${files.size} ${if (files.size == 1) "video" else "videos"} · " +
                            formatVideoSize(totalBytes),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(files, key = { it.absolutePath }) { file ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        file.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        formatVideoSize(file.length()),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            val deleted = withContext(Dispatchers.IO) {
                                                videoLibrary.deleteVideo(file.absolutePath)
                                            }
                                            if (deleted) {
                                                throwSessionRepository?.clearVideoPath(file.absolutePath)
                                                val activePath = workbench.formVideoPath
                                                if (activePath != null &&
                                                    (activePath == file.absolutePath || !File(activePath).isFile)
                                                ) {
                                                    workbench.clearFormSession()
                                                }
                                                reloadFiles()
                                                onChanged()
                                            }
                                        }
                                    },
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Delete ${file.name}",
                                        tint = AppColors.Bad,
                                    )
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { confirmDeleteAll = true }) {
                        Text("Delete all saved videos", color = AppColors.Bad)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )

    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text("Delete all saved videos?") },
            text = {
                Text(
                    "Delete all ${files.size} saved " +
                        "${if (files.size == 1) "video" else "videos"} " +
                        "(${formatVideoSize(totalBytes)})? Your form history scores will be kept.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteAll = false
                        val deletedPaths = files.map { it.absolutePath }
                        scope.launch {
                            videoLibrary.deleteAllVideos()
                            deletedPaths.forEach { throwSessionRepository?.clearVideoPath(it) }
                            val activePath = workbench.formVideoPath
                            if (activePath != null && !File(activePath).isFile) {
                                workbench.clearFormSession()
                            }
                            reloadFiles()
                            onChanged()
                            onDismiss()
                        }
                    },
                ) {
                    Text("Delete all", color = AppColors.Bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteAll = false }) { Text("Cancel") }
            },
        )
    }
}
