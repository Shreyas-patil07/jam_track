package dev.jamtrack.model

import java.io.File

data class MusicTrack(
    val id: String,
    val providerId: String,
    val title: String,
    val artist: String,
    val sourcePageUrl: String,
    val album: String? = null,
    val durationMs: Long? = null,
    val artworkUrl: String? = null,
    val rights: AudioRights? = null,
    val suggestedFileName: String? = null,
)

data class AudioRights(
    val downloadAllowed: Boolean,
    val sessionRelayAllowed: Boolean,
    val temporaryCacheAllowed: Boolean,
    val maxCacheAgeMillis: Long,
    val attributionRequired: Boolean = false,
    val attributionText: String? = null,
    val licenseName: String? = null,
    val licenseUrl: String? = null,
) {
    fun validateForSessionTransfer() {
        require(downloadAllowed) { "The provider does not allow downloading this track." }
        require(sessionRelayAllowed) { "The provider does not allow sharing this track with a session." }
        require(temporaryCacheAllowed) { "The provider does not allow temporary audio caching." }
        require(maxCacheAgeMillis > 0) { "The provider did not specify a valid cache lifetime." }
        require(!attributionRequired || !attributionText.isNullOrBlank()) {
            "Required creator/provider attribution is missing."
        }
    }
}

data class ResolvedAudio(
    val track: MusicTrack,
    val downloadUrl: String,
    val fileName: String,
    val contentTypeHint: String? = null,
    val rights: AudioRights,
    val urlExpiresAtEpochMs: Long? = null,
)

data class CachedAudio(
    val track: MusicTrack,
    val file: File,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val expiresAtEpochMs: Long,
    val contentType: String,
    val rights: AudioRights,
)
