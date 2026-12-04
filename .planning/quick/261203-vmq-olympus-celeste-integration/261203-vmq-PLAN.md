---
quick_id: 261203-vmq
slug: olympus-celeste-integration
date: 2026-12-03
mode: quick
---

# Olympus integration for Celeste (Everest)

Goal: tapping Play on the Celeste (Everest) game opens an Olympus-style manager inside the
launcher (native Compose; the real Olympus is a desktop LÖVE2D + C# app with no Android port —
decision confirmed with the user). From it the user manages and downloads mods, updates or
changes the Everest version, and launches the game (always Everest; no vanilla toggle).

Backend: the same public services Olympus uses —
- Everest builds: `https://everestapi.github.io/everestupdater.txt` -> `.../everest-versions?supportsNativeBuilds=true`
- Mod browser: `https://maddie480.ovh/celeste/gamebanana-list|gamebanana-search|gamebanana-categories`
- Updates/dependencies: `https://maddie480.ovh/celeste/everest_update.yaml`
- Download mirror fallback: `https://celestemodupdater.0x0a.de/banana-mirror/<MirrorName>.zip`

## Task 1 — Olympus data/services (feature/olympus)
files: feature/olympus/model/*, feature/olympus/service/*, gradle (snakeyaml-engine), AndroidManifest
- OlympusApiClient: JSON/YAML fetch, downloads with progress + mirror fallback.
- EverestModsService: list `Mods/` (zip + dirs) with everest.yaml, enable/disable via
  `Mods/blacklist.txt`, delete, install with recursive dependency resolution, update check/apply.
- EverestVersionService: detect installed build (log.txt / own JSON marker), install build:
  download main zip, extract `main/`, MonoMod, run MiniInstaller in a separate `:tool` process
  (CoreCLR can be hosted once per process) via EverestMiniInstallerService.
verify: `:app:compileDebugKotlin`

## Task 2 — Olympus UI + routing
files: feature/olympus/vm/OlympusViewModel.kt, feature/olympus/ui/OlympusScreen.kt,
core/navigation (Screen.Olympus), feature/main (launch routing), Koin module, strings_olympus.xml
- Play on an Everest game navigates to Olympus; Olympus "Play" launches through the existing
  MainViewModel launch path.
- Tabs: Home (Everest status + Play), Installed mods, Download mods (GameBanana), Everest versions.
verify: `:app:assembleDebug`

## Task 3 — Device verification (ADB)
- Install APK, open Celeste -> Olympus, list/install a mod with dependencies, toggle/delete,
  check updates, list Everest versions, Play launches Everest and Everest loads the mod.
done: build succeeds and flows work on device.
