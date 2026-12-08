# Provider rules

Every provider must implement \`MusicProvider\` and return stable track identifiers. Adapters are responsible for truthful metadata and rights flags. Jam Track checks the declared flags and download constraints; it does not independently establish copyright ownership.

## Internet Archive

\`InternetArchiveProvider\` is the first catalogue adapter.

- Uses the public Advanced Search API and Item Metadata API.
- Only searches items whose mediatype is \`audio\`.
- Only accepts explicit licence URLs for CC0 1.0, CC BY 4.0 and CC BY-SA 4.0.
- Rejects non-commercial, no-derivatives, unknown and missing licences.
- Expands source items into original audio files with supported extensions and known sizes.
- Rejects private files, derived files, unsafe names and files larger than the configured limit.
- Rechecks the licence and selected file against fresh item metadata during resolution.
- Uses the canonical \`archive.org/download/{identifier}/{filename}\` URL, not a data-node URL.

The allowlist is intentionally conservative. Internet Archive metadata is provided by uploaders; the adapter cannot verify that the uploader owned the work or correctly applied the licence. Users must review the item's source page and licence before sharing. Do not treat public availability or an allowlisted metadata string as proof of copyright status.

API references:

- https://archive.org/advancedsearch.php
- https://archive.org/metadata/{identifier}
- https://creativecommons.org/share-your-work/cclicenses/

## Direct URL

\`DirectUrlProvider\` accepts a caller-supplied direct HTTPS audio asset. The caller must supply explicit rights that permit download, temporary caching and relay to the listening session. Do not use it to bypass a provider's access controls or download restrictions.

## Adding another provider

Before implementing an adapter:

1. Read the provider's current API documentation and terms.
2. Confirm that the source permits downloading, temporary caching and retransmission to other devices.
3. Require item-level evidence of the applicable licence or permission.
4. Reject unknown, missing, expired or incompatible permissions by default.
5. Preserve creator attribution and source links where required.
6. Use HTTPS, bounded responses, stable IDs, and provider-specific tests.
