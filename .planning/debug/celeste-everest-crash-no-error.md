---
status: awaiting_human_verify
trigger: "Verifique o fluxo de abrir jogos instalados. Ao tentar abrir o Celeste(Everest), ele crasha. Todavia, não aparece na tela um aviso de erro indicando o problema."
created: 2026-12-03
updated: 2026-12-03
---

# Debug: Celeste (Everest) crashes on launch with no on-screen error

## Symptoms

- **Expected:** Launching installed game Celeste (Everest) from the launcher starts the game. If the game fails, the launcher shows an error dialog/message explaining the problem.
- **Actual:** Game screen opens (black/loading) in process `com.app.ralaunch:game` (SDLActivity), then the process aborts with SIGABRT and the user is returned to the launcher with NO error shown.
- **Errors (logcat, user-supplied, 2026-12-03 19:28:49):**
  - `DOTNET/stderr: libc++abi: terminating`
  - `Fishnet: Received signal SIGABRT, code SI_QUEUE`
  - `Fishnet: Write log to /data/user/0/com.app.ralaunch/files/crash_logs/native_2026-12-03_19-28-49.604651988-0300.log`
  - `Fatal signal 6 (SIGABRT) in tid 32323 (ral-game), pid 32271 (SDLActivity)` — cmdline `com.app.ralaunch:game`
  - `DOTNET: Aborting process.`
- **Timeline:** Never worked (Celeste/Everest has never launched successfully in this launcher).
- **Reproduction:** Install Celeste via the launcher (Everest-modded install at `/storage/emulated/0/Android/data/com.app.ralaunch/files/games/Everest_67791904/`), tap play. Deterministic — 5 crash logs on device 19:10–19:28, all identical.

## Device / environment

- Samsung a26xs, Android 16 (SDK 36), arm64. APK 2.2.1 (6), release (not debuggable — but `run-as com.app.ralaunch` works).
- .NET runtime 10.0.4 at `/data/data/com.app.ralaunch/files/runtimes/dotnet/10.0.4/`.
- adb available: `$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe` (device connected over TLS wifi). Pull files with `adb exec-out run-as com.app.ralaunch cat files/crash_logs/<name>`.
- Working tree has uncommitted changes (incl. `core/platform/runtime/dotnet/CoreCLRConfig.kt`) — check whether they are relevant.

## Current Focus

hypothesis: (FMOD sub-investigation, CONFIRMED) `FMOD.Studio.System.initialize` returns ERR_INTERNAL because Celeste calls `Audio.Init` on its loader worker thread, a native thread created by CoreCLR that is not attached to the JVM; FMOD 1.10.14 Android needs a JNIEnv (`FMOD_JNI_GetEnv`) in `FMOD_OS_Output_GetDefault` / `FMOD_OS_Init` and fails with FMOD_RESULT 28 otherwise. Fix: EverestPatch Harmony prefix on `Celeste.Audio.Init` that calls SDL's `SDL_AndroidGetJNIEnv()` (attach if needed, SDL detaches on thread exit).
test: DONE - revert-and-reconfirm on device (original EverestPatch.dll -> bug returns; fixed DLL / final APK with bundled patch 1.0.1 -> Everest welcome screen, AudioTrack started).
expecting: user confirms Celeste/Everest now launches to the Everest welcome/title screen in the real workflow.
next_action: awaiting human verification (checkpoint returned to the orchestrator). On "confirmed fixed": archive session (move to resolved/, commit policy per user, append KB entry with the Prevention block above). Device state restored: probe removed, game_info.json restored, APK copied to C:/Users/guina/Downloads/app-arm64-v8a-debug.apk.

