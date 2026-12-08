package dev.jamtrack.provider

import dev.jamtrack.model.MusicTrack
import dev.jamtrack.model.ResolvedAudio

interface MusicProvider {
    /** Stable lowercase provider identifier, for example "jamendo" or "direct-url". */
    val id: String
    suspend fun search(query: String, limit: Int = 20): List<MusicTrack>
    /** Resolve a catalogue result to an audio URL and explicit usage permissions. */
    suspend fun resolve(track: MusicTrack): ResolvedAudio
}

data class ProviderFailure(val providerId: String, val message: String)
data class MusicSearchResponse(val tracks: List<MusicTrack>, val failures: List<ProviderFailure>)
