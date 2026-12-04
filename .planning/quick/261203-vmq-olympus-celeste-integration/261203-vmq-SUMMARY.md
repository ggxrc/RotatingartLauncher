---
slug: olympus-celeste-integration
date: 2026-12-03
status: complete
---

# Quick task 261203-vmq: Olympus integration for Celeste (Everest)

Launching "Celeste (Everest)" now opens a native Olympus screen (Compose) instead of starting the game.
From there the user manages mods, downloads mods from GameBanana, updates Everest and presses Play.

## What was built

- `feature/olympus/service/OlympusApiClient` — the same backend Olympus uses (maddie480.ovh `everest-versions`,
  `gamebanana-list` / `gamebanana-search` / `gamebanana-categories`, `everest_update.yaml`, 0x0a.de mirror),
  downloads with redirect handling, mirror fallback and `.part` files.
- `EverestModsService` — installed mods (zip + folder, everest.yaml), enable/disable via `blacklist.txt`,
  delete, update check/apply, install with recursive dependency resolution. Resolves the real Mods folder:
  with `EverestXDGFlag` Everest loads `$XDG_DATA_HOME/Everest/Mods` = `/storage/emulated/0/RALauncher/Everest/Mods`.
- `EverestVersionService` — Everest builds (native only), branch filter, install/reinstall: download → extract `main/`
  → MonoMod → MiniInstaller (same patch as the installer plugin) → `ral-olympus.json` state.
- `core/platform/runtime/dotnet/IsolatedDotNetToolService` — runs MiniInstaller in a `:dotnet_tool` process
  (CoreCLR can be started only once per process) and returns the exit code.
- `OlympusViewModel` + `OlympusScreen` — Home / Mods / Download mods / Everest tabs, mod details dialog,
  progress dialog with cancel, refresh on resume.
- Navigation: `Screen.Olympus`, `MainViewModel` routes Everest games to Olympus; Olympus' Play uses `LaunchGameDirectly`.
- Dependency: `org.snakeyaml:snakeyaml-engine:2.9`.

## Verified on device (Samsung, Android 16, via ADB)

- Launch → Olympus with "Everest 6722"; GameBanana browse/search/categories.
- Install Soaring Skies → CollabUtils2, CommunalHelper, FemtoHelper installed automatically; Play → "Loaded 6 modules".
- Disable FemtoHelper → Everest loads 4 modules; re-enable restores blacklist.txt.
- Fake outdated CollabUtils2 detected and updated; version shown correctly afterwards.
- Delete from UI; external changes picked up on resume.
- Everest reinstall 6722 (MiniInstaller in `:dotnet_tool`, exit 0), game boots afterwards.

## Deviations / limitations

- Project has no ROADMAP.md; quick task run without the roadmap gate.
- No xxHash verification of downloads (zip validity check only); no `everest://` one-click links;
  strings only in English (default locale).
