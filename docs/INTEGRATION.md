# Sync In It integration

Jam Track is intentionally independent of Sync In It's room protocol and backend. It prepares a permitted audio file and returns a local file handle. The host application remains responsible for uploading that file with the room Host token.

## Intended host flow

1. User searches through registered providers.
2. Host selects a result.
3. Jam Track resolves the selected item and checks download, session-relay, and temporary-cache permissions.
4. Jam Track downloads to a partial file under the app's cache directory.
5. Jam Track validates HTTP status, content type, maximum size, and non-empty body; computes SHA-256; and atomically commits the file.
6. Host passes the cached file to its existing upload client.
7. The host plays the cached file locally; Speakers download the room's shared URL and prepare their own playback pipeline.
8. Remove cache entries when expired, after a session ends, or when the app's cache budget requires eviction.

Do not give Jam Track the room Host token. Do not send audio through a provider backend when the Android Host can fetch the authorized URL directly.

## Gradle dependency

During development, publish the library to the local Maven repository:

~~~bash
gradle publishToMavenLocal
~~~

In the Android app's settings or dependency management, add Maven Local and then:

~~~kotlin
implementation("dev.jamtrack:jam-track:0.1.0")
~~~

For a production integration, publish a tagged release to a Maven repository or use a pinned Git/JitPack dependency. Do not depend on a moving main branch.

## Android usage sketch

~~~kotlin
val cache = AudioCache(
    directory = File(context.cacheDir, "jam-track"),
    maxBytes = 200L * 1024 * 1024,
    maxAgeMillis = 6L * 60 * 60 * 1000,
)
val registry = ProviderRegistry().apply {
    register(DirectUrlProvider())
}
val jamTrack = JamTrack(registry, AudioDownloadManager(cache))

// The selected MusicTrack comes from a registered provider.
val prepared = jamTrack.prepareForSession(selectedTrack)

// Use a FileProvider content URI with the existing MediaTransferClient,
// or add a streaming File RequestBody overload to avoid the URI bridge.
// Example authority: "${context.packageName}.fileprovider"
~~~

## Upload requirements

Sync In It's current native upload endpoint accepts an audio body with the Host bearer token and room code. Keep that authentication in Sync In It's existing service layer. Jam Track only returns CachedAudio(file, size, SHA-256, expiry, rights, and metadata).

The existing native protocol currently imposes a 40 MiB per-track limit. Configure Jam Track's maxTrackBytes to the same or lower value. Keep the room's aggregate limit and server-side validation authoritative; client checks are not a security boundary.

## Cache lifecycle

The default cache is temporary and bounded. Call AudioCache.cleanup() periodically and on session termination. The current cache implementation uses a maximum age and least-recently-used eviction under a maximum byte budget. It is not a permanent music library.
