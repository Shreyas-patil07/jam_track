package dev.jamtrack.cache

import dev.jamtrack.model.CachedAudio
import dev.jamtrack.model.ResolvedAudio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class AudioDownloadManager(
    private val cache: AudioCache,
    private val maxTrackBytes: Long = 40L * 1024 * 1024,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build(),
) {
    private class LockEntry {
        val mutex = Mutex()
        var users: Int = 0
    }

    // Reference-counted keyed locks serialize only requests for the same track.
    // Entries are removed when the final holder/waiter exits, avoiding an unbounded map.
    private val trackLocks = ConcurrentHashMap<String, LockEntry>()

    init {
        require(maxTrackBytes > 0) { "Maximum track size must be positive." }
    }

    suspend fun download(resolved: ResolvedAudio): CachedAudio = withContext(Dispatchers.IO) {
        resolved.rights.validateForSessionTransfer()
        val key = "${resolved.track.providerId}:${resolved.track.id}"

        withTrackLock(key) {
            cache.find(resolved)?.let { return@withTrackLock it }

            require(resolved.urlExpiresAtEpochMs == null || resolved.urlExpiresAtEpochMs > System.currentTimeMillis()) {
                "The provider's audio URL has expired."
            }
            val uri = URI(resolved.downloadUrl)
            require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()) {
                "Only HTTPS audio download URLs are supported."
            }

            val partial = cache.createPartialFile(resolved.track)
            try {
                val request = Request.Builder()
                    .url(resolved.downloadUrl)
                    .header("Accept", "audio/*,application/octet-stream")
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Audio download failed with HTTP ${response.code}.")
                    }
                    val body = response.body ?: throw IOException("The provider returned an empty response.")
                    if (body.contentLength() > maxTrackBytes) {
                        throw IOException("The audio file exceeds the ${maxTrackBytes / (1024 * 1024)} MiB limit.")
                    }
                    val contentType = (body.contentType()?.toString() ?: resolved.contentTypeHint
                        ?: "application/octet-stream").substringBefore(';').lowercase()
                    if (!contentType.startsWith("audio/") && contentType != "application/octet-stream") {
                        throw IOException("The provider response is not an audio file.")
                    }

                    val digest = MessageDigest.getInstance("SHA-256")
                    var totalBytes = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(partial).use { output ->
                            val buffer = ByteArray(COPY_BUFFER_BYTES)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (count == 0) continue
                                totalBytes += count
                                if (totalBytes > maxTrackBytes) {
                                    throw IOException("The audio file exceeds the configured download limit.")
                                }
                                digest.update(buffer, 0, count)
                                output.write(buffer, 0, count)
                            }
                            output.fd.sync()
                        }
                    }
                    if (totalBytes == 0L) throw IOException("The provider returned an empty audio file.")
                    val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
                    cache.store(resolved, partial, totalBytes, sha256, contentType)
                }
            } finally {
                // store() unregisters the partial on success; this handles network,
                // validation, and coroutine failures without touching other downloads.
                cache.discardPartialFile(partial)
            }
        }
    }

    private suspend fun <T> withTrackLock(key: String, block: suspend () -> T): T {
        val entry = trackLocks.compute(key) { _, current ->
            (current ?: LockEntry()).also { it.users += 1 }
        }!!

        try {
            return entry.mutex.withLock { block() }
        } finally {
            trackLocks.computeIfPresent(key) { _, current ->
                if (current !== entry) {
                    current
                } else {
                    entry.users -= 1
                    if (entry.users == 0) null else entry
                }
            }
        }
    }

    companion object {
        private const val COPY_BUFFER_BYTES = 64 * 1024
    }
}
