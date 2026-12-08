package dev.jamtrack.provider

import dev.jamtrack.model.AudioRights
import dev.jamtrack.model.MusicTrack
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class InternetArchiveProviderTest {
    private lateinit var server: MockWebServer
    private lateinit var provider: InternetArchiveProvider

    private val itemJson = """
        {
          "metadata": {
            "mediatype": "audio",
            "title": "Free Test Song",
            "creator": "Test Artist",
            "licenseurl": "https://creativecommons.org/licenses/by/4.0/"
          },
          "files": [
            {"name":"test-song.mp3","source":"original","size":"12000","format":"VBR MP3"},
            {"name":"cover.jpg","source":"original","size":"5000","format":"JPEG"},
            {"name":"derived.mp3","source":"derivative","size":"12000","format":"VBR MP3"},
            {"name":"large.mp3","source":"original","size":"999999999","format":"VBR MP3"}
          ]
        }
    """.trimIndent()

    @Before
    fun setUp() {
        val certificate = HeldCertificate.Builder()
            .addSubjectAlternativeName("localhost")
            .build()
        val serverCertificates = HandshakeCertificates.Builder()
            .heldCertificate(certificate)
            .build()
        val clientCertificates = HandshakeCertificates.Builder()
            .addTrustedCertificate(certificate.certificate)
            .build()
        server = MockWebServer().apply {
            useHttps(serverCertificates.sslSocketFactory(), false)
            start()
        }
        val client = OkHttpClient.Builder()
            .sslSocketFactory(clientCertificates.sslSocketFactory(), clientCertificates.trustManager)
            .build()
        provider = InternetArchiveProvider(server.url("/"), client, maxFileBytes = 40_000)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun searchReturnsOnlyOriginalAudioWithAllowlistedLicence() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"response":{"docs":[{"identifier":"free-test-song","mediatype":"audio"}]}}""",
        ))
        server.enqueue(MockResponse().setBody(itemJson))

        val results = provider.search("Free Test Song", 10)

        assertEquals(1, results.size)
        assertEquals("Free Test Song", results.single().title)
        assertEquals("Test Artist", results.single().artist)
        assertEquals("test-song.mp3", results.single().suggestedFileName)
        assertEquals("CC BY 4.0", results.single().rights?.licenseName)
        assertTrue(results.single().rights?.sessionRelayAllowed == true)
    }

    @Test
    fun resolveRechecksLicenceAndReturnsArchiveDownloadUrl() = runBlocking {
        server.enqueue(MockResponse().setBody(itemJson))
        val track = sampleTrack()

        val resolved = provider.resolve(track)

        assertTrue(resolved.downloadUrl.startsWith("https://localhost/"))
        assertTrue(resolved.downloadUrl.contains("download/free-test-song/test-song.mp3"))
        assertEquals("audio/mpeg", resolved.contentTypeHint)
        assertEquals("CC BY 4.0", resolved.rights.licenseName)
    }

    @Test
    fun searchRejectsNonRedistributableLicences() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"response":{"docs":[{"identifier":"not-free","mediatype":"audio"}]}}""",
        ))
        server.enqueue(MockResponse().setBody(
            itemJson.replace(
                "https://creativecommons.org/licenses/by/4.0/",
                "https://creativecommons.org/licenses/by-nc/4.0/",
            ),
        ))

        assertTrue(provider.search("Not Free", 10).isEmpty())
    }

    @Test
    fun resolveRejectsLicenceChanges() = runBlocking {
        server.enqueue(MockResponse().setBody(
            itemJson.replace(
                "https://creativecommons.org/licenses/by/4.0/",
                "https://creativecommons.org/licenses/by-nc/4.0/",
            ),
        ))

        val error = runCatching { provider.resolve(sampleTrack()) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    private fun sampleTrack() = MusicTrack(
        id = "free-test-song::test-song.mp3",
        providerId = "internet-archive",
        title = "Free Test Song",
        artist = "Test Artist",
        sourcePageUrl = "https://archive.org/details/free-test-song",
        rights = AudioRights(
            downloadAllowed = true,
            sessionRelayAllowed = true,
            temporaryCacheAllowed = true,
            maxCacheAgeMillis = 60_000,
            licenseName = "CC BY 4.0",
            licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
        ),
        suggestedFileName = "test-song.mp3",
    )
}
