package com.discflightschool.app.data

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.os.storage.StorageManager
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * The videos the app is working with.
 *
 * A picked clip is copied into app storage before anything else touches it. The
 * pipeline seeks the same file hundreds of times during detection, and a
 * content URI handed over by a picker can have its permission revoked the
 * moment the process restarts — mid-analysis, that reads as a corrupt video
 * rather than as a lost permission.
 */
class VideoLibrary private constructor(
    private val context: Context?,
    private val videosDirProvider: () -> File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(context: Context) : this(
        context = context.applicationContext,
        videosDirProvider = { File(context.applicationContext.filesDir, "videos") },
    )

    /** Pure-JVM constructor for unit tests using a real temporary directory. */
    internal constructor(
        videosDirectory: File,
        io: CoroutineDispatcher = Dispatchers.IO,
    ) : this(
        context = null,
        videosDirProvider = { videosDirectory },
        io = io,
    )

    private val videosDir: File by lazy { videosDirProvider() }

    private fun ensureVideosDir(): File = videosDir.apply { mkdirs() }

    private val _currentVideoPath = MutableStateFlow<String?>(null)
    val currentVideoPath: StateFlow<String?> = _currentVideoPath.asStateFlow()

    /** Copy [uri] into app storage and make it the current video. */
    suspend fun importVideo(uri: Uri): String? = withContext(io) {
        currentCoroutineContext().ensureActive()
        val appContext = context ?: return@withContext null
        val dir = ensureVideosDir()

        val sourceBytes = try {
            appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
                descriptor.length.takeIf { it > 0L }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

        if (!hasEnoughSpaceForImport(availableSpaceBytes(appContext, dir), sourceBytes)) {
            Log.w(TAG, "Insufficient storage to import selected video")
            return@withContext null
        }

        val destination = File(dir, "throw_${System.currentTimeMillis()}.mp4")
        val copied = try {
            currentCoroutineContext().ensureActive()
            val input = appContext.contentResolver.openInputStream(uri)
            if (input == null) {
                false
            } else {
                input.use { stream ->
                    destination.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = stream.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                }
                true
            }
        } catch (e: CancellationException) {
            destination.delete()
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not import the selected video", e)
            false
        }

        if (!copied || destination.length() == 0L) {
            destination.delete()
            return@withContext null
        }

        setCurrentVideo(destination.absolutePath)
        destination.absolutePath
    }

    /** A destination for a clip the camera is about to record. */
    fun newCaptureTarget(): Pair<File, Uri> {
        val appContext = checkNotNull(context) { "VideoLibrary requires an Android Context for capture" }
        val file = File(ensureVideosDir(), "capture_${System.currentTimeMillis()}.mp4")
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
        return file to uri
    }

    fun setCurrentVideo(path: String) {
        _currentVideoPath.value = path
    }

    fun clearCurrentVideo() {
        _currentVideoPath.value = null
    }

    /** Every clip in app storage, newest first. */
    fun storedVideos(): List<File> {
        val dir = videosDir
        if (!dir.isDirectory) return emptyList()
        return dir
            .listFiles { file -> file.isFile && isValidVideoFile(file.name) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    /** Count and total size in bytes of all stored video clips. */
    suspend fun storedVideoCountAndBytes(): Pair<Int, Long> = withContext(io) {
        val files = storedVideos()
        val totalBytes = files.sumOf { it.length().coerceAtLeast(0L) }
        files.size to totalBytes
    }

    /** Delete a stored clip strictly inside the app's video storage directory. */
    fun deleteVideo(path: String): Boolean = runCatching {
        val dir = videosDir
        val file = File(path)
        if (!file.isFile) return@runCatching false

        val baseCanonical = dir.canonicalFile.path
        val prefix = if (baseCanonical.endsWith(File.separator)) {
            baseCanonical
        } else {
            baseCanonical + File.separator
        }
        val targetCanonical = file.canonicalFile.path
        if (!targetCanonical.startsWith(prefix)) {
            Log.w(TAG, "Refused to delete file outside app video storage")
            return@runCatching false
        }

        val deleted = file.delete()
        if (deleted) {
            val current = _currentVideoPath.value
            if (current != null && (current == path || runCatching {
                    File(current).canonicalFile.path == targetCanonical
                }.getOrDefault(false))
            ) {
                _currentVideoPath.value = null
            }
        }
        deleted
    }.getOrDefault(false)

    /** Delete every stored video clip inside app storage and return the count removed. */
    suspend fun deleteAllVideos(): Int = withContext(io) {
        var deleted = 0
        for (file in storedVideos()) {
            if (deleteVideo(file.absolutePath)) {
                deleted++
            }
        }
        deleted
    }

    fun isValidVideoFile(path: String): Boolean =
        VIDEO_EXTENSIONS.any { path.lowercase(Locale.ROOT).endsWith(it) }

    private fun availableSpaceBytes(appContext: Context, dir: File): Long {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val storageManager = appContext.getSystemService(StorageManager::class.java)
                if (storageManager != null) {
                    val uuid = storageManager.getUuidForPath(dir)
                    return storageManager.getAllocatableBytes(uuid)
                }
            } catch (_: Exception) {
                // Fall back to StatFs when StorageManager is unavailable.
            }
        }
        return try {
            StatFs(dir.path).availableBytes
        } catch (_: Exception) {
            0L
        }
    }

    internal companion object {
        private const val TAG = "VideoLibrary"
        private val VIDEO_EXTENSIONS = listOf(".mp4", ".mov", ".avi", ".mkv", ".m4v")
        internal const val FREE_SPACE_BUFFER_BYTES = 16L * 1024 * 1024
        internal const val MIN_FREE_SPACE_BYTES = 50L * 1024 * 1024

        internal fun hasEnoughSpaceForImport(
            usableBytes: Long,
            estimatedSizeBytes: Long?,
        ): Boolean {
            val required = if (estimatedSizeBytes != null && estimatedSizeBytes > 0L) {
                estimatedSizeBytes + FREE_SPACE_BUFFER_BYTES
            } else {
                MIN_FREE_SPACE_BYTES
            }
            return usableBytes >= required
        }
    }
}
