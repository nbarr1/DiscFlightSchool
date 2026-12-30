package com.discflightschool.app.data

import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.model.FlightTrackPoint
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowSessionDetail
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Pure-JVM verification of gzipped per-throw detail file storage, sanitization, and resilience. */
class GzipFileThrowDetailStoreTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private fun sampleDetail(id: String, frameCount: Int = 20): ThrowSessionDetail = ThrowSessionDetail(
        id = id,
        phaseFrameIndices = mapOf("reach_back" to 2, "power_pocket" to 9, "release" to 14),
        formFrames = (0 until frameCount).map { i ->
            FormFrame(
                timestampMs = i * 50L,
                angles = mapOf("rightElbowAngle" to 85.0 + i, "spineAngle" to 88.0),
                keyPoints = mapOf(
                    "right_shoulder" to Vec2(0.45, 0.35),
                    "right_elbow" to Vec2(0.50, 0.45),
                    "right_wrist" to Vec2(0.58, 0.42),
                ),
                landmarkConf = mapOf("right_elbow" to 0.94),
            )
        },
        flightPoints = (0 until 15).map { i ->
            FlightTrackPoint(
                timestampMs = 700L + i * 33L,
                x = 0.5 + i * 0.02,
                y = 0.5 - i * 0.015,
                confidence = 0.9,
                interpolated = i % 3 == 0,
            )
        },
        notes = "Calm morning field work",
    )

    @Test
    fun `save and load round-trip gzipped JSON atomically and compress payload`() {
        val dir = File(tempFolder.root, "throws")
        val store = GzipFileThrowDetailStore(dir)
        val detail = sampleDetail("throw-abc-123")

        store.save(detail)

        val gzFile = File(dir, "throw-abc-123.json.gz")
        assertTrue(gzFile.isFile)
        assertFalse(File(dir, "throw-abc-123.json.gz.tmp").exists())

        // Verify GZIP magic header (0x1f 0x8b) and compression ratio
        val rawBytes = gzFile.readBytes()
        assertEquals(0x1f.toByte(), rawBytes[0])
        assertEquals(0x8b.toByte(), rawBytes[1])
        val uncompressedSize = detail.toJson().toString().toByteArray().size
        assertTrue("Expected gzip (${rawBytes.size}) < raw ($uncompressedSize)", rawBytes.size < uncompressedSize)

        val loaded = store.load("throw-abc-123")
        assertEquals(detail, loaded)

        // Overwrite existing file cleanly
        val updated = detail.copy(notes = "Updated after pose correction")
        store.save(updated)
        assertEquals(updated, store.load("throw-abc-123"))
    }

    @Test
    fun `sanitizes unsafe IDs, ignores corrupt gzip files, and isolates delete and clearAll`() {
        val dir = File(tempFolder.root, "throws")
        val store = GzipFileThrowDetailStore(dir)

        // Reject blank and dot-only IDs
        assertNull(GzipFileThrowDetailStore.sanitizeId(""))
        assertNull(GzipFileThrowDetailStore.sanitizeId("   "))
        assertNull(GzipFileThrowDetailStore.sanitizeId("..."))
        assertNull(GzipFileThrowDetailStore.sanitizeId("///"))

        // Path-traversal characters are flattened inside directory
        val traversalId = "../escape/throw-1"
        store.save(sampleDetail(traversalId, frameCount = 2))
        assertNotNull(store.load(traversalId))
        val createdFiles = dir.listFiles().orEmpty()
        assertEquals(1, createdFiles.size)
        assertEquals(dir.canonicalPath, createdFiles.first().parentFile?.canonicalPath)

        // Corrupt gzip file returns null without throwing
        File(dir, "corrupt-1.json.gz").writeText("not gzip bytes")
        assertNull(store.load("corrupt-1"))

        // Unrelated file is preserved by clearAll
        val unrelated = File(dir, "README.txt").apply { writeText("keep me") }
        store.save(sampleDetail("keep-then-delete", frameCount = 2))
        store.delete("keep-then-delete")
        assertNull(store.load("keep-then-delete"))

        store.clearAll()
        assertNull(store.load(traversalId))
        assertTrue(unrelated.isFile)
    }
}
