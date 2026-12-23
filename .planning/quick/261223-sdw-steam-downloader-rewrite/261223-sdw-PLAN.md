---
status: planned
---
# Rewrite Steam download engine from scratch with 4 live effort levels

- Replace `external/javasteam-depotdownloader` and the old `SteamGameDownloader` implementation with a purpose-built engine under `app/src/main/java/com/app/ralaunch/feature/steam/data/download/`.
- Add 4 persisted, live-switchable effort tiers (`slow`, `normal`, `fast`, `max`, default `normal`) directly above the games in `SteamDownloadContent`, with `max` pushing concurrency/hosts/stripes/threads/memory to maximum throughput.
- Add `SteamDownloadForegroundService` (`dataSync`) with progress + Cancel notification, `PARTIAL_WAKE_LOCK`, and `WifiLock` for uninterrupted background/screen-off downloads.
- Display full live telemetry (%, MB/s, files/s, downloaded/total MB & files, ETA, active requests/hosts).
- Keep `SteamSession` (login, Guard, Cloud saves, presence, playtime), resume support, and pre-launch incremental updates (`.DepotDownloader/depot.config` format).
- Remove legacy `:javasteam-depotdownloader` module, add unit tests, verify both GitHub Actions workflows, and deploy signed Safe APK (`2-RAL-User-Safe-RECOMMENDED`).
