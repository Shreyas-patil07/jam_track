# Jam Track

**A provider-first music resolution and audio preparation library for Android-compatible Kotlin applications.**

Jam Track sits between music catalogues and a playback/session application such as Sync In It:

Search → Resolve → Check rights → Download → Validate → Temporary cache → Session upload

It is a standalone Kotlin/JVM library (Java 17) with no Android framework dependency in its core. Android apps can use it directly and pass the cached file to their existing upload and playback code.

## Project status

**v0.1.1 — cache hardening.** The provider contract, rights model, bounded cache, and download pipeline are implemented. The only included provider currently accepts caller-supplied direct HTTPS audio URLs; catalogue search providers have not yet been implemented. This is not a universal music catalogue.

## Design goals

- Provider adapters are independent and replaceable.
- Search metadata is separate from resolving an actual audio file.
- Downloads require explicit rights metadata for downloading, session relay, and temporary caching.
- Files are written to a partial file, size-checked, SHA-256 verified, then atomically promoted into cache.
- Cached files are re-hashed before reuse; corrupted files are invalidated.
- Same-track downloads are deduplicated without blocking downloads of different tracks.
- Active partial downloads are protected from cache cleanup; abandoned partials are removed after a 24-hour grace period.
- Cache retention is bounded by age and total size; this is an operational session cache, not an offline music library.
- No Python runtime, FFmpeg binary, downloader subprocess, or backend service is required by the core library.
- Sync In It remains responsible for room creation, upload authentication, speaker downloads, and synchronized playback.

## Architecture

~~~text
Android app / automation
        |
        v
    JamTrack facade
        |
        +---- ProviderRegistry
        |        +---- Provider A
        |        +---- Provider B
        |        +---- Provider C
        |
        +---- Rights validation
        |
        +---- AudioDownloadManager
                    |
                    v
                AudioCache
                    |
                    v
           CachedAudio (local file)
                    |
                    v
        App's existing session uploader
~~~

## Quick start

The first milestone is to consume Jam Track as a Gradle dependency from an Android app. See docs/INTEGRATION.md for the intended Sync In It flow and docs/PROVIDERS.md for implementing a source adapter.

~~~kotlin
val registry = ProviderRegistry()
registry.register(myProvider)

val jamTrack = JamTrack(
    providers = registry,
    downloader = AudioDownloadManager(
        cache = AudioCache(
            directory = File(context.cacheDir, "jam-track"),
            maxBytes = 200L * 1024 * 1024,
            maxAgeMillis = 6L * 60 * 60 * 1000,
        ),
    ),
)

val result = jamTrack.search("track name")
val selected = result.tracks.first()
val cached = jamTrack.prepareForSession(selected)

// Pass cached.file to the app's existing streaming upload implementation.
// Do not move room tokens or session secrets into Jam Track.
~~~

See the actual API and tests before integrating; names may evolve before the first stable release.

## Build

- JDK 17
- Gradle 8.14.2
- Kotlin 2.2.21

~~~bash
gradle test
gradle build
~~~

## Rights and provider policy

Jam Track must not bypass DRM, paywalls, authentication restrictions, or provider access controls. A provider must only resolve audio it is authorized to provide.

Every resolved item carries explicit permissions:
- downloadAllowed
- sessionRelayAllowed
- temporaryCacheAllowed
- cache lifetime and attribution/licence information

The downloader refuses a transfer when any required permission is absent. A provider's search result or a public URL is not, by itself, permission to download or relay audio. Permission flags are claims supplied by the adapter/caller; the core cannot independently establish copyright ownership.

Jamendo is **not enabled as a download/cache adapter by default**: its API documentation exposes per-track audiodownload_allowed, and its API terms restrict caching/offline access. Review the provider's current terms and each track licence before implementing any adapter. See [Jamendo's track API](https://developer.jamendo.com/v3.0/tracks), [download endpoint](https://developer.jamendo.com/v3.0/tracks/file), and [API terms](https://devportal.jamendo.com/api_terms_of_use).

## License

MIT. Provider content, trademarks, API credentials, and third-party services remain subject to their own terms and licences.