reasoning_checkpoint_fmod:
  hypothesis: "Studio.System.initialize returns ERR_INTERNAL because Audio.Init runs on a CoreCLR-created native thread that is not attached to the JVM, so FMOD_JNI_GetEnv fails inside the Android output/OS init"
  confirming_evidence:
    - "FMOD L-lib log (DllImport redirect probe): `E/fmod FMOD_JNI_GetEnv : Native threads must be attached to the Java virtual machine...` immediately followed by `fmod_os_output.cpp(50)` and `fmod_os_misc.cpp(63)` FMOD_RESULT = 28 bubbling to `fmod_studio_impl.cpp(4082)`"
    - "Control: identical FMOD low-level System_Create/Init (32 and 1024 channels; default/OpenSL/AudioTrack outputs) from the JVM-attached startup-hook thread returns OK on the same device with the same libs"
    - "Header version == library version == 1.10.14 (0x00011014) so no version mismatch"
    - "With the SDL_AndroidGetJNIEnv attach prefix, Audio.Init succeeds (AUDIO LOAD 830 ms), Everest shows 'Welcome to Everest!' and an AudioTrack of the game pid is in state started"
  falsification_test: "If attaching the thread did not matter, the original EverestPatch.dll and the fixed one would behave the same; they do not (original: ERR_INTERNAL + SIGABRT/CrashReportActivity at 21:05, fixed: title screen at 21:03)"
  fix_rationale: "Removes the actual missing precondition (JVM-attached calling thread) at the single call site, reusing SDL's existing attach-and-auto-detach helper and the existing EverestPatch Harmony patch point; nothing else in the launcher/FMOD setup is changed"
  blind_spots: "Other FMOD entry points called from unattached threads (e.g. Audio.Unload / mod threads) are not patched - none failed in the run; FMOD still defaults to AudioTrack output because org.fmod.FMOD.init(context) is never called (higher latency than OpenSL, not an error); only verified on one device (SM-A266M, Android 16)"
  candidate_causes:
    - "code/environment: calling thread not attached to the JVM (confirmed)"
    - "config: FMOD version mismatch / init flags / channels / output type (eliminated by the low-level control + version log)"
    - "environment: 16 KB page alignment (eliminated: 4 KB device, libs 64 KB-aligned)"
    - "data: bank paths/files (eliminated: banks load once the thread is attached)"
  and_gate: "no - a single missing precondition; the identical call succeeds from an attached thread with the same libs/flags/data"

reasoning_checkpoint:
  hypothesis: "x64-only Steamworks.NET.dll fails to load on arm64 during JIT of BOOT.Main; the MonoMod JIT hook turns that into std::terminate (SIGABRT); and the launcher never reads Fishnet's native log, so nothing is shown"
  confirming_evidence:
    - "PE header of Steamworks.NET.dll is machine 0x8664 IL-only; CoreCLR error text 'assembly architecture is not compatible' observed with patches disabled"
    - "Relabelling to 0xAA64 removes the abort on device, and the launcher fix (AssemblyPatcher) does the same end-to-end with the original DLL restored"
    - "CrashReportActivity displays the native abort after the monitor change"
  falsification_test: "Original x64 DLL + AssemblyPatcher active would still abort (it does not)"
  fix_rationale: "Relabelling the machine field fixes the actual rejected-image condition; GameExitMonitor fixes the missing-report path for any native crash, not only this one"
  blind_spots: "Other x64-only assemblies in nested directories (only top-level *.dll are scanned); mixed-mode/R2R x64 images are deliberately skipped; Steam API stand-in not implemented"
  candidate_causes:
    - "code: x64 managed assembly + JIT hook unwinding (confirmed)"
    - "environment: W^X/doublemapper (eliminated)"
    - "config: EverestPatch/Harmony patch (eliminated)"
  and_gate: "yes - two independent conditions (x64-only assembly AND the JIT hook that converts the load failure into std::terminate); fixing the first removes the symptom, the second remains a latent risk for other EE exceptions during JIT"

## Evidence

- timestamp: 2026-12-03 — Full native crash log copied to `.planning/debug/celeste-everest-crash-native.log` (2269 lines; tail contains the DOTNET logcat).
  - Backtrace: `#00 libc abort` <- `#01,#02 libcoreclr.so` <- `#03-#06 libclrjit.so` <- `#07 /memfd:doublemapper (jitted code)`. Abort occurs inside JIT compilation.
  - Last managed log lines: ConsolePatch applied (incl. `PosixSignalRegistration.Create` patched), then `[StartupHook] EverestPatch DOTNET_STARTUP_HOOKS executing...`, `[EverestPatch] BOOT.SetupNativeLibPaths patch applied successfully!`, `[StartupHook] EverestPatch.Patcher.Initialize returned: 0`, then ~5ms later `libc++abi: terminating`.
  - Abort message field reads `Access denied finding property "vendor.perf.ems.egg"` (probably a stale/unrelated libc abort-message buffer; treat with caution).
  - Open fds include `files/patches/com.app.ralaunch.everest.fix/EverestPatch.dll`, Celeste.dll, FNA.dll, MonoMod.*.dll from the Everest game dir.
- timestamp: 2026-12-03 — Older crash logs (19:10, 19:24) show identical backtrace and identical last log line → deterministic.

