package dev.jamtrack.cache

import dev.jamtrack.model.AudioRights
import dev.jamtrack.model.MusicTrack
import dev.jamtrack.model.ResolvedAudio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class AudioDownloadManagerTest {
    @TempDir
    lateinit var tempDir: File

    private val rights = AudioRights(
        downloadAllowed = true,
        sessionRelayAllowed = true,
        temporaryCacheAllowed = true,
        maxCacheAgeMillis = 60_000,
    )

    private fun resolved(trackId: String, url: String) = ResolvedAudio(
        track = MusicTrack(
            id = trackId,
            providerId = "test",
            title = "Test",
            artist = "Artist",
            sourcePageUrl = "https://catalog.test/track/$trackId",
        ),
        downloadUrl = url,
        fileName = "test.mp3",
        contentTypeHint = "audio/mpeg",
        rights = rights,
    )

    private fun trustedHttpsServer(): Pair<MockWebServer, OkHttpClient> {
        val certificate = HeldCertificate.Builder()
            .addSubjectAlternativeName("localhost")
            .build()
        val serverCertificates = HandshakeCertificates.Builder()
            .heldCertificate(certificate)
            .build()
        val clientCertificates = HandshakeCertificates.Builder()
            .addTrustedCertificate(certificate.certificate)
            .build()
        val server = MockWebServer()
        server.useHttps(serverCertificates.sslSocketFactory(), false)
        server.start()
        val client = OkHttpClient.Builder()
            .sslSocketFactory(clientCertificates.sslSocketFactory(), clientCertificates.trustManager)
            .build()
        return server to client
    }

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    @Test
    fun refusesDownloadWhenSessionRelayIsNotAllowed() = runBlocking {
        val manager = AudioDownloadManager(AudioCache(tempDir))
        val forbiddenRights = rights.copy(sessionRelayAllowed = false)
        val track = MusicTrack(
            id = "track-1",
            providerId = "test",
            title = "Test",
            artist = "Artist",
            sourcePageUrl = "https://catalog.test/track",
        )
        val audio = ResolvedAudio(
            track = track,
            downloadUrl = "https://example.test/audio.mp3",
            fileName = "audio.mp3",
            rights = forbiddenRights,
        )

        assertFailsWith<IllegalArgumentException> {
            manager.download(audio)
        }
    }

    @Test
    fun concurrentRequestsForSameTrackPerformOneNetworkDownload() = runBlocking {
        val (server, client) = trustedHttpsServer()
        try {
            val body = "same-track-audio".toByteArray()
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "audio/mpeg")
                    .setBody(String(body))
                    .setBodyDelay(200, TimeUnit.MILLISECONDS),
            )
            val manager = AudioDownloadManager(AudioCache(tempDir), httpClient = client)
            val request = resolved("same-track", server.url("/audio").toString())

            val results = listOf(
                async(Dispatchers.IO) { manager.download(request) },
                async(Dispatchers.IO) { manager.download(request) },
            ).awaitAll()

            assertEquals(1, server.requestCount)
            assertEquals(1, results.map { it.file.absolutePath }.distinct().size)
            assertTrue(results.all { it.sha256 == digest(body) })
            assertTrue(results.all { it.file.readBytes().contentEquals(body) })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun corruptedCachedFileIsDiscardedAndDownloadedAgain() = runBlocking {
        val (server, client) = trustedHttpsServer()
        try {
            val body = "valid-audio-again".toByteArray()
            repeat(2) {
                server.enqueue(
                    MockResponse()
                        .setHeader("Content-Type", "audio/mpeg")
                        .setBody(String(body)),
                )
            }
            val manager = AudioDownloadManager(AudioCache(tempDir), httpClient = client)
            val request = resolved("repair-track", server.url("/audio").toString())

            val first = manager.download(request)
            first.file.writeBytes("tampered".toByteArray())
            val repaired = manager.download(request)

            assertEquals(2, server.requestCount)
            assertEquals(digest(body), repaired.sha256)
            assertContentEquals(body, repaired.file.readBytes())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun failedDownloadRemovesItsPartialFile() = runBlocking {
        val (server, client) = trustedHttpsServer()
        try {
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "text/html")
                    .setBody("<html>not audio</html>"),
            )
            val manager = AudioDownloadManager(AudioCache(tempDir), httpClient = client)
            val request = resolved("failed-track", server.url("/not-audio").toString())

            assertFailsWith<java.io.IOException> {
                manager.download(request)
            }

            assertTrue(tempDir.listFiles().orEmpty().none { it.extension == "part" })
        } finally {
            server.shutdown()
        }
    }
}
