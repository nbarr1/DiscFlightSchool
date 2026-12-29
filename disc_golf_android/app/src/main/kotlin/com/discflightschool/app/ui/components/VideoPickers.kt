package com.discflightschool.app.ui.components

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.discflightschool.app.LocalAppContainer
import java.io.File
import kotlinx.coroutines.launch

/**
 * Picking a clip from the device, or recording a new one.
 *
 * Both paths end the same way: the video is copied into app storage and the
 * caller is handed a plain file path. Everything downstream seeks the same file
 * hundreds of times, and a picker's content URI can lose its permission grant
 * between sessions.
 */
class VideoPickers internal constructor(
    private val onPick: () -> Unit,
    private val onRecord: () -> Unit,
    val isImporting: Boolean = false,
) {
    /** Open the system photo picker, filtered to video. */
    fun pickFromLibrary() = onPick()

    /** Open the camera to record a new clip. */
    fun recordVideo() = onRecord()
}

/**
 * Wires up both launchers.
 *
 * [onVideoReady] receives the path of the imported clip; [onFailed] receives a
 * message to show when a clip could not be brought in. Closing the picker
 * without choosing reports nothing; the camera can't tell a cancelled
 * recording from a failed one, so its message says what to check.
 */
@Composable
fun rememberVideoPickers(
    onVideoReady: (String) -> Unit,
    onFailed: (String) -> Unit,
): VideoPickers {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentOnVideoReady by rememberUpdatedState(onVideoReady)
    val currentOnFailed by rememberUpdatedState(onFailed)

    // Saved, not merely remembered: the camera is another app, and Android can
    // reclaim this process while it is in front. The result still arrives after
    // recreation, and without the path the recording would be reported as a
    // failure and left behind as an orphaned file.
    var captureTargetPath by rememberSaveable { mutableStateOf<String?>(null) }
    var isImporting by remember { mutableStateOf(false) }

    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        // Backing out of the picker is a choice, not a failure: nothing to say.
        if (uri == null || isImporting) return@rememberLauncherForActivityResult
        scope.launch {
            isImporting = true
            try {
                val path = container.videoLibrary.importVideo(uri)
                if (path != null) {
                    currentOnVideoReady(path)
                } else {
                    currentOnFailed("That video could not be opened. Try a different clip.")
                }
            } finally {
                isImporting = false
            }
        }
    }

    val captureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CaptureVideo(),
    ) { saved ->
        val file = captureTargetPath?.let(::File)
        captureTargetPath = null
        if (saved && file != null && file.length() > 0) {
            container.videoLibrary.setCurrentVideo(file.absolutePath)
            currentOnVideoReady(file.absolutePath)
        } else {
            file?.delete()
            currentOnFailed("No video was recorded. Record a throw and confirm it.")
        }
    }

    fun launchCapture() {
        var targetFile: File? = null
        try {
            val (file, uri) = container.videoLibrary.newCaptureTarget()
            targetFile = file
            captureTargetPath = file.absolutePath
            captureLauncher.launch(uri)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No camera app available to record video", e)
            captureTargetPath = null
            targetFile?.delete()
            currentOnFailed("No camera app was found on this device.")
        } catch (e: Exception) {
            Log.w(TAG, "Could not launch video capture", e)
            captureTargetPath = null
            targetFile?.delete()
            currentOnFailed("Could not open the camera to record a video.")
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) {
            currentOnFailed("Camera permission is needed to record a throw.")
            return@rememberLauncherForActivityResult
        }
        launchCapture()
    }

    return remember(pickLauncher, captureLauncher, cameraPermissionLauncher, isImporting) {
        VideoPickers(
            isImporting = isImporting,
            onPick = {
                if (isImporting) return@VideoPickers
                try {
                    pickLauncher.launch(
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.VideoOnly,
                        ),
                    )
                } catch (e: ActivityNotFoundException) {
                    Log.w(TAG, "No media picker available", e)
                    currentOnFailed("No media picker was found on this device.")
                } catch (e: Exception) {
                    Log.w(TAG, "Could not open the video picker", e)
                    currentOnFailed("Could not open the video picker.")
                }
            },
            onRecord = {
                if (isImporting) return@VideoPickers
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED

                if (granted) {
                    launchCapture()
                } else {
                    try {
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    } catch (e: ActivityNotFoundException) {
                        Log.w(TAG, "Could not request camera permission", e)
                        currentOnFailed("Could not request camera permission.")
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not request camera permission", e)
                        currentOnFailed("Could not request camera permission.")
                    }
                }
            },
        )
    }
}

private const val TAG = "VideoPickers"
