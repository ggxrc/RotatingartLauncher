---
status: complete
date: 2026-12-23
---
# Rewrite Steam download engine from scratch with 4 live effort levels

## What Changed
- Built a brand-new SteamPipe download engine under `app/src/main/java/com/app/ralaunch/feature/steam/data/download/`:
  - `SteamDynamicControls.kt`: resizeable zero-polling `DynamicPermitPool`, `DynamicByteBudget`, lock-free bucketed `ByteArrayPool`, and `SlidingRateTracker` (dual byte/file ETA).
  - `SteamChunkProcessor.kt`: hardware-accelerated AES-256 (Conscrypt/`AndroidOpenSSL` first, non-BC fallback), native Zstd (`VSZa`) with `ZstdDecompressCtx` pooling, `VZa` LZMA via `BasicArrayCache`, `PKZip`, and 16x-unrolled Valve Adler-32.
  - `SteamCdnTransport.kt`: adaptive EWMA RTT + in-flight load `SteamCdnServerPool` with exponential cooldown backoff, `SteamCdnUrlBuilder` preserving pre-encoded CDN auth tokens, and striped `SteamCdnHttpPool` (up to 8 independent TCP+HTTP/2 stripes, cached DNS, 320-thread dispatcher executor).
  - `SteamDepotMetadata.kt`: direct JavaSteam `SteamApps`/`SteamContent`/`SteamUser` metadata, CDN token deduplication, atomic manifest caching, and backward-compatible `.DepotDownloader/depot.config` JSON.
  - `SteamFileChannelPool.kt`: direct single-chunk writes and lock-free positional `FileChannel.write(buf, offset)` (`pwrite64`) with refcounted LRU handle cache.
  - `SteamDepotEngine.kt`: live effort-scaling worker pipeline with speculative hedged tail-latency retries, parallel pre-scan/validation, chunk deduplication, multi-chunk-first scheduling, and 200 ms telemetry ticks.
- Added `SteamDownloadEffort` (`slow`, `normal`, `fast`, `max`, default `normal`) and `SteamDownloadMetrics`, persisted in `AppSettings.steamDownloadEffort`.
- Added `SteamDownloadForegroundService` (`dataSync`) with progress/Cancel notification, `PARTIAL_WAKE_LOCK`, and low-latency `WifiLock`.
- Rewrote `SteamGameDownloader` and updated `SteamViewModel`, `AppModule`, `SteamScreen`, `SteamScreenWrapper`, and all 5 `strings.xml` locales.
- Removed legacy `external/javasteam-depotdownloader`, removed its Gradle/CI wiring, replaced old unit tests with 4 new pure-JVM test suites (`SteamDownloadEffortTest`, `SteamDynamicControlsTest`, `SteamChunkProcessorTest`, `SteamCdnServerPoolTest`).
