# ValhallaTV development roadmap

## Principles

- Retain all original functionality, providers, integrations, accessibility and existing themes.
- Original author attribution, LICENSE and NOTICE stay intact. Upstream is never modified.
- Work in topic branches and review through pull requests; run unit tests, assemble an APK and smoke-test actual TV hardware before merging or releasing.

## Phase 1 — Identity and release foundation

- Independent app ID: `dk.valhallatv.app`; retain upstream Kotlin namespace for easier merges.
- Brand name: ValhallaTV; original dark bronze/gold V mark for the launcher and Android TV banner.
- Update endpoint: this fork's GitHub Releases, asset `valhallatv.apk`. Verify APK package ID and keep one dedicated release signing key outside Git.
- Keep upstream credits and support donation links; ValhallaTV issues go to this fork. Review diagnostic logs for private data before sharing.
- Keep the upstream version baseline (1.3.1 / 28) for this development branch; choose a new version before the first release.

## Phase 2 — Two premium themes (implemented in the development branch; CI and TV validation pending)

- **Nordic / Valhalla:** dark charcoal, bronze and gold, restrained Nordic-inspired geometry, strong D-pad focus contrast.
- **Signature / Modern:** near-black graphite, champagne and cool slate, clean typography and minimal visual noise.
- Both user-selectable at first setup and in Appearance; Nordic is the default for fresh installations. All nine legacy themes and their saved per-theme settings remain available. The included preview illustrations use sample content and are design previews, not screenshots.
- Ensure all screens remain reachable: home, guide, player, movies, series, settings, recordings, multi-watch, sports, accessibility and remote control.

### Theme design previews

The mock-ups use fictitious channels and programmes; they are illustrative, not device screenshots.

| Nordic | Signature |
| --- | --- |
| ![Nordic theme preview](../app/src/main/res/drawable-nodpi/theme_preview_valhalla_nordic.png) | ![Signature theme preview](../app/src/main/res/drawable-nodpi/theme_preview_valhalla_signature.png) |

## Performance and TV usability

- Static branded startup: a native starting theme (Android 12+ system splash / legacy window background) shows the Valhalla identity immediately. The in-app cover stays until the initial navigation destination is ready, then is removed after the first frames. The previous fixed 2.55-second logo animation and 250 ms fade no longer delay opening. Device startup time still needs profiling.
- Category sorting: short D-pad presses move by one; hold up/down for 500 ms to jump to the beginning/end of the current playlist's categories in one transaction. OK places the category; Back restores its original position.
- Danish movie and series details: when TMDB is enabled with a user API key and the app language is Danish, fetch an unambiguous match on demand and prefer verified Danish synopsis and localized genres. Preserve the playlist's original displayed titles; keep provider metadata for missing fields and leave playback, episode IDs and catalogue ordering intact. Cache up to 200 opened titles in memory.
- Next: profile startup and first guide load, database queries, image memory, scrolling/zapping latency and release build size on actual Chromecast hardware before choosing further optimizations.
- Future: smart zapping, profiles, improved remote controls, and optional direct recordings (below).

## Phase 3 — Direct Google Drive recordings

- Optional Google authorization, preferably limited app-created-file access (drive.file) where officially supported. No Google account needed to use ordinary playback or local recording.
- Add an explicit recording destination, separate from timeshift destinations. Existing internal, USB, SMB and Dispatcharr server recording paths remain intact.
- Default Drive folder: **ValhallaTV Recordings**. Resolve and persist its actual Drive folder ID, not just its name.
- Use Drive resumable upload sessions during a live recording, rather than waiting until a complete local recording exists. Use a bounded buffer or bounded spool for interruptions, and surface resumable/progress/failure state.
- Handle access-token expiry, disconnection, quota exhaustion, cancellation, restarts, retry/backoff, upload-session expiry, filename conflicts and cleanup. Never claim a recording succeeded before Drive confirms completion. No credentials in logs, backups or source control.
- Design Drive recording playback, listing, metadata, deletion and recovery with stable Drive file IDs; test catch-up resume and scheduled recordings separately. Do not silently substitute local recording if Drive fails.
- Validate API/OAuth client setup and policies against current Google documentation before implementation; test account connection and a real long-running TV recording with network interruptions. Cloud recording is not enabled or implemented by this bootstrap.

## Phase 4 — Regression and release

- Build and run existing automated tests plus new identity, theme, recording, and failure-path tests.
- Test on a real Android TV / Google TV device and Fire TV where practical: D-pad/focus, playlists, live EPG, catch-up/timeshift, subtitles/audio, VOD, media servers, sports/multiview, scheduling, backup/restore/sync, recordings and settings.
- Verify side-by-side installation, independent update path, and stable dedicated signing. Sign and publish only a verified ValhallaTV APK and its corresponding source.
