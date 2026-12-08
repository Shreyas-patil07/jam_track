package dev.jamtrack.provider

import dev.jamtrack.model.AudioRights
import dev.jamtrack.model.MusicTrack
import dev.jamtrack.model.ResolvedAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Internet Archive adapter for public audio items carrying an explicitly
 * redistributable Creative Commons licence.
 *
 * The adapter checks the licence metadata supplied by the uploader. It cannot
 * verify copyright ownership or whether that metadata is truthful.
 */
class InternetArchiveProvider(
    private val archiveBaseUrl: HttpUrl = "https://archive.org/".toHttpUrl(),
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build(),
    private val maxFileBytes: Long = 40L * 1024 * 1024,
) : MusicProvider {
    override val id: String = "internet-archive"

    private val json = Json { ignoreUnknownKeys = true }

    init {
        require(archiveBaseUrl.isHttps) { "Internet Archive requests must use HTTPS." }
        require(maxFileBytes > 0) { "Maximum file size must be positive." }
    }

    override suspend fun search(query: String, limit: Int): List<MusicTrack> = withContext(Dispatchers.IO) {
        val normalized = query.trim()
        require(normalized.length >= 2) { "Enter at least two characters to search." }
        require(limit in 1..100) { "Search limit must be between 1 and 100." }

        val escaped = normalized.replace("\\", "\\\\").replace("\"", "\\\"")
        val archiveQuery = "mediatype:audio AND (title:\"$escaped\" OR creator:\"$escaped\")"
        val searchUrl = archiveBaseUrl.newBuilder()
            .addPathSegment("advancedsearch.php")
            .addQueryParameter("q", archiveQuery)
            .addQueryParameter("output", "json")
            .addQueryParameter("rows", minOf(limit, MAX_ITEMS_PER_SEARCH).toString())
            .addQueryParameter("page", "1")
            .addQueryParameter("fl[]", "identifier")
            .addQueryParameter("fl[]", "mediatype")
            .build()

        val docs = requestJson(searchUrl)["response"]
            ?.jsonObjectOrNull()
            ?.get("docs")
            ?.jsonArrayOrNull()
            ?: return@withContext emptyList()

        val results = ArrayList<MusicTrack>(limit)
        for (element in docs) {
            if (results.size >= limit) break
            val document = element.jsonObjectOrNull() ?: continue
            if (document.text("mediatype")?.equals("audio", ignoreCase = true) == false) continue
            val identifier = document.text("identifier")
                ?.takeIf { IDENTIFIER.matches(it) }
                ?: continue

            val item = try {
                requestJson(metadataUrl(identifier))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                continue
            }

            val metadata = item["metadata"].jsonObjectOrNull() ?: continue
            if (!metadata.text("mediatype").equals("audio", ignoreCase = true)) continue
            val licence = parseLicence(metadata.text("licenseurl")) ?: continue
            val itemTitle = metadata.text("title")?.cleanText()?.ifBlank { null } ?: identifier
            val artist = metadata.text("creator")?.cleanText()?.ifBlank { null } ?: "Unknown artist"
            val files = item["files"].jsonArrayOrNull().orEmpty()
            val playableFiles = files.mapNotNull { file ->
                file.jsonObjectOrNull()?.let(::parsePlayableFile)
            }
            if (playableFiles.isEmpty()) continue

            for (file in playableFiles) {
                if (results.size >= limit) break
                val fileTitle = file.name.substringAfterLast('/').substringBeforeLast('.')
                    .replace(Regex("[_]+"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                val title = if (playableFiles.size == 1) itemTitle else fileTitle.ifBlank { itemTitle }
                val trackId = "$identifier::\${file.name}"
                val rights = licence.toRights(title, artist, identifier)
                results += MusicTrack(
                    id = trackId,
                    providerId = id,
                    title = title,
                    artist = artist,
                    sourcePageUrl = detailsUrl(identifier).toString(),
                    album = itemTitle.takeIf { playableFiles.size > 1 },
                    artworkUrl = "https://archive.org/services/img/$identifier",
                    rights = rights,
                    suggestedFileName = file.name.substringAfterLast('/'),
                )
            }
        }
        results
    }

    override suspend fun resolve(track: MusicTrack): ResolvedAudio = withContext(Dispatchers.IO) {
        require(track.providerId == id) { "This track does not belong to Internet Archive." }
        val separator = track.id.indexOf("::")
        require(separator > 0 && separator < track.id.lastIndex) { "Invalid Internet Archive track ID." }
        val identifier = track.id.substring(0, separator)
        val fileName = track.id.substring(separator + 2)
        require(IDENTIFIER.matches(identifier) && safeFileName(fileName)) {
            "Invalid Internet Archive file reference."
        }

        val metadataRecord = requestJson(metadataUrl(identifier))
        val metadata = metadataRecord["metadata"].jsonObjectOrNull()
            ?: throw IOException("Internet Archive item metadata is missing.")
        require(metadata.text("mediatype").equals("audio", ignoreCase = true)) {
            "The Internet Archive item is no longer an audio item."
        }
        val licence = parseLicence(metadata.text("licenseurl"))
            ?: throw IllegalArgumentException("This item's licence does not permit session redistribution.")
        val rights = licence.toRights(track.title, track.artist, identifier)
        track.rights?.licenseUrl?.let { previous ->
            require(normalizeLicence(previous) == normalizeLicence(licence.url)) {
                "The item's licence changed after it was searched. Search again before sharing."
            }
        }
        rights.validateForSessionTransfer()

        val file = metadataRecord["files"].jsonArrayOrNull()
            ?.mapNotNull { it.jsonObjectOrNull() }
            ?.firstOrNull { entry -> entry.text("name") == fileName }
            ?: throw IOException("The selected audio file is no longer available.")
        val playable = parsePlayableFile(file)
            ?: throw IOException("The selected file is not an eligible original audio asset.")

        val downloadUrl = archiveBaseUrl.newBuilder()
            .addPathSegment("download")
            .addPathSegment(identifier)
            .addPathSegment(playable.name)
            .build()

        ResolvedAudio(
            track = track.copy(rights = rights),
            downloadUrl = downloadUrl.toString(),
            fileName = playable.name.substringAfterLast('/'),
            contentTypeHint = playable.contentType,
            rights = rights,
        )
    }

    private fun requestJson(url: HttpUrl): JsonObject {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Internet Archive returned HTTP \${response.code}.")
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) throw IOException("Internet Archive returned an empty response.")
            return try {
                json.parseToJsonElement(body).jsonObject
            } catch (error: Exception) {
                throw IOException("Internet Archive returned invalid JSON.", error)
            }
        }
    }

    private fun metadataUrl(identifier: String): HttpUrl =
        archiveBaseUrl.newBuilder().addPathSegment("metadata").addPathSegment(identifier).build()

    private fun detailsUrl(identifier: String): HttpUrl =
        archiveBaseUrl.newBuilder().addPathSegment("details").addPathSegment(identifier).build()

    private fun parsePlayableFile(file: JsonObject): PlayableFile? {
        val name = file.text("name") ?: return null
        if (!safeFileName(name)) return null
        if (!file.text("source").equals("original", ignoreCase = true)) return null
        if (file.text("private").equals("true", ignoreCase = true)) return null
        val size = file.text("size")?.toLongOrNull() ?: return null
        if (size !in 1..maxFileBytes) return null
        val extension = name.substringAfterLast('.', "").lowercase()
        val mime = AUDIO_TYPES[extension] ?: return null
        return PlayableFile(name = name, contentType = mime)
    }

    private fun safeFileName(value: String): Boolean =
        value.isNotBlank() &&
            value.length <= 240 &&
            '/' !in value &&
            '\\' !in value &&
            value != "." &&
            value != ".." &&
            value.none { it.isISOControl() }

    private fun normalizeLicence(value: String): String =
        value.trim().trimEnd('/').lowercase().replace("http://", "https://")

    private fun parseLicence(value: String?): ArchiveLicence? {
        if (value.isNullOrBlank()) return null
        val normalized = normalizeLicence(value)
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
        if (!uri.host.equals("creativecommons.org", ignoreCase = true)) return null

        return when (uri.path.trimEnd('/').lowercase()) {
            "/publicdomain/zero/1.0" ->
                ArchiveLicence("CC0 1.0", normalized, attributionRequired = false)
            "/licenses/by/4.0" ->
                ArchiveLicence("CC BY 4.0", normalized, attributionRequired = true)
            "/licenses/by-sa/4.0" ->
                ArchiveLicence("CC BY-SA 4.0", normalized, attributionRequired = true)
            else -> null
        }
    }

    private fun JsonObject.text(key: String): String? = this[key].textValue()

    private fun JsonElement?.textValue(): String? = when (this) {
        null -> null
        is kotlinx.serialization.json.JsonPrimitive -> contentOrNull
        is JsonArray -> joinToString(", ") { it.textValue().orEmpty() }.ifBlank { null }
        else -> null
    }

    private fun JsonElement?.jsonObjectOrNull(): JsonObject? = this as? JsonObject
    private fun JsonElement?.jsonArrayOrNull(): JsonArray? = this as? JsonArray

    private fun String.cleanText(): String = trim()
        .replace(Regex("<[^>]*>"), " ")
        .replace(Regex("\\s+"), " ")

    private data class PlayableFile(val name: String, val contentType: String)

    private data class ArchiveLicence(
        val name: String,
        val url: String,
        val attributionRequired: Boolean,
    ) {
        fun toRights(title: String, artist: String, identifier: String) = AudioRights(
            downloadAllowed = true,
            sessionRelayAllowed = true,
            temporaryCacheAllowed = true,
            maxCacheAgeMillis = 6L * 60 * 60 * 1000,
            attributionRequired = attributionRequired,
            attributionText = if (attributionRequired) {
                "\"$title\" by $artist — https://archive.org/details/$identifier — $url"
            } else null,
            licenseName = name,
            licenseUrl = url,
        )
    }

    companion object {
        private const val MAX_ITEMS_PER_SEARCH = 30
        private const val USER_AGENT = "JamTrack/0.2.0 (https://github.com/Shreyas-patil07/jam_track)"
        private val IDENTIFIER = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
        private val AUDIO_TYPES = mapOf(
            "mp3" to "audio/mpeg",
            "ogg" to "audio/ogg",
            "oga" to "audio/ogg",
            "flac" to "audio/flac",
            "m4a" to "audio/mp4",
            "opus" to "audio/opus",
            "wav" to "audio/wav",
        )
    }
}
