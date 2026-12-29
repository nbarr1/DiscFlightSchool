package com.discflightschool.app.data

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Pure-JVM verification of VideoLibrary lazy directory, storage stats, path-traversal guard, and space checks. */
class VideoLibraryTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun `constructing VideoLibrary does not create videos directory on disk`() = runTest {
        val videosDir = File(tempFolder.root, "videos")
        val library = VideoLibrary(videosDir)

        assertFalse("Constructor must not run mkdirs()", videosDir.exists())
        assertTrue(library.storedVideos().isEmpty())
        assertEquals(0 to 0L, library.storedVideoCountAndBytes())
    }

    @Test
    fun `isValidVideoFile checks supported extensions case-insensitively`() {
        val library = VideoLibrary(File(tempFolder.root, "videos"))
        assertTrue(library.isValidVideoFile("throw.mp4"))
        assertTrue(library.isValidVideoFile("CLIP.MOV"))
        assertTrue(library.isValidVideoFile("/path/to/video.Avi"))
        assertTrue(library.isValidVideoFile("clip.mkv"))
        assertTrue(library.isValidVideoFile("clip.M4V"))

        assertFalse(library.isValidVideoFile("notes.txt"))
        assertFalse(library.isValidVideoFile("frame.jpg"))
        assertFalse(library.isValidVideoFile("no_extension"))
    }

    @Test
    fun `storedVideos and storedVideoCountAndBytes filter valid files newest-first and sum sizes`() = runTest {
        val videosDir = File(tempFolder.root, "videos").apply { mkdirs() }
        val older = File(videosDir, "older.mp4").apply {
            writeBytes(ByteArray(1_000))
            setLastModified(1_000_000L)
        }
        val newer = File(videosDir, "newer.MOV").apply {
            writeBytes(ByteArray(2_500))
            setLastModified(2_000_000L)
        }
        // Ignored non-video file & subdirectory
        File(videosDir, "ignore.txt").writeText("not a video")
        File(videosDir, "nested.mp4").mkdir()

        val library = VideoLibrary(videosDir)
        val listed = library.storedVideos()
        assertEquals(listOf(newer.name, older.name), listed.map { it.name })
        assertEquals(2 to 3_500L, library.storedVideoCountAndBytes())
    }

    @Test
    fun `deleteVideo deletes clips inside videosDir, clears currentVideoPath, and blocks path traversal`() {
        val videosDir = File(tempFolder.root, "videos").apply { mkdirs() }
        val siblingEvilDir = File(tempFolder.root, "videos_evil").apply { mkdirs() }

        val insideClip = File(videosDir, "inside.mp4").apply { writeBytes(ByteArray(128)) }
        val outsideClip = File(tempFolder.root, "outside.mp4").apply { writeBytes(ByteArray(128)) }
        val siblingEvilClip = File(siblingEvilDir, "evil.mp4").apply { writeBytes(ByteArray(128)) }
        val escapingSymlink = File(videosDir, "escape_link.mp4")
        Files.createSymbolicLink(escapingSymlink.toPath(), outsideClip.toPath())

        val library = VideoLibrary(videosDir)
        library.setCurrentVideo(insideClip.absolutePath)
        assertEquals(insideClip.absolutePath, library.currentVideoPath.value)

        // Valid deletion succeeds and clears currentVideoPath
        assertTrue(library.deleteVideo(insideClip.absolutePath))
        assertFalse(insideClip.exists())
        assertNull(library.currentVideoPath.value)

        // Missing file returns false
        assertFalse(library.deleteVideo(File(videosDir, "missing.mp4").absolutePath))

        // Path traversal via .. rejected
        val traversalPath = File(videosDir, "../outside.mp4").path
        assertFalse(library.deleteVideo(traversalPath))
        assertTrue(outsideClip.exists())

        // Sibling directory prefix collision (videos_evil/ vs videos/) rejected
        assertFalse(library.deleteVideo(siblingEvilClip.absolutePath))
        assertTrue(siblingEvilClip.exists())

        // Symlink inside videosDir pointing outside rejected
        assertFalse(library.deleteVideo(escapingSymlink.absolutePath))
        assertTrue(outsideClip.exists())
        assertTrue(Files.isSymbolicLink(escapingSymlink.toPath()))

        // Deleting videosDir itself rejected
        assertFalse(library.deleteVideo(videosDir.absolutePath))
        assertTrue(videosDir.isDirectory)
    }

    @Test
    fun `deleteAllVideos removes all stored clips and clears matching currentVideoPath`() = runTest {
        val videosDir = File(tempFolder.root, "videos").apply { mkdirs() }
        val clipA = File(videosDir, "a.mp4").apply { writeBytes(ByteArray(100)) }
        val clipB = File(videosDir, "b.mov").apply { writeBytes(ByteArray(200)) }
        val nonVideo = File(videosDir, "readme.txt").apply { writeText("keep") }

        val library = VideoLibrary(videosDir)
        library.setCurrentVideo(clipA.absolutePath)

        val deletedCount = library.deleteAllVideos()
        assertEquals(2, deletedCount)
        assertFalse(clipA.exists())
        assertFalse(clipB.exists())
        assertTrue(nonVideo.exists())
        assertNull(library.currentVideoPath.value)
        assertEquals(0 to 0L, library.storedVideoCountAndBytes())

        library.setCurrentVideo("/some/path.mp4")
        library.clearCurrentVideo()
        assertNull(library.currentVideoPath.value)
    }

    @Test
    fun `hasEnoughSpaceForImport enforces known-size buffer and unknown-size minimum`() {
        val mb = 1024L * 1024L
        // Known size: requires size + 16 MiB
        assertTrue(VideoLibrary.hasEnoughSpaceForImport(usableBytes = 26 * mb, estimatedSizeBytes = 10 * mb))
        assertFalse(VideoLibrary.hasEnoughSpaceForImport(usableBytes = 25 * mb, estimatedSizeBytes = 10 * mb))

        // Unknown / non-positive size: requires 50 MiB minimum
        assertTrue(VideoLibrary.hasEnoughSpaceForImport(usableBytes = 50 * mb, estimatedSizeBytes = null))
        assertFalse(VideoLibrary.hasEnoughSpaceForImport(usableBytes = 49 * mb, estimatedSizeBytes = null))
        assertFalse(VideoLibrary.hasEnoughSpaceForImport(usableBytes = 49 * mb, estimatedSizeBytes = 0L))
    }
}
