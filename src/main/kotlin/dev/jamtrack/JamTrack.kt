package dev.jamtrack

import dev.jamtrack.cache.AudioDownloadManager
import dev.jamtrack.model.CachedAudio
import dev.jamtrack.model.MusicTrack
import dev.jamtrack.provider.MusicSearchResponse
import dev.jamtrack.provider.ProviderRegistry

class JamTrack(
    private val providers: ProviderRegistry,
    private val downloader: AudioDownloadManager,
) {
    suspend fun search(query: String, limitPerProvider: Int = 20): MusicSearchResponse =
        providers.search(query, limitPerProvider)

    /** Resolve and prepare a track for an explicitly permitted session transfer. */
    suspend fun prepareForSession(track: MusicTrack): CachedAudio =
        downloader.download(providers.resolve(track))
}
