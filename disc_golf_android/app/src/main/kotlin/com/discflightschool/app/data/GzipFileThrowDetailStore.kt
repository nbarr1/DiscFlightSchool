package com.discflightschool.app.data

import com.discflightschool.core.data.ThrowDetailStore
import com.discflightschool.core.model.ThrowSessionDetail
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * File-backed [ThrowDetailStore] storing each throw's heavy per-frame pose and
 * flight trajectory payload as an individual gzipped JSON file under
 * [directory] (`<safeId>.json.gz`).
 *
 * Gzip typically shrinks repetitive pose/trajectory JSON by ~80-85% while
 * keeping `SharedPreferences` completely free of per-frame arrays. Writes go
 * through a temporary file + rename so an interrupted write never corrupts an
 * existing session.
 */
class GzipFileThrowDetailStore(private val directory: File) : ThrowDetailStore {

    private val ioLock = Any()

    override fun save(detail: ThrowSessionDetail) {
        val target = fileFor(detail.id) ?: return
        synchronized(ioLock) {
            if (!directory.exists() && !directory.mkdirs()) return
            val tmp = File(directory, "${target.name}.tmp")
            val encoded = detail.toJson().toString().toByteArray(StandardCharsets.UTF_8)
            runCatching {
                GZIPOutputStream(FileOutputStream(tmp)).use { gzip ->
                    gzip.write(encoded)
                }
                if (!tmp.renameTo(target)) {
                    // Fallback on filesystems where rename over an existing file fails.
                    target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                }
            }.onFailure {
                tmp.delete()
            }
        }
    }

    override fun load(id: String): ThrowSessionDetail? {
        val target = fileFor(id) ?: return null
        return synchronized(ioLock) {
            if (!target.isFile) return@synchronized null
            runCatching {
                val raw = GZIPInputStream(FileInputStream(target)).use { gzip ->
                    readBoundedUtf8(gzip, MAX_DETAIL_BYTES)
                } ?: return@runCatching null
                ThrowSessionDetail.fromJson(json.parseToJsonElement(raw).jsonObject)
            }.getOrNull()
        }
    }

    override fun delete(id: String) {
        val target = fileFor(id) ?: return
        synchronized(ioLock) {
            target.delete()
            File(directory, "${target.name}.tmp").delete()
        }
    }

    override fun clearAll() {
        synchronized(ioLock) {
            directory.listFiles()?.forEach { file ->
                if (file.isFile && (file.name.endsWith(SUFFIX) || file.name.endsWith("$SUFFIX.tmp"))) {
                    file.delete()
                }
            }
        }
    }

    private fun fileFor(id: String): File? {
        val safe = sanitizeId(id) ?: return null
        return File(directory, "$safe$SUFFIX")
    }

    private fun readBoundedUtf8(input: GZIPInputStream, maxBytes: Int): String? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    companion object {
        private const val SUFFIX = ".json.gz"
        private const val MAX_DETAIL_BYTES = 16 * 1024 * 1024
        private val SAFE_CHARS = Regex("[^A-Za-z0-9._-]")
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        internal fun sanitizeId(id: String): String? {
            val cleaned = id.trim().replace(SAFE_CHARS, "_")
            if (cleaned.isEmpty() || cleaned.all { it == '.' || it == '_' }) return null
            return cleaned.take(120)
        }
    }
}