- timestamp: 2026-12-03 — Defect B (no error shown) root cause confirmed by code reading. Existing reporting path: `GamePresenter.onGameExit` -> `GameActivitySdl2.showCrashReport` -> `CrashReportActivity` (non-zero exit code returned by `GameLauncher.launchDotNetAssembly`), and `ErrorHandler` (Java uncaught exceptions). A native abort (SIGABRT from CoreCLR `std::terminate`) kills the entire `:game` process, so neither path runs; the main process (`MainActivityCompose`) never checks for it. Fishnet only writes `files/crash_logs/native_*.log`; nothing reads it back.
- timestamp: 2026-12-03 — Installed app on device is a DEBUGGABLE build (dumpsys flags=DEBUGGABLE), so `adb install -r` of a locally built debug APK keeps app data. Game's runtimeconfig requests net8.0 (Microsoft.NETCore.App 8.0.0); launcher forces 10.0.4 via DOTNET_ROLL_FORWARD=LatestMajor (per-game override shows 10.0.4; only 10.0.4 installed in files/runtimes/dotnet). Entry assembly Celeste.dll (Everest, MonoMod/Harmony detour of BOOT.SetupNativeLibPaths by EverestPatch).
- timestamp: 2026-12-03 — JitDisasmSummary (TEMP-DEBUG line already in working-tree CoreCLRConfig.kt) shows the last successfully JIT-compiled method is `MonoMod.Utils.DynamicMethodDefinition:Celeste.Mod.BOOT.SetupNativeLibPaths_Patch1()` (#2149) followed ~5 ms later by abort => the abort happens while JIT-compiling the NEXT method after the startup hooks (entry point / first BOOT.Main code), not inside the hooks.

## Fix applied for defect B (launcher side)

- New `core/error/service/GameExitMonitor.kt` (+ `NativeCrashLogParser.kt`, `core/error/model/GameCrashReport.kt`): `:game` process writes `files/game_session.json` (pid/start) in `GameActivitySdl2.onCreate`, removes it in `onDestroy` and in `ErrorHandler` after it already showed a Java crash. `MainActivityCompose.onResume` calls `consumeAbnormalExit()`: stale marker + dead game pid => parse the pid-matching Fishnet `native_*.log` (fallback: `ApplicationExitInfo` CRASH/CRASH_NATIVE/INIT_FAILURE/EXIT_SELF!=0) and open the existing `CrashReportActivity` with signal, reason (e.g. `libc++abi: terminating`), backtrace and logcat tail. Registered in Koin (`AppModule`). Unit tests: `NativeCrashLogParserTest` (6 pass).

- timestamp: 2026-12-03 — Defect A root cause. Experiments on device (debug build, probe startup hook + `COREHOST_TRACE`): the first method JIT-compiled after the startup hooks is `Celeste.Mod.BOOT.Main`, whose IL references `Steamworks.NET`. Everest's `Steamworks.NET.dll` (2024.8.0.0) is a PE32+ AMD64, IL-only (x64-targeted) image; CoreCLR on arm64 refuses to load it (`The assembly architecture is not compatible with the current process architecture`, surfaced as FileNotFoundException). That load failure happens inside `compileMethod`. MonoMod's JIT hook (installed by ConsolePatch/EverestPatch via MonoMod.Core detours, `OnMethodCompiled`) puts a managed frame between the JIT and the EE, so the C++ exception thrown by the EE cannot unwind through it -> `std::terminate` -> `libc++abi: terminating` -> SIGABRT. With the patches disabled the same load failure shows up as a plain managed `E DOTNET: Unhandled exception. System.IO.FileNotFoundException ...` + `F DOTNET: Aborting process.`
- timestamp: 2026-12-03 — Confirmation: relabelling the COFF machine field 0x8664 -> 0xAA64 in `Steamworks.NET.dll` on the device (same trick the SMAPI install plugin already used) removes the abort; game then proceeds to Celeste `orig_Main`.
- timestamp: 2026-12-03 — End-to-end verification through the real launcher path with the ORIGINAL x64 `Steamworks.NET.dll` restored (md5 997180a7...): logcat shows `AssemblyPatcher: Re-labelled x64-only managed assembly as ARM64: Steamworks.NET.dll`, no `libc++abi: terminating`, no Fishnet log, game runs ~1.5 s of Everest startup (2451 JIT'd methods vs ~2150 before).
- timestamp: 2026-12-03 — NEXT BLOCKER (not part of the JIT abort): Celeste `orig_Main` calls `Steamworks.SteamAPI.RestartAppIfNecessary` -> `DllNotFoundException: libsteam_api64` (dlopen failed in runtime dir, game dir, system) -> Everest logs the error, tries to open errorLog.txt (Win32Exception) and exits cleanly with code 0 (`Exiting Celeste process`, Zygote `exited cleanly (0)`). The launcher therefore only shows the "game completed successfully" toast (exit 0 path in `GamePresenter.onGameExit`). Needs a Steam API stand-in for Celeste (see Resolution.remaining).

- timestamp: 2026-12-03 (resumed session) — User verified "Ainda crasha sem aviso": Celeste dies with `DllNotFoundException steam_api64` and exits with code 0, so no report is shown. User chose "extend SteamPatch" for the Steam API and "yes, handle" for exit-code-0 failures.
- timestamp: 2026-12-03 — SteamPatch extended to Everest: `NativeBridge.AppId` resolves per game (tModLoader.dll -> 1281930, Celeste.dll -> 504230, else 105600); bridge answers `ISteamApps_GetCurrentGameLanguage`/`GetAvailableGameLanguages` ("english"); `SteamFilePatcher.FindTmlRoot` stops at the game root when `Celeste.dll` is there (first smoke test walked up to the tML sandbox's `tModLoader.dll`); rewritten assembly is kept ARM64 on arm64 processes; patch version 1.0.3, targetGames now includes `Everest`. Smoke test program: 38/38 checks (RestartAppIfNecessary false, Init true, language "english", RunCallbacks). Asset zip rebuilt via `patches/SteamPatch/build.ps1`.
- timestamp: 2026-12-03 — Found: `StartupHook` did `Console.SetOut(StreamWriter(OpenStandardOutput()))`, which drops ALL managed console output on Android (the `[SteamPatch]`/`[Everest]` lines vanished once the patch was enabled). Now skipped on Android (`!OperatingSystem.IsAndroid()`).
- timestamp: 2026-12-03 — Verified on device with the patch enabled: `[SteamPatch] ... Steamworks.NET.dll` rewritten, `[bridge] SteamInternal_SteamAPI_Init -> OK`; Celeste no longer stops at Steam.
- timestamp: 2026-12-03 — NEW BLOCKER after Steam: `Celeste.Audio.Init` -> `FMOD.Studio.System.initialize` returns `ERR_INTERNAL` (~7 ms, no FMOD logs) -> `System.Exception: FMOD Failed: ERR_INTERNAL` -> Everest `ErrorLog.Write` -> `ErrorLog.Open()` fails on Android (`Process.Start` Win32Exception 2) -> on that non-main thread the Win32Exception is unhandled -> SIGABRT. Java `org.fmod.FMOD.init(activity)` was tried (init/close + debug log): Java side is OK but the failure persists, edits reverted. Hypotheses not verified: libs not 16 KB-aligned on the Android 16 device (Samsung "Compatibilidade de apps Android" dialog), debuggable build/CheckJNI, FMOD version mismatch.
- timestamp: 2026-12-03 — Exit-code-0 silent failure handling: `SilentFailureEvidence` (pure Kotlin) scans the game's `DOTNET` logcat tag and Celeste's Monocle `errorLog.txt` for fatal evidence. `GameExitMonitor` now also reports a stale marker whose process ended with EXIT_SELF status 0 (or unknown exit info) when such evidence exists; `GamePresenter.onGameExit` runs the same check for exit code 0 and shows `CrashReportActivity` instead of the success toast. Verified on device: reproduced the DllNotFoundException/exit(0) case (patch disabled, original Steamworks.NET restored) -> CrashReportActivity shows the exception and "Exit Code: 0"; abort case now also shows the oldest errorLog entry (FMOD failure) as root cause. Final APK installed and checked: top resumed activity is `CrashReportActivity` after the FMOD abort.
- timestamp: 2026-12-03 — Unit tests: `SilentFailureEvidenceTest` 17/17, `NativeCrashLogParserTest` 7/7, `AssemblyPatcherArm64Test` 9/9. One unrelated pre-existing failure: `AndroidFileLoggerTest.rawLineWriterUsesConfiguredFileWithoutReformatting` (Windows CRLF), not touched.

## Checkpoint answer (2026-12-03, relayed by the orchestrator)

- User verified the earlier items as done: no-error-shown fix (GameExitMonitor), x64 assembly relabel, SteamPatch extension to Everest, exit-code-0 reporting. The orchestrator confirmed `CrashReportActivity` appeared on the device at 20:46.
- User decision: "Sim, investigar FMOD" -> open the FMOD sub-investigation below.

## FMOD sub-investigation

goal: find_and_fix
scope: `Celeste.Audio.Init` -> `FMOD.Studio.System.initialize` returns `ERR_INTERNAL` after ~7 ms with no FMOD logs. Make Celeste reach the title screen.
known: Java `org.fmod.FMOD.init(activity)` called explicitly did not help (edits reverted).
suspects (all unverified): libs not 16 KB-aligned (Android 16 / SDK 36 Samsung a26xs arm64, compat dialog shown); debuggable build / CheckJNI; FMOD version mismatch (Celeste FMOD Studio 1.10.x wrapper vs libfmod/libfmodstudio shipped by launcher); output plugin / AAudio / OpenSL failure; bank paths (Content/FMOD/Desktop); `initialize` flags (LIVEUPDATE, socket); channel/sample-rate settings; JNI_OnLoad not run (libfmod must be loaded via Java `System.loadLibrary` in `:game`).
constraints: do not commit; leave unrelated WIP and the `CoreCLRConfig.kt` TEMP-DEBUG line; revert any probe edits; adb install -r OK; copy final APK to C:/Users/guina/Downloads; JDK 21; do not delete device files without asking.

### FMOD evidence

- 2026-12-03 21:00 (FMOD session start) Device facts: `getconf PAGE_SIZE` = 4096 (Samsung SM-A266M, Android 16) -> 16 KB page-size problem is impossible on this device. All four `libfmod*.so` in `app/src/main/jniLibs/arm64-v8a` have PT_LOAD p_align = 0x10000 (64 KB) anyway, so they are also 16 KB-compatible. Suspect "16 KB alignment" ELIMINATED.
- Launcher side: `GameLauncher.init` Java-loads `fmodL, fmod, fmodstudioL, fmodstudio` (JNI_OnLoad runs; logcat `nativeloader: Load ... libfmod*.so ... ok`, no UnsatisfiedLinkError). `external/libs/fmod.jar` is an `implementation(files(...))` dep (org.fmod.* in the dex). libfmod.so exports JNI_OnLoad + `Java_org_fmod_MediaCodec_*`; libfmodL strings show Android output backends are OpenSL ES + AudioTrack only (no AAudio) => this is FMOD 1.10.x.
- Celeste wrapper (Everest `Audio.Init`, Celeste.dll pulled from the device): `FMOD.Studio.System.create` OK, then `system.initialize(1024, NORMAL|LIVEUPDATE?, FMOD.INITFLAGS.NORMAL, IntPtr.Zero)` -> ERR_INTERNAL ~5 ms later; DllImport names are `fmod` / `fmodstudio` (non-L libs, so no FMOD logging). `FMOD_SDL_Register` only runs when `SDL_GetPlatform()=="Linux"` (not on Android). Game process is debuggable => `-Xcheck:jni` is late-enabled (logcat line).
- ROOT CAUSE EVIDENCE (probe run 20:58, FMOD L libs via DllImport redirect, logcat tag `fmod`): the L libs report `System::create : Header version = 1.10.14. Current version = 1.10.14.` (wrapper VERSION.number == lib version == 0x00011014 -> version mismatch ELIMINATED), then `Manager::init : maxchannels = 1024 studioflags = 00000000 flags 00000000`, then `E/fmod FMOD_JNI_GetEnv : Native threads must be attached to the Java virtual machine, please call JavaVM::AttachCurrentThread before invocation.` followed by `fmod_os_output.cpp(50) [LOG] FMOD_RESULT = 28` (twice: once from `FMOD_OS_Output_GetDefault`, once from `FMOD_OS_Init` at fmod_os_misc.cpp(63)) which bubbles up as `fmod_studio_impl.cpp(4082) FMOD_RESULT = 28` = ERR_INTERNAL.
- Control experiment (same probe, same device, same libs): the identical FMOD low-level `System_Create/Init` (maxchannels 32 and 1024; default, OpenSL ES and AudioTrack outputs; all OK, ~30-200 ms each) called from the startup-hook thread (a JVM-attached thread, JNI-created) succeeds, with only the harmless warning `org.fmod.FMOD.init() has not been called from Java, defaulting to AudioTrack output`. Celeste calls `Audio.Init` from its loader worker thread (RunThread, a native thread created by CoreCLR, never attached to the JVM) -> FMOD cannot get a JNIEnv -> ERR_INTERNAL. Hypotheses "16 KB alignment", "FMOD version mismatch", "bank paths/channels/flags", "output plugin" are therefore eliminated; the discriminating variable is the JVM attachment of the calling thread.
- Probe plan (done): temporary startup-hook patch `com.app.ralaunch.dbgprobe` (scratchpad `probe/`, pushed to the device patches dir) that (a) enables `FMOD_Debug_Initialize` on the L libs, (b) calls FMOD low-level `System_Create/Init` directly with OpenSL ES / AudioTrack outputs, (c) redirects Celeste's DllImports to `libfmodL.so`/`libfmodstudioL.so` so the real `Audio.Init` produces FMOD logs. Probe artifacts lived only in the scratchpad + `files/patches/com.app.ralaunch.dbgprobe` on the device (REMOVED: patch dir, `files/fmodprobe.log`, `/data/local/tmp` copies).
- 21:01 Fix experiment (EverestPatch with the `SDL_AndroidGetJNIEnv` Harmony prefix on `Celeste.Audio.Init`, still with the L-lib redirect probe): `Audio.Init` passes, `AUDIO LOAD: 37946ms` (slow only because the L libs log every allocation), GFX/MTN/DIA/LEVELS loaded, game keeps running.
- 21:02 Real configuration (probe removed, non-L libs): `[EverestPatch] Attached Celeste.Audio.Init thread to the JVM`, `AUDIO LOAD: 830ms`, `DONE LOADING (in 5343ms)`, screenshot shows Everest's "Welcome to Everest!" screen, `dumpsys audio` lists an `android.media.AudioTrack` of the game pid in state `started` (FMOD output alive). Only exception in the log is the pre-existing, handled `DllNotFoundException discord_game_sdk` (Discord rich presence).
- 21:05 Revert-and-reconfirm: original `EverestPatch.dll` (md5 4faeb6ce...) restored on the device -> `FMOD Failed: ERR_INTERNAL`, SIGABRT, `CrashReportActivity` shown (bug returns).
- 21:06 Final APK (`:app:assembleDebug`, JDK 21, asset zip md5 ce0dd7bb... verified inside the APK) installed with `adb install -r`: `PatchManager: 检测到补丁更新: com.app.ralaunch.everest.fix (1.0.0 -> 1.0.1)`, then the same success sequence (`Attached ... JVM`, `AUDIO LOAD: 861ms`), Everest welcome screen shown again after dismissing the Samsung debuggable/16 KB compatibility dialog (advisory only: lists libFAudio_sdl2/libFNA3D_sdl2/libSkiaSharp/... with 4 KB segment alignment - NOT the FMOD libs and not related to this failure).

## Eliminated

- hypothesis: (FMOD) the shipped FMOD libs are not 16 KB-aligned / the device uses 16 KB pages
  evidence: device `getconf PAGE_SIZE` = 4096; libfmod/libfmodL/libfmodstudio/libfmodstudioL all have PT_LOAD p_align 0x10000; the same libs initialize fine from an attached thread.
  timestamp: 2026-12-03
- hypothesis: (FMOD) header/library version mismatch
  evidence: FMOD log `Header version = 1.10.14. Current version = 1.10.14.`; wrapper `FMOD.VERSION.number` = 0x00011014 = `FMOD_System_GetVersion` of the library.
  timestamp: 2026-12-03
- hypothesis: (FMOD) bad `initialize` arguments (maxchannels 1024, flags), output plugin (OpenSL ES / AudioTrack) or bank files
  evidence: low-level `System_Init` with 32 and 1024 channels and default/OpenSL/AudioTrack outputs returns OK on an attached thread; after the thread fix the same Celeste call loads all six banks (AUDIO LOAD 830 ms).
  timestamp: 2026-12-03
- hypothesis: (FMOD) debuggable build / CheckJNI (`-Xcheck:jni` late-enabled) causes the failure
  evidence: the same debuggable process initializes FMOD fine from an attached thread and from Celeste once the thread is attached.
  timestamp: 2026-12-03
- hypothesis: Java-side FMOD initialization (`org.fmod.FMOD.init`) is missing and causes the `ERR_INTERNAL`
  evidence: calling `FMOD.init(activity)` explicitly before the game starts (with a debug log) succeeded and the native `Studio.System.initialize` still returned `ERR_INTERNAL`; edits reverted.
  timestamp: 2026-12-03

- hypothesis: W^X / doublemapper (`DOTNET_EnableWriteXorExecute`) causes the JIT abort
  evidence: backtrace only shows jitted code living in `/memfd:doublemapper` as a normal consequence of W^X; disabling W^X did not change the abort; real cause is the managed JIT hook frame + failing assembly load (see Evidence).
  timestamp: 2026-12-03
- hypothesis: EverestPatch (Harmony patch of `BOOT.SetupNativeLibPaths`) is what breaks
  evidence: the patch applies successfully (`SetupNativeLibPaths_Patch1` JIT'd just before the abort); with only the arch relabel (patches unchanged) the abort disappears.
  timestamp: 2026-12-03

## Resolution

root_cause: (A) Everest ships `Steamworks.NET.dll` as x64-only (AMD64 PE32+) IL-only assembly. On arm64 CoreCLR the load fails during JIT of `Celeste.Mod.BOOT.Main`; because MonoMod's JIT hook (installed by the ConsolePatch/EverestPatch startup hooks) sits between the JIT and the EE, the C++ exception cannot be unwound and the process dies with `std::terminate` (SIGABRT, `libc++abi: terminating`) instead of a managed exception. (B) A native abort kills the whole `:game` process, so neither `GamePresenter.onGameExit` nor `ErrorHandler` (both in-process) ever ran, and the main process never looked at Fishnet's `native_*.log`.
fix: (B) `GameExitMonitor` + `NativeCrashLogParser` + `GameCrashReport` (core/error): `:game` writes `files/game_session.json` on start and clears it on clean exit / after its own crash report; the launcher process, on `MainActivityCompose.onResume`, detects a stale marker with a dead pid, builds a report from the pid-matching Fishnet log (fallback ApplicationExitInfo) and opens the existing `CrashReportActivity`. (A) `AssemblyPatcher.ensureArm64CompatibleAssemblies` / `patchPeMachineToArm64` relabel x64-only, IL-only, non-R2R managed DLLs (top-level `*.dll` of the game dir) as ARM64 before launch (called from `GameLauncher.launchDotNetAssembly`); `SmapiInstallPlugin` now delegates to the same helper (was a private byte flip).
verification: Defect B verified on device (CrashReportActivity shown after real SIGABRT, with signal/`libc++abi: terminating`/backtrace). Defect A verified on device through the real launch path with the original x64 `Steamworks.NET.dll` (log line `Re-labelled x64-only managed assembly...`, no abort). Unit tests: `NativeCrashLogParserTest` 7/7, `AssemblyPatcherArm64Test` 9/9 (`:app:testDebugUnitTest --offline`). Debug APK built (JDK 21) and installed with `adb install -r`; copy in `C:\Users\guina\Downloads\app-arm64-v8a-debug.apk`.
update (resumed session): (C) Steam: SteamPatch/RAL.SteamBridge extended to Everest/Celeste (AppID 504230, language "english", ARM64-preserving rewrite, patch 1.0.3, asset zip rebuilt); SteamPatch no longer swallows Android console output. (D) Exit-code-0 fatal failures: `SilentFailureEvidence` + `GameExitMonitor` (launcher side, stale marker + EXIT_SELF 0) + `GamePresenter.onGameExit` (in-process) show `CrashReportActivity` with the exception instead of the "completed" toast; abort reports also include the game's root-cause errorLog entry. Verified on device and with unit tests (see Evidence).
update 2 (FMOD sub-investigation): (E) FMOD `Studio.System.initialize` ERR_INTERNAL. root_cause_E: Celeste/Everest calls `Celeste.Audio.Init` from its loader worker thread (`RunThread`), a native thread created by CoreCLR that is not attached to the JVM. FMOD 1.10.14 on Android needs a `JNIEnv` while initializing the output/OS layer (`FMOD_OS_Output_GetDefault`, `FMOD_OS_Init`); `FMOD_JNI_GetEnv` fails ("Native threads must be attached to the Java virtual machine"), producing FMOD_RESULT 28 (ERR_INTERNAL) that bubbles up through `fmod_studio_impl.cpp`. The identical FMOD init from a JVM-attached thread succeeds with the same libs/flags/data. fix_E: `patches/EverestPatch/Patcher.cs` gains `CelesteAudioInitHarmonyPatch` + `CelesteAudioInit_Prefix`, a Harmony prefix on `Celeste.Audio.Init` that P/Invokes SDL's `SDL_AndroidGetJNIEnv()` (attaches the calling thread to the JVM if needed; SDL's TLS destructor detaches it on thread exit, logcat shows `DetachThreadFromJNI`), guarded by try/catch so it can never block audio init. `patches/EverestPatch/patch.json` bumped 1.0.0 -> 1.0.1 (and description) and the bundled asset `app/src/main/assets/patches/com.app.ralaunch.everest.fix.zip` rebuilt (EverestPatch.dll + patch.json) so `PatchManager` auto-updates installed copies.
verification_E:
  target_test: { result: pass, note: "no automated test exists for an on-device JNI attach; the recorded manual repro (launch Celeste via the launcher, read logcat) was used as the driving repro: before = ERR_INTERNAL + SIGABRT, after = Everest welcome screen" }
  mutation_check: { result: skipped, reason_if_skipped: "no Stryker/mutation tooling for this C# startup-hook patch; the revert-and-reconfirm below is the discriminating check" }
  no_op_deletion: { result: pass, deletion_justified_by_rca: false, note: "diff is additive only (+64 lines Patcher.cs, version/description in patch.json, rebuilt zip)" }
  adjacent_tests: { result: skipped, suites_run: [], reason: "no Kotlin/Java/native code changed in this sub-investigation; the only app-visible change is the bundled patch zip. Existing Kotlin suites from the earlier fixes were not re-run (unchanged files)" }
  revert_and_reconfirm: { result: pass, bug_returned_on_revert: true, fixed_on_reapply: true, note: "original EverestPatch.dll (md5 4faeb6ce...) -> ERR_INTERNAL/SIGABRT/CrashReportActivity at 21:05; fixed DLL / final APK with bundled 1.0.1 -> title screen at 21:02 and 21:06" }
  guardrail_verdict: accepted
why_not_caught: no gate existed for this class (needs a real Android process with a CoreCLR-created thread; the launcher has no on-device FMOD/Everest smoke test, and the upstream Everest adaptation only exercised the code on threads that happened to be JVM-attached).
recurrence_guard: (1) logcat marker `[EverestPatch] Attached Celeste.Audio.Init thread to the JVM (FMOD needs a JNIEnv).` / `Celeste.Audio.Init patch applied successfully!` (absence = regression); (2) the launcher's own crash-report pipeline (`GameExitMonitor`/`SilentFailureEvidence`) now surfaces any recurrence of `FMOD Failed: ERR_INTERNAL` instead of a silent exit; (3) knowledge-base entry at archive time. No automated test was added (explicitly: none feasible without an Android device).
remaining: (a) FMOD runs on its default AudioTrack output (`org.fmod.FMOD.init(context)` is never called, FMOD logs `defaulting to AudioTrack output` and `AssetManager will be unavailable`): works, higher latency than OpenSL ES; optional follow-up, not required for the title screen. (b) Not verified beyond Everest's welcome screen (selecting an option there would write Everest settings, so it was left untouched); only one device (SM-A266M, Android 16) tested. (c) Separate, non-blocking hygiene item: Samsung's compatibility dialog lists app libs with 4 KB PT_LOAD alignment (libFAudio_sdl2, libFNA3D_sdl2, libSkiaSharp, libMonoPosixHelper, libfontconfig, libgdiplus, libhardware, liblwjgl_lz4, libmobileglues, libspirv-cross-c-shared, libsync) - unrelated to FMOD and to this crash (device pages are 4 KB). (d) `CoreCLRConfig.kt` still carries the uncommitted `DOTNET_JitDisasmSummary` `TEMP-DEBUG` line (pre-existing WIP, not touched); SteamPatch still loads embedded SteamKit2 for Celeste (1-2 s extra). Nothing is committed.
files_changed:
  - app/src/main/java/com/app/ralaunch/core/error/model/GameCrashReport.kt (new)
  - app/src/main/java/com/app/ralaunch/core/error/service/NativeCrashLogParser.kt (new)
  - app/src/main/java/com/app/ralaunch/core/error/service/GameExitMonitor.kt (new)
  - app/src/main/java/com/app/ralaunch/core/error/ErrorHandler.kt
  - app/src/main/java/com/app/ralaunch/core/di/AppModule.kt
  - app/src/main/java/com/app/ralaunch/feature/game/ui/sdl2/GameActivitySdl2.kt
  - app/src/main/java/com/app/ralaunch/feature/main/ui/MainActivityCompose.kt
  - app/src/main/java/com/app/ralaunch/core/platform/runtime/AssemblyPatcher.kt
  - app/src/main/java/com/app/ralaunch/core/platform/runtime/GameLauncher.kt
  - app/src/main/java/com/app/ralaunch/feature/installer/plugins/SmapiInstallPlugin.kt
  - app/src/test/java/com/app/ralaunch/core/error/service/NativeCrashLogParserTest.kt (new)
  - app/src/test/java/com/app/ralaunch/core/platform/runtime/AssemblyPatcherArm64Test.kt (new)
  - app/src/main/java/com/app/ralaunch/core/error/service/SilentFailureEvidence.kt (new)
  - app/src/test/java/com/app/ralaunch/core/error/service/SilentFailureEvidenceTest.kt (new)
  - app/src/main/java/com/app/ralaunch/feature/game/legacy/GamePresenter.kt
  - patches/SteamPatch/Source/RAL.SteamBridge/NativeBridge.cs
  - patches/SteamPatch/Source/SteamPatch/SteamFilePatcher.cs
  - patches/SteamPatch/Source/SteamPatch/StartupHook.cs
  - patches/SteamPatch/patch.json
  - patches/SteamPatch/Tests/Program.cs
  - app/src/main/assets/patches/com.app.ralaunch.tmodloader.steam.zip (rebuilt)
  - patches/EverestPatch/Patcher.cs (FMOD fix: SDL_AndroidGetJNIEnv attach prefix on Celeste.Audio.Init)
  - patches/EverestPatch/patch.json (version 1.0.1, description)
  - app/src/main/assets/patches/com.app.ralaunch.everest.fix.zip (rebuilt: EverestPatch.dll + patch.json 1.0.1)
