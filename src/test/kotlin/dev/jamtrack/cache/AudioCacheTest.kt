package dev.jamtrack.cache

import dev.jamtrack.model.AudioRights
import dev.jamtrack.model.MusicTrack
import dev.jamtrack.model.ResolvedAudio
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.io.TempDir

class AudioCacheTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun storesAndFindsTrackUntilItsCacheLifetimeExpires() {
        val cache = AudioCache(tempDir, maxBytes = 1024, maxAgeMillis = 60_000)
        val rights = AudioRights(true, true, true, 60_000)
        val track = MusicTrack("track-1", "test", "Title", "Artist", "https://example.test/track")
        val resolved = ResolvedAudio(track, "https://example.test/audio.mp3", "audio.mp3", rights = rights)
        val partial = cache.createPartialFile(track)
        partial.writeBytes(byteArrayOf(1, 2, 3, 4))

        val stored = cache.store(resolved, partial, 4, "deadbeef", "audio/mpeg", now = 1_000)

        assertEquals(4L, stored.sizeBytes)
        assertNotNull(cache.find(resolved, now = 2_000))
        assertNull(cache.find(resolved, now = stored.expiresAtEpochMs + 1))
    }
}
