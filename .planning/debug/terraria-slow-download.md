---
status: fixing
trigger: "percebo que o download do Terraria é extremamente lento e pouco eficiente no gerenciamento de arquivos. Investigue a lentidão e aplique uma correção que impulsione o download e o gerenciamento de arquivos"
created: 2026-12-23
updated: 2026-12-23
---

## Current Focus

hypothesis: confirmed
test: empirical phone inspection (`mount`, `du`, `ralaunch_2026-12-23.log`) + codebase audit of `SteamViewModel`, `TerrariaInstallPlugin`, `SteamSession`, `CDNClientPool`, and `DepotDownloader`
expecting: faster downloads via native F2FS staging + O(1) rename install + OkHttp connection pooling + CDN active window + single-chunk direct writes + tuned parallelism
next_action: apply fixes across SteamViewModel, BaseInstallPlugin, installers, SteamSession, CDNClientPool, DepotDownloader, and SteamGameDownloader, then verify via GitHub Actions

## Symptoms

expected: Terraria downloads quickly from Steam and installs cleanly without leaving redundant copies or thrashing slow storage.
actual: Download is extremely slow (only 64 MB / 6835 files after 5+ minutes on Samsung SM-A736B Android 16) and file management copies 13,000+ files redundantly.
errors: `[Client] Failed to download a depot chunk https://cache9-gru1.steamcontent.com/depot/105602/chunk/4C15DD2CEB91117AAA2859A86B90AD47D8B1999F: Response status code does not indicate success: 503 ()`
timeline: Ongoing with current `main` (`829b6f10`).
reproduction: Start Terraria download in Steam Downloads tab on SM-A736B.

## Evidence

- timestamp: 2026-12-23T14:20:00Z
  fact: `phone 'mount | grep -i storage'` shows `/storage/emulated` is `/dev/fuse` while `/storage/emulated/0/Android/data` is native `f2fs` (`/dev/block/dm-54`). `SteamViewModel.download()` writes to `/storage/emulated/0/Download/Steam/Terraria` (FUSE), then `TerrariaInstallPlugin` runs `copyRecursively` across 13,000+ files and leaves the source orphaned.
- timestamp: 2026-12-23T14:20:00Z
  fact: `ralaunch_2026-12-23.log` shows `Steam download parallelism: SteamDownloadParallelism(maxDownloads=4, maxDecompress=1, maxFileWrites=1)` and only 64 MB / 6835 files in `/sdcard/Download/Steam/Terraria` after 5+ minutes, plus HTTP 503 on `cache9-gru1.steamcontent.com`.
- timestamp: 2026-12-23T14:20:00Z
  fact: `SteamSession` uses JavaSteam's default `OkHttpClient` (5 idle connections, 5 requests/host) while `CDNClientPool.getConnection()` round-robins across all 20+ CDN servers on every chunk, thrashing TLS connections.
- timestamp: 2026-12-23T14:20:00Z
  fact: `DepotDownloader.kt` spawns 13,000+ sequential `async { testIsFileIncluded(...) }.await()` coroutines, calls `createDirectories` without deduplication, creates an unused `.DepotDownloader/staging` directory tree upfront, and double-opens fresh single-chunk files (`RandomAccessFile.setLength` + close, then `openReadWrite` in `processFileWrites`).

## Eliminated

- Missing `largeHeap`: `AndroidManifest.xml` already sets `android:largeHeap="true"`.
- Logcat feedback flooding: already fixed in `01c7aed2`.
- Unbounded `DepotDownloader` queues: already bounded in `2bde4142`.

## Resolution

root_cause: Four compounding bottlenecks: (1) downloading to FUSE `/sdcard/Download/Steam/` instead of native F2FS `Android/data/.../files/steam_downloads/` followed by a full `copyRecursively`; (2) default OkHttp pool thrashing across 20+ round-robined CDN servers; (3) redundant directory creation, unused staging tree, and double open/close for single-chunk files in `DepotDownloader.kt`; (4) over-throttled `(4, 1, 1)` parallelism and unthrottled Compose `StateFlow` updates.
fix: Moved Steam downloads to native f2fs `steam_downloads/` staging with O(1) `renameTo` on install (`installSteamDirectory`), tuned `SteamSession` OkHttp pool + `CDNClientPool` 4-server active window with broken-server rotation, eliminated redundant directory creation / unused staging tree / double open-close for fresh single-chunk files in `DepotDownloader.kt`, raised bounded parallelism to `(8, cores.coerceIn(1,2), 4)` on <=512 MB heaps (`(12, cores.coerceIn(2,4), 4)` on larger heaps), and throttled UI progress emissions to 150 ms.
verification: pushing to origin/main to run GitHub Actions `Build Debug APK` and install APK on SM-A736B.
