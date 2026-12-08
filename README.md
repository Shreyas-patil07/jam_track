# Jam Track

A small Kotlin/JVM music-provider and audio-preparation library for Android and JVM applications.

Jam Track is intentionally independent of any room protocol or backend. It searches registered providers, resolves an explicit audio asset, checks the adapter-provided permission model, and stores temporary downloads in a bounded integrity-checked cache.

## Features

- Provider registry with isolated search failures.
- Internet Archive catalogue search with a conservative redistribution licence allowlist.
- Direct HTTPS URL adapter for sources with explicit caller-supplied rights.
- Session-transfer permission checks.
- Bounded streaming downloads with content-type, size and SHA-256 validation.
- Atomic cache writes, cache expiry, integrity verification and per-track download deduplication.

## Add dependency

~~~kotlin
repositories {
    maven { url = uri("https://jitpack.io") }
}

dependencies {
    implementation("com.github.Shreyas-patil07:jam_track:0ae0fb8dfacc9658bb5eefc0f66cd9f3dc3bacfe")
}
~~~

Pin a release tag or exact commit hash when consuming the library. This example pins the exact commit currently integrated by Sync In It.

## Quick start

~~~kotlin
val cache = AudioCache(
    directory = File(context.cacheDir, "jam-track"),
    maxBytes = 200L * 1024 * 1024,
    maxAgeMillis = 6L * 60 * 60 * 1000,
)
val registry = ProviderRegistry().apply {
    register(InternetArchiveProvider())
}
val jamTrack = JamTrack(
    registry,
    AudioDownloadManager(cache, maxTrackBytes = 40L * 1024 * 1024),
)

val search = jamTrack.search("creative commons jazz")
val selected = search.tracks.first()
val cachedAudio = jamTrack.prepareForSession(selected)
// Upload cachedAudio.file using the Host application's existing room-authenticated client.
~~~

## Important rights limitation

Internet Archive licence information is supplied by uploaders. The adapter allowlists CC0 1.0, CC BY 4.0 and CC BY-SA 4.0 metadata and rechecks it at resolution time, but it cannot prove that the uploader owned the work or correctly applied that licence. Review the item's source page before sharing. Do not treat public availability as permission.

Read [provider rules](docs/PROVIDERS.md) and [Sync In It integration](docs/INTEGRATION.md).

## Build

~~~bash
gradle test
gradle build
~~~

Java 17 is required. See [CHANGELOG.md](CHANGELOG.md).
