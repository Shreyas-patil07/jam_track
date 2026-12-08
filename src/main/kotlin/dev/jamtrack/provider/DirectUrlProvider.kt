package dev.jamtrack.provider

import dev.jamtrack.model.AudioRights
import dev.jamtrack.model.MusicTrack
import dev.jamtrack.model.ResolvedAudio
import java.net.URI
import java.security.MessageDigest

/**
 * Resolves a direct HTTPS audio URL supplied by the user or host application.
 * The caller must supply truthful rights for downloading, temporary caching, and session relay.
 */
class DirectUrlProvider : MusicProvider {
    override val id: String = "direct-url"
    override suspend fun search(query: String, limit: Int): List<MusicTrack> = emptyList()

    fun createTrack(
        audioUrl: String,
        title: String,
        artist: String,
        rights: AudioRights,
        fileName: String = "$title.audio",
        artworkUrl: String? = null,
        durationMs: Long? = null,
    ): MusicTrack {
        val uri = URI(audioUrl)
        require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()) {
            "Only direct HTTPS audio URLs are supported."
        }
        require(title.isNotBlank() && artist.isNotBlank()) { "Track title and artist are required." }
        rights.validateForSessionTransfer()
        return MusicTrack(
            id = sha256(audioUrl),
            providerId = id,
            title = title.trim(),
            artist = artist.trim(),
            sourcePageUrl = audioUrl,
            durationMs = durationMs,
            artworkUrl = artworkUrl,
            rights = rights,
            suggestedFileName = fileName,
        )
    }

    override suspend fun resolve(track: MusicTrack): ResolvedAudio {
        require(track.providerId == id) { "This track does not belong to Direct URL Provider." }
        val rights = track.rights
            ?: throw IllegalArgumentException("Direct URL tracks must include explicit usage rights.")
        rights.validateForSessionTransfer()
        return ResolvedAudio(
            track = track,
            downloadUrl = track.sourcePageUrl,
            fileName = track.suggestedFileName ?: "${track.title}.audio",
            rights = rights,
        )
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
