package dev.jamtrack.provider

import dev.jamtrack.model.AudioRights
import dev.jamtrack.model.MusicTrack
import dev.jamtrack.model.ResolvedAudio
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ProviderRegistryTest {
    private val rights = AudioRights(
        downloadAllowed = true,
        sessionRelayAllowed = true,
        temporaryCacheAllowed = true,
        maxCacheAgeMillis = 60_000,
    )

    @Test
    fun aggregatesProviderResultsAndKeepsFailuresIsolated() = runBlocking {
        val registry = ProviderRegistry()
        registry.register(FakeProvider("alpha", fail = false))
        registry.register(FakeProvider("beta", fail = true))

        val result = registry.search("  ambient  ")

        assertEquals(listOf("alpha"), result.tracks.map { it.providerId })
        assertEquals(listOf("beta"), result.failures.map { it.providerId })
    }

    @Test
    fun rejectsDuplicateProviderIds() {
        val registry = ProviderRegistry()
        registry.register(FakeProvider("alpha", fail = false))
        assertFailsWith<IllegalStateException> {
            registry.register(FakeProvider("alpha", fail = false))
        }
    }

    private inner class FakeProvider(
        override val id: String,
        private val fail: Boolean,
    ) : MusicProvider {
        override suspend fun search(query: String, limit: Int): List<MusicTrack> {
            check(!fail) { "simulated provider failure" }
            return listOf(
                MusicTrack(
                    id = "test-track",
                    providerId = id,
                    title = query,
                    artist = "Test Artist",
                    sourcePageUrl = "https://example.test/track",
                    rights = rights,
                ),
            ).take(limit)
        }

        override suspend fun resolve(track: MusicTrack): ResolvedAudio =
            ResolvedAudio(track, "https://example.test/audio.mp3", "audio.mp3", rights = rights)
    }
}
