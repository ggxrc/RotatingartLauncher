---
status: verifying
trigger: "na nova versão testei o download e está funcionando como esperado, porém, quando chega perto dos 10% o app já coloca o jogo pra instalar, o que não faz sentido pois o download nem terminou, e nem o tmodloader veio junto"
created: 2026-12-23
updated: 2026-12-23
---

## Current Focus

hypothesis: confirmed; timeout cancels individual workers without failing the engine, and Terraria has no tModLoader acquisition branch.
test: validate timeout failure type and full depot completion guard, compile with buildapk where possible.
expecting: all required chunks and files completed before install, with tModLoader included
next_action: verify official signed APK and repeat Terraria download/import on device once branch authorization permits CI build.

## Symptoms

expected: Terraria Steam download completes before installation and includes tModLoader.
actual: switches to installation near 10%, marked installed normally, tModLoader absent.
errors: no visible error reported.
timeline: latest rewritten Steam downloader version.
reproduction: start Terraria download through Steam on Samsung SM-A736B Android 16.

## Evidence

- timestamp: 2026-12-23T18:49:36Z
  fact: device log records engine start at 15:36:43 and Done at 15:37:34, then SteamViewModel logs completion. SteamCdnTransport.fetchInto uses withTimeout; SteamDepotEngine worker catches CancellationException and rethrows, potentially silently ending workers. pendingTasks is decremented but never checked. SteamViewModel downloads Everest only, sets modLoaderPath to null for Terraria.
- timestamp: 2026-12-23T18:52:00Z
  fact: the maximum effort profile sets a 10s request timeout. Kotlin coroutine documentation confirms CancellationException from a child does not propagate as a parent failure (https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/with-timeout.html). A timed-out worker exits permanently while remaining tasks stay in the channel, and join has no success result. The engine marks the depot installed regardless of pendingTasks. A live increase in effort can also add workers after the existing children iteration begins.
- timestamp: 2026-12-23T18:52:00Z
  fact: ModLoaderVersionFetcher already resolves stable tModLoader releases from GitHub, and TerrariaInstallPlugin accepts their ZIP via the same installer navigation contract used for Everest. The Steam path omitted the loader entirely.
- timestamp: 2026-12-23T18:58:00Z
  fact: isolated Kotlin coroutine reproduction on the cached compiler demonstrated that the previous supervisor child join returns normally with all 10 test tasks pending after both workers timed out. The new completion deferred instead surfaced IOException before the installed marker could run.

## Eliminated

- UI percent threshold: navigation follows the engine terminal Done state, independent of the displayed percentage.

## Resolution

root_cause: High-effort CDN timeouts surface as cancellation, silently terminate workers, and are followed by an unconditional installed-depot marker; the SteamViewModel only acquires Everest and never acquires tModLoader.
fix: Use OkHttp request-level timeout so failure reaches retry handling; await actual task completion and assert exact file/byte counts before marking a depot installed; fail on missing chunk IDs. Reuse the existing release resolver, ZIP validation, and mod-loader import path to acquire tModLoader, and block Terraria import on acquisition failure while preserving Everest's existing fallback.
prevention: The downloader rewrite removed the former SteamDepotCompletionTest associated with the previous downloader. Restore explicit completion validation and regression coverage for incomplete depots.
verification: git diff --check passed. Added SteamDepotCompletionTest for complete depot, missing bytes, and missing files; independently compiled and executed the exact guard with all three cases passing. Kotlin coroutine reproduction confirmed the silent cancellation and the new failure propagation. SteamCdnHttpPool compiled independently against cached project OkHttp 5.3.2; runtime standalone test unavailable because the Android AAR requires android.util.Log. Full buildapk analysis reported an existing expression-body return error in SteamDepotMetadata.kt; changed to return@withLock without changing behavior. Second build passed Kotlin and Java compilation, then all three guard cases passed again against the actual generated app class. Packaging stopped at D8 library cache generation after over 21 minutes total build time, including 13 minutes in D8: successive HotSpot heap dumps showed a full 1,048,576 KiB old generation, over 522 seconds VM GC CPU time, and no generated library dex files. The process was manually stopped without changing the toolchain or installed app. Signed APK/device verification remains pending; current branch main is outside the user's explicitly permitted commit branch, master.
