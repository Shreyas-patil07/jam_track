# Provider contract

A provider is an adapter for one catalogue or one user-authorized source type. It owns catalogue search and URL resolution; the core library owns validation, downloading, hashing, and temporary cache lifecycle.

## Implement MusicProvider

Implement these members:

- id: stable lowercase ID, 2-64 characters.
- search(query, limit): return metadata records whose providerId equals the adapter ID.
- resolve(track): return a short-lived or stable HTTPS download URL, an accurate filename/content type, and rights metadata.

Provider adapters should:

1. Use official APIs or documented provider interfaces where available.
2. Never bypass DRM, login walls, paywalls, geographic controls, or rate limits.
3. Never claim a track is downloadable based only on search visibility.
4. Check per-track download and redistribution permissions at resolve time.
5. Return source-page URL, creator attribution, licence name, and licence URL when required.
6. Set a conservative URL expiry and cache lifetime.
7. Avoid embedding API secrets in source code or shipping private credentials in an APK.
8. Surface provider failures; do not silently substitute unrelated recordings.

## Rights gate

AudioRights has three independent permission flags:

- downloadAllowed: the application may download the audio.
- sessionRelayAllowed: the application may send it to the active listening session for other participants.
- temporaryCacheAllowed: a bounded temporary copy may be made for the declared operation.

All three must be true before the core downloader will run. maxCacheAgeMillis is capped again by the application's AudioCache policy. Attribution-required tracks must include attributionText.

A Creative Commons licence does not automatically mean every use is allowed. Respect the specific licence conditions, including attribution, non-commercial, no-derivatives, or share-alike requirements.

## Jamendo note

Jamendo's track API provides audiodownload_allowed and an audiodownload URL; apps must check the permission flag for each result. Jamendo's API terms also state that applications must not be specifically designed to cache content or offer offline access, and only permit caching to the extent reasonably necessary for application operation. Therefore this repository does not ship a Jamendo cache-and-session-relay adapter. Do not add one until the intended Sync In It transfer flow has been cleared against current Jamendo terms and the track-specific licence.

References:
- https://developer.jamendo.com/v3.0/tracks
- https://developer.jamendo.com/v3.0/tracks/file
- https://devportal.jamendo.com/api_terms_of_use

## Direct URL provider

DirectUrlProvider accepts a direct HTTPS audio URL and explicit AudioRights supplied by the caller. It does not search a catalogue. The caller is responsible for establishing that the URL is a direct audio asset and that the declared permissions are accurate.
