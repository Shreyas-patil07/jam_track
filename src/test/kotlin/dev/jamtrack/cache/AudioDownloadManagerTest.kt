package dev.jamtrack.cache

import dev.jamtrack.model.AudioRights
import dev.jamtrack.model.MusicTrack
import dev.jamtrack.model.ResolvedAudio
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFailsWith
import java.io.File
import org.junit.jupiter.api.io.TempDir

class AudioDownloadManagerTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun refusesDownloadWhenSessionRelayIsNotAllowed() = runBlocking {
        val manager = AudioDownloadManager(AudioCache(tempDir))
        val rights = AudioRights(
            downloadAllowed = true,
            sessionRelayAllowed = false,
            temporaryCacheAllowed = true,
            maxCacheAgeMillis = 60_000,
        )
        val track = MusicTrack(
            id = "track-1",
            providerId = "test",
            title = "Test",
            artist = "Artist",
            sourcePageUrl = "https://example.test/track",
        )
        val resolved = ResolvedAudio(
            track = track,
            downloadUrl = "https://example.test/audio.mp3",
            fileName = "audio.mp3",
            rights = rights,
        )

        assertFailsWith<IllegalArgumentException> {
            manager.download(resolved)
        }
    }
}
