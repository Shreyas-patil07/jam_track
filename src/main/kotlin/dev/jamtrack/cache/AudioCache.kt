package dev.jamtrack.cache

import dev.jamtrack.model.CachedAudio
import dev.jamtrack.model.MusicTrack
import dev.jamtrack.model.ResolvedAudio
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap

/**
 * Bounded, temporary cache for resolved audio files.
 *
 * Partial downloads are registered while active and are never removed by cleanup.
 * Completed entries are re-hashed on lookup before they are returned to callers.
 */
class AudioCache(
    private val directory: File,
    private val maxBytes: Long = 200L * 1024 * 1024,
    private val maxAgeMillis: Long = 6L * 60 * 60 * 1000,
) {
    private val activePartialFiles = ConcurrentHashMap.newKeySet<String>()

    init {
        require(maxBytes > 0) { "Cache size limit must be positive." }
        require(maxAgeMillis > 0) { "Cache age limit must be positive." }
    }

    @Synchronized
    internal fun find(resolved: ResolvedAudio, now: Long = System.currentTimeMillis()): CachedAudio? {
        val audioFile = audioFile(resolved.track)
        val metadataFile = metadataFile(resolved.track)
        if (!audioFile.isFile || !metadataFile.isFile) {
            if (audioFile.exists() && !metadataFile.exists()) audioFile.delete()
            return null
        }

        val properties = Properties()
        try {
            FileInputStream(metadataFile).use { properties.load(it) }
        } catch (_: Exception) {
            invalidate(audioFile, metadataFile)
            return null
        }

        val cachedAt = properties.getProperty("cachedAtEpochMs")?.toLongOrNull()
        val recordedExpiry = properties.getProperty("expiresAtEpochMs")?.toLongOrNull()
        val recordedSize = properties.getProperty("sizeBytes")?.toLongOrNull()
        val expectedHash = properties.getProperty("sha256")
        val contentType = properties.getProperty("contentType")
        val fileName = properties.getProperty("fileName")
        val providerId = properties.getProperty("providerId")
        val trackId = properties.getProperty("trackId")
        val actualSize = audioFile.length()

        if (cachedAt == null || recordedExpiry == null || recordedSize == null ||
            expectedHash.isNullOrBlank() || contentType.isNullOrBlank() || fileName.isNullOrBlank() ||
            providerId != resolved.track.providerId || trackId != resolved.track.id ||
            actualSize !in 1..maxBytes || actualSize != recordedSize
        ) {
            invalidate(audioFile, metadataFile)
            return null
        }

        val allowedAge = minOf(maxAgeMillis, resolved.rights.maxCacheAgeMillis)
        val policyExpiry = safeAdd(cachedAt, allowedAge)
        val effectiveExpiry = minOf(recordedExpiry, policyExpiry)
        if (effectiveExpiry <= now) {
            invalidate(audioFile, metadataFile)
            return null
        }

        val actualHash = try {
            sha256(audioFile)
        } catch (_: Exception) {
            invalidate(audioFile, metadataFile)
            return null
        }
        if (!actualHash.equals(expectedHash, ignoreCase = true)) {
            invalidate(audioFile, metadataFile)
            return null
        }

        // Last-modified time is the LRU access marker; expiry is stored separately.
        audioFile.setLastModified(now)
        return CachedAudio(
            track = resolved.track,
            file = audioFile,
            fileName = fileName,
            sizeBytes = actualSize,
            sha256 = actualHash,
            expiresAtEpochMs = effectiveExpiry,
            contentType = contentType,
            rights = resolved.rights,
        )
    }

    @Synchronized
    internal fun createPartialFile(track: MusicTrack): File {
        ensureDirectory()
        val partial = File(directory, "${cacheKey(track)}.part")
        if (!activePartialFiles.add(partial.absolutePath)) {
            throw IllegalStateException("A cache download for this track is already active.")
        }
        if (partial.exists() && !partial.delete()) {
            activePartialFiles.remove(partial.absolutePath)
            throw IllegalStateException("Could not clear an incomplete cache file.")
        }
        return partial
    }

    /**
     * Releases a registered partial file after success, failure, or cancellation.
     * Cleanup may remove unregistered partial files only after the orphan grace period.
     */
    @Synchronized
    internal fun discardPartialFile(partialFile: File) {
        activePartialFiles.remove(partialFile.absolutePath)
        if (partialFile.exists() && !partialFile.delete()) {
            // A later cleanup pass can remove this orphan after the grace period.
        }
    }

    @Synchronized
    internal fun store(
        resolved: ResolvedAudio,
        partialFile: File,
        sizeBytes: Long,
        sha256: String,
        contentType: String,
        now: Long = System.currentTimeMillis(),
    ): CachedAudio {
        require(activePartialFiles.contains(partialFile.absolutePath)) {
            "The partial file is not registered as an active Jam Track download."
        }
        require(sizeBytes in 1..maxBytes) { "Track exceeds the configured cache size limit." }
        require(partialFile.isFile && partialFile.length() == sizeBytes) {
            "Downloaded file size changed before it could be cached."
        }
        require(sha256.matches(Regex("[a-fA-F0-9]{64}"))) { "A valid SHA-256 digest is required." }
        require(contentType.startsWith("audio/") || contentType == "application/octet-stream") {
            "Only audio content can be stored in the cache."
        }

        val actualHash = sha256(partialFile)
        require(actualHash.equals(sha256, ignoreCase = true)) {
            "Downloaded file integrity check failed before caching."
        }

        val ttl = minOf(maxAgeMillis, resolved.rights.maxCacheAgeMillis)
        val expiresAt = minOf(
            safeAdd(now, ttl),
            resolved.urlExpiresAtEpochMs ?: Long.MAX_VALUE,
        )
        require(expiresAt > now) { "The audio URL or cache permission has expired." }
        ensureDirectory()

        val target = audioFile(resolved.track)
        val metadata = metadataFile(resolved.track)
        val metadataTemp = File(directory, "${cacheKey(resolved.track)}.meta.part")
        val safeName = safeFileName(resolved.fileName)

        try {
            moveAtomically(partialFile, target)

            val properties = Properties().apply {
                setProperty("cachedAtEpochMs", now.toString())
                setProperty("expiresAtEpochMs", expiresAt.toString())
                setProperty("sizeBytes", sizeBytes.toString())
                setProperty("sha256", actualHash)
                setProperty("contentType", contentType)
                setProperty("fileName", safeName)
                setProperty("providerId", resolved.track.providerId)
                setProperty("trackId", resolved.track.id)
            }
            FileOutputStream(metadataTemp).use { output ->
                properties.store(output, "Jam Track temporary cache metadata")
                output.fd.sync()
            }
            moveAtomically(metadataTemp, metadata)
            target.setLastModified(now)

            cleanup(now)
            return CachedAudio(
                track = resolved.track,
                file = target,
                fileName = safeName,
                sizeBytes = sizeBytes,
                sha256 = actualHash,
                expiresAtEpochMs = expiresAt,
                contentType = contentType,
                rights = resolved.rights,
            )
        } catch (error: Throwable) {
            target.delete()
            metadata.delete()
            metadataTemp.delete()
            throw error
        } finally {
            activePartialFiles.remove(partialFile.absolutePath)
            partialFile.delete()
            metadataTemp.delete()
        }
    }

    /**
     * Removes expired/corrupt metadata pairs and evicts least-recently-used completed
     * entries when the cache exceeds its byte budget. Live partial downloads are skipped.
     */
    @Synchronized
    fun cleanup(now: Long = System.currentTimeMillis()) {
        if (!directory.isDirectory) return

        val audioFiles = directory.listFiles { file ->
            file.isFile && file.extension == "audio"
        }?.toList().orEmpty()

        audioFiles.forEach { file ->
            val metadata = File(directory, file.nameWithoutExtension + ".properties")
            val properties = Properties()
            val expiry = runCatching {
                FileInputStream(metadata).use { properties.load(it) }
                properties.getProperty("expiresAtEpochMs")?.toLongOrNull()
            }.getOrNull()

            if (!metadata.isFile || expiry == null || expiry <= now) {
                invalidate(file, metadata)
            }
        }

        // Remove orphan metadata left by a crash after the audio file disappeared.
        directory.listFiles { file ->
            file.isFile && file.extension == "properties"
        }?.forEach { metadata ->
            val audio = File(directory, metadata.nameWithoutExtension + ".audio")
            if (!audio.isFile) metadata.delete()
        }

        val remaining = directory.listFiles { file ->
            file.isFile && file.extension == "audio"
        }?.sortedBy { it.lastModified() }.orEmpty()

        var totalBytes = remaining.sumOf { it.length() }
        for (file in remaining) {
            if (totalBytes <= maxBytes) break
            val size = file.length()
            val metadata = File(directory, file.nameWithoutExtension + ".properties")
            if (file.delete()) {
                metadata.delete()
                totalBytes -= size
            }
        }

        // Never remove a live .part file. Only clear abandoned temporary files after 24h.
        val orphanCutoff = now - ORPHAN_FILE_GRACE_MILLIS
        directory.listFiles { file ->
            file.isFile && (file.extension == "part" || file.name.endsWith(".meta.part"))
        }?.forEach { file ->
            if (file.absolutePath !in activePartialFiles && file.lastModified() <= orphanCutoff) {
                file.delete()
            }
        }
    }

    private fun invalidate(audioFile: File, metadataFile: File) {
        audioFile.delete()
        metadataFile.delete()
    }

    private fun safeFileName(name: String): String {
        val leaf = name.substringAfterLast('/').substringAfterLast('\\')
        return leaf.replace(Regex("[^A-Za-z0-9._ -]"), "_")
            .trim('.', ' ')
            .take(120)
            .ifBlank { "audio-track.audio" }
    }

    private fun ensureDirectory() {
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Could not create Jam Track cache directory.")
        }
        if (!directory.isDirectory) throw IllegalStateException("Jam Track cache path is not a directory.")
    }

    private fun audioFile(track: MusicTrack) = File(directory, "${cacheKey(track)}.audio")
    private fun metadataFile(track: MusicTrack) = File(directory, "${cacheKey(track)}.properties")

    private fun cacheKey(track: MusicTrack): String =
        sha256("${track.providerId}:${track.id}".toByteArray(Charsets.UTF_8))

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun sha256(file: File): String =
        FileInputStream(file).use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun safeAdd(left: Long, right: Long): Long =
        if (right > 0 && left > Long.MAX_VALUE - right) Long.MAX_VALUE else left + right

    companion object {
        private const val COPY_BUFFER_BYTES = 64 * 1024
        private const val ORPHAN_FILE_GRACE_MILLIS = 24L * 60 * 60 * 1000
    }
}
