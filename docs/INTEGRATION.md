# Sync In It integration

Jam Track prepares permitted audio on the Host device and returns a verified local file. Sync In It remains responsible for room authentication, media upload, playback scheduling and Speaker downloads.

## Gradle

The pinned single-artifact coordinate used by Sync In It is:

~~~kotlin
implementation("com.github.Shreyas-patil07:jam_track:0ae0fb8dfacc9658bb5eefc0f66cd9f3dc3bacfe")
~~~

Add \`https://jitpack.io\` to dependency repositories. Pin a release tag or exact commit; never depend on a moving branch in production.

## Intended Host flow

1. Search registered providers.
2. Select a track and review its source and licence.
3. Jam Track rechecks the metadata and resolves the audio URL.
4. Jam Track downloads into its bounded app cache, validates the response and computes SHA-256.
5. Sync In It uploads the cached file using the existing Host token and 40 MiB upload limit.
6. Speakers download the room's shared URL and prepare their normal Media3 playback pipeline.

Do not give Jam Track the Host token or room authentication. Do not proxy audio through the Sync In It backend before the Host has explicitly selected a track.

## Android setup

~~~kotlin
val cache = AudioCache(
    directory = File(context.cacheDir, "jam-track"),
    maxBytes = 200L * 1024 * 1024,
    maxAgeMillis = 6L * 60 * 60 * 1000,
)
val registry = ProviderRegistry().apply {
    register(InternetArchiveProvider())
    register(DirectUrlProvider())
}
val jamTrack = JamTrack(
    registry,
    AudioDownloadManager(cache, maxTrackBytes = 40L * 1024 * 1024),
)
~~~

Call \`cache.cleanup()\` periodically and after sessions. The cache is temporary, bounded and integrity-checked; it is not a permanent music library.

## Rights and attribution

Internet Archive records are uploader-supplied metadata. The adapter only allowlists CC0 1.0, CC BY 4.0 and CC BY-SA 4.0, but cannot verify that the uploader had authority to license the work. The app must keep a source-page link and display attribution where the licence requires it. Public availability alone is not permission to redistribute.
