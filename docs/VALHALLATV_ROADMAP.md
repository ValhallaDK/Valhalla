# ValhallaTV development roadmap

## Principles

- Retain all original functionality, providers, integrations and accessibility. The theme selection follows the user's explicit design choices.
- Original author attribution, LICENSE and NOTICE stay intact. Upstream is never modified.
- Work in topic branches and review through pull requests; run unit tests, assemble an APK and smoke-test actual TV hardware before merging or releasing.

## Phase 1 — Identity and release foundation

- Independent app ID: `dk.valhallatv.app`; retain upstream Kotlin namespace for easier merges.
- Brand name: ValhallaTV; original dark bronze/gold V mark for the launcher and Android TV banner.
- Update endpoint: this fork's GitHub Releases, asset `valhallatv.apk`. Verify APK package ID and keep one dedicated release signing key outside Git.
- Keep upstream credits and support donation links; ValhallaTV issues go to this fork. Review diagnostic logs for private data before sharing.
- Keep the upstream version baseline (1.3.1 / 28) for this development branch; choose a new version before the first release.

## Phase 2 — Viking theme collection

Eight selectable themes, with Valhalla Gold as the default. Six original Viking styles share the feature-rich modern TV layout, while Celestial Glass and Celestial Q retain their own layouts and colours.

- **Valhalla Gold:** Antique gold, charcoal and warm ember tones, with quiet Nordic knotwork.
- **Nordic Frost:** Midnight blue, ice-blue focus and crystalline Nordic geometry.
- **Ragnarök:** Blackened steel, deep red and ember-red accents with forged diagonal lines.
- **Bifröst:** Aurora-inspired violet and teal gradients, with luminous mint focus.
- **Odin’s Shadow:** Obsidian, silver and quiet runic details, with a high-contrast steel focus.
- **Danish Heritage:** Dannebrog red, warm ivory and subtle longship-inspired details.
- Retired theme ids are kept internally to interpret historical backups and avoid unsafe layout-code removal. The theme picker shows only the eight supported choices; removed or unknown saved ids resolve to Valhalla Gold. Per-theme settings remain independent.
- Static decorative details, without background animations or new bitmap/blur work on each frame. TV focus contrast is tested. The actual television layout still needs device testing.
- All existing playback and recording features remain independent of the selected theme.

### Theme design previews

The mock-ups use fictitious Danish channels and programmes; they are illustrative, not device screenshots.

![Valhalla Gold preview](../app/src/main/res/drawable-nodpi/theme_preview_valhalla_gold.png)

![Nordic Frost preview](../app/src/main/res/drawable-nodpi/theme_preview_nordic_frost.png)

![Ragnarök preview](../app/src/main/res/drawable-nodpi/theme_preview_ragnarok.png)

![Bifröst preview](../app/src/main/res/drawable-nodpi/theme_preview_bifrost.png)

![Odin’s Shadow preview](../app/src/main/res/drawable-nodpi/theme_preview_odins_shadow.png)

![Danish Heritage preview](../app/src/main/res/drawable-nodpi/theme_preview_danish_heritage.png)

## Performance and TV usability

- Static branded startup: a native starting theme (Android 12+ system splash / legacy window background) shows the Valhalla identity immediately. The in-app cover stays until the initial navigation destination is ready, then is removed after the first frames. The previous fixed 2.55-second logo animation and 250 ms fade no longer delay opening. Device startup time still needs profiling.
- Category sorting: short D-pad presses move by one; hold up/down for 500 ms to jump to the beginning/end of the current playlist's categories in one transaction. OK places the category; Back restores its original position.
- Danish movie and series details: when TMDB is enabled with a user API key and the app language is Danish, fetch an unambiguous match on demand and prefer verified Danish synopsis and localized genres. Preserve the playlist's original displayed titles; keep provider metadata for missing fields and leave playback, episode IDs and catalogue ordering intact. Cache up to 200 opened titles in memory.
- Next: profile startup and first guide load, database queries, image memory, scrolling/zapping latency and release build size on actual Chromecast hardware before choosing further optimizations.
- Future: smart zapping, profiles, improved remote controls, and optional direct recordings (below). A YouTube news section is an idea only; do not implement until the user asks.

