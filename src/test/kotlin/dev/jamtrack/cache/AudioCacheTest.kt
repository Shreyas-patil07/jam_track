package dev.jamtrack.cache

import dev.jamtrack.model.AudioRights
import dev.jamtrack.model.MusicTrack
import dev.jamtrack.model.ResolvedAudio
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class AudioCacheTest {
    @TempDir
    lateinit var tempDir: File

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun resolved(trackId: String = "track-1"): ResolvedAudio {
        val rights = AudioRights(true, true, true, 60_000)
        val track = MusicTrack(trackId, "test", "Title", "Artist", "https://example.test/track")
        return ResolvedAudio(track, "https://example.test/audio.mp3", "audio.mp3", rights = rights)
    }

    @Test
    fun storesAndFindsTrackUntilItsCacheLifetimeExpires() {
        val cache = AudioCache(tempDir, maxBytes = 1024, maxAgeMillis = 60_000)
        val resolved = resolved()
        val bytes = byteArrayOf(1, 2, 3, 4)
        val partial = cache.createPartialFile(resolved.track)
        partial.writeBytes(bytes)

        val stored = cache.store(resolved, partial, bytes.size.toLong(), digest(bytes), "audio/mpeg", now = 1_000)

        assertEquals(bytes.size.toLong(), stored.sizeBytes)
        assertEquals("audio.mp3", stored.fileName)
        assertNotNull(cache.find(resolved, now = 2_000))
        assertNull(cache.find(resolved, now = stored.expiresAtEpochMs + 1))
        assertFalse(stored.file.exists())
    }

    @Test
    fun invalidatesCachedFileWhenItsContentsNoLongerMatchSha256() {
        val cache = AudioCache(tempDir, maxBytes = 1024, maxAgeMillis = 60_000)
        val resolved = resolved()
        val original = "original-audio".toByteArray()
        val partial = cache.createPartialFile(resolved.track)
        partial.writeBytes(original)
        val stored = cache.store(
            resolved,
            partial,
            original.size.toLong(),
            digest(original),
            "audio/mpeg",
        )

        stored.file.writeBytes("corrupted-audio".toByteArray())

        assertNull(cache.find(resolved))
        assertFalse(stored.file.exists())
    }

    @Test
    fun refusesToCommitPartialFileWhenProvidedDigestIsWrong() {
        val cache = AudioCache(tempDir)
        val resolved = resolved()
        val bytes = "valid-audio".toByteArray()
        val partial = cache.createPartialFile(resolved.track)
        partial.writeBytes(bytes)

        try {
            kotlin.test.assertFailsWith<IllegalArgumentException> {
                cache.store(resolved, partial, bytes.size.toLong(), "0".repeat(64), "audio/mpeg")
            }
        } finally {
            cache.discardPartialFile(partial)
        }
    }

    @Test
    fun cleanupDoesNotDeleteAnActivePartialDownload() {
        val cache = AudioCache(tempDir)
        val partial = cache.createPartialFile(resolved().track)
        partial.writeBytes(byteArrayOf(1, 2, 3))
        partial.setLastModified(System.currentTimeMillis() - 48L * 60 * 60 * 1000)

        cache.cleanup()

        assertTrue(partial.exists())
        cache.discardPartialFile(partial)
        assertFalse(partial.exists())
    }

    @Test
    fun cleanupRemovesOldOrphanPartialFilesButKeepsRecentOnes() {
        val cache = AudioCache(tempDir)
        val oldPartial = File(tempDir, "old.part").apply {
            writeBytes(byteArrayOf(1))
            setLastModified(System.currentTimeMillis() - 48L * 60 * 60 * 1000)
        }
        val recentPartial = File(tempDir, "recent.part").apply {
            writeBytes(byteArrayOf(2))
        }

        cache.cleanup()

        assertFalse(oldPartial.exists())
        assertTrue(recentPartial.exists())
    }
}
