# Changelog

## 0.1.1 — Cache hardening

- Verify cached file size and SHA-256 before reuse.
- Persist cache creation time, expected size, provider/track identity, content type and safe filename.
- Invalidate corrupted or incomplete cache entries and download them again.
- Protect active partial downloads from concurrent cleanup.
- Retain abandoned temporary files for a 24-hour recovery window before removing them.
- Deduplicate same-track downloads with reference-counted keyed mutexes; different tracks remain concurrent.
- Add regression tests for cache corruption, digest mismatch, active partial protection, concurrent same-track requests, re-download recovery and failed-download cleanup.

## 0.1.0 — Initial foundation

- Add provider interface and registry.
- Add explicit download, cache and session-relay rights model.
- Add direct HTTPS URL provider.
- Add bounded audio download and temporary cache pipeline.
- Add initial documentation and CI workflow.
