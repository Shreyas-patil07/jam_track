package dev.jamtrack.cache

import dev.jamtrack.model.CachedAudio
import dev.jamtrack.model.MusicTrack
import dev.jamtrack.model.ResolvedAudio
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

class AudioCache(
    private val directory: File,
    private val maxBytes: Long = 200L * 1024 * 1024,
    private val maxAgeMillis: Long = 6L * 60 * 60 * 1000,
) {
    init {
        require(maxBytes > 0) { "Cache size limit must be positive." }
        require(maxAgeMillis > 0) { "Cache age limit must be positive." }
    }

    @Synchronized
    internal fun find(resolved: ResolvedAudio, now: Long = System.currentTimeMillis()): CachedAudio? {
        val audioFile = audioFile(resolved.track)
        val metadataFile = metadataFile(resolved.track)
        if (!audioFile.isFile || !metadataFile.isFile) return null

        val properties = Properties()
        try {
            FileInputStream(metadataFile).use { properties.load(it) }
        } catch (_: Exception) {
            audioFile.delete()
            metadataFile.delete()
            return null
        }

        val expiresAt = properties.getProperty("expiresAtEpochMs")?.toLongOrNull()
        val sha256 = properties.getProperty("sha256")
        val contentType = properties.getProperty("contentType")
        val fileName = properties.getProperty("fileName")
        val size = audioFile.length()
        if (expiresAt == null || expiresAt <= now || sha256.isNullOrBlank() ||
            contentType.isNullOrBlank() || fileName.isNullOrBlank() || size !in 1..maxBytes
        ) {
            audioFile.delete()
            metadataFile.delete()
            return null
        }

        audioFile.setLastModified(now)
        return CachedAudio(
            track = resolved.track,
            file = audioFile,
            fileName = fileName,
            sizeBytes = size,
            sha256 = sha256,
            expiresAtEpochMs = expiresAt,
            contentType = contentType,
            rights = resolved.rights,
        )
    }

    internal fun createPartialFile(track: MusicTrack): File {
        ensureDirectory()
        return File(directory, "${cacheKey(track)}.part").apply {
            if (exists() && !delete()) throw IllegalStateException("Could not clear an incomplete cache file.")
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
        require(sizeBytes in 1..maxBytes) { "Track exceeds the configured cache size limit." }
        val ttl = minOf(maxAgeMillis, resolved.rights.maxCacheAgeMillis)
        val expiresAt = minOf(now + ttl, resolved.urlExpiresAtEpochMs ?: Long.MAX_VALUE)
        require(expiresAt > now) { "The audio URL or cache permission has expired." }
        ensureDirectory()

        val target = audioFile(resolved.track)
        val metadata = metadataFile(resolved.track)
        val safeName = safeFileName(resolved.fileName)
        moveAtomically(partialFile, target)

        val properties = Properties().apply {
            setProperty("expiresAtEpochMs", expiresAt.toString())
            setProperty("sha256", sha256)
            setProperty("contentType", contentType)
            setProperty("fileName", safeName)
        }
        val metadataTemp = File(directory, "${cacheKey(resolved.track)}.meta.part")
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
            sha256 = sha256,
            expiresAtEpochMs = expiresAt,
            contentType = contentType,
            rights = resolved.rights,
        )
    }

    @Synchronized
    fun cleanup(now: Long = System.currentTimeMillis()) {
        if (!directory.isDirectory) return
        val audioFiles = directory.listFiles { file -> file.isFile && file.extension == "audio" }
            ?.toList().orEmpty()

        audioFiles.forEach { file ->
            val metadata = File(directory, file.nameWithoutExtension + ".properties")
            val properties = Properties()
            val expiry = runCatching {
                FileInputStream(metadata).use { properties.load(it) }
                properties.getProperty("expiresAtEpochMs")?.toLongOrNull()
            }.getOrNull()
            if (!metadata.isFile || expiry == null || expiry <= now) {
                file.delete()
                metadata.delete()
            }
        }

        val remaining = directory.listFiles { file -> file.isFile && file.extension == "audio" }
            ?.sortedBy { it.lastModified() }.orEmpty()
        var total = remaining.sumOf { it.length() }
        for (file in remaining) {
            if (total <= maxBytes) break
            val size = file.length()
            val metadata = File(directory, file.nameWithoutExtension + ".properties")
            if (file.delete()) {
                metadata.delete()
                total -= size
            }
        }

        directory.listFiles { file -> file.isFile && (file.extension == "part" || file.name.endsWith(".meta.part")) }
            ?.forEach { it.delete() }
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
        sha256("${track.providerId}:${track.id}")

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun sha256(value: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