## Valhalla Radar — Home recommendations

- A personalised Home row (default first; freely reordered or hidden under Home settings, fixed first or hidden in Celestial Q) with programmes on now and starting within two hours. Live cards play the channel, upcoming cards offer record/remind via the guide menu.
- Optional Danish/English topic preferences (news, history, documentary, nature/science, sport, films/series, entertainment, family); all off means automatic. Recent channels and favourites are local, weaker hints alongside selected interests, programme text and channel genre. Explain the recommendation on each card.
- Restrict to the active playlist, visible/unlocked channels with EPG links, and respect parental rating/unrated settings. Deduplicate identical broadcasts, reject expired/name-only programmes, and reserve room for upcoming suggestions.
- Run only while Home is open, asynchronously after startup, with at most 360 channel schedules for two hours and a five-minute refresh cadence (also guide/settings changes). No external recommendation service, new network calls or viewing-history database. This is a lightweight heuristic, not a generative AI model; actual relevance depends on guide metadata.
- Persist the interest preferences in local settings and backups. Test ranking, duplicates, parental restrictions, candidate query and settings; verify focus and throughput on physical Chromecast.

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

## Stability milestone — Chromecast 4K / large playlists

- Channel selection and guide configuration fingerprinted, including changed names and tvg-IDs; independent full and selection-only refresh queues use the same heavy-work lock.
- XMLTV skips non-selected programme bodies before timestamp decoding; all channel identities remain available for manual mapping. Cancellation interrupts stalled HTTP headers and bodies.
- Shared guide invalidation, bounded search caches and reusable per-match EPG search snapshots. Scores poll independently of channel availability, and obsolete preview searches are cancelled.
- Lifecycle-aware guide/home/sports collection; disabled home schedules do not query channel rows, and transient feed errors keep the last displayed data.
- Regression checks: scope fingerprint, explicit refresh separation, early XMLTV rejection, network cancellation. CI runs unit tests before packaging; actual-device measurements of cold start, D-pad scroll, Live entry, playback during guide refresh and sports rows are required before release. No claim of measured speedup yet.

## Stability milestone 2 — catalogue, navigation and playback preparation

- Decode Xtream arrays item by item directly to catalogue models, retaining support for empty arrays/empty objects/null and per-category live-stream fallback. Refuse error objects and broken JSON before database mutation. Cancel blocked Xtream/M3U requests on navigation/removal.
- Fetch each kind completely before mutation; compare narrow provider-only Room projections, write at most 2,000 converted rows per batch and skip unchanged categories/rows. Keep user sort, favourites, names and visibility. Do not fetch an entirely disabled M3U catalogue just to report skipped rows.
- Count favourites and recents without allocating full rows; batch genre lists by SQLite-safe category chunks. Avoid re-sorting unchanged channel lists and unnecessary startup search warm-up. VOD search warm-up follows the screen lifetime.
- Direct lookup of the channel's provider when tuning, reversible cancellation of obsolete latency probes, lifecycle-aware VOD collection. Detail requests follow focus; bounded in-memory detail/score caches preserve the playing series. Danish metadata and its existing disk limits remain unchanged.
- Regression checks: multi-batch catalogue diff and user fields; large Xtream arrays, empty responses and broken feeds; grouped channel ordering/counts; pinned-series cache eviction. Hardware benchmarks and manual smoke tests still pending.

## Stability milestone 3 — selection-first setup and remote navigation

- Xtream discovery uses lightweight category lists before the large item catalogue; other sources keep their compatible importer. The full catalogue remains available so hidden categories can be re-enabled later.
- Persist an unfinished setup phase in Room; background EPG, catalogue refresh and automatic TMDB ignore that provider until saved selections and initial import are complete. Existing installations migrate as ready. Interrupted setup resumes without enabling background work.
- Hide unselected categories in sorting mode and hide unused countries in language settings unless explicitly requested. Left or Right from a marked category focuses the pinned move action; the selection remains intact.
- Regression checks cover discovery before content, preserved visibility across full sync, no TMDB work without selected providers and hidden categories excluded from sorting. Physical Chromecast and large-server testing is still needed.
