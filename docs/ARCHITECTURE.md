# Vibra — Architecture

Vibra is an independent Android music client built on top of
[ArchiveTune](https://github.com/rukamori/ArchiveTune) (GPL-3.0). It keeps the underlying
playback, streaming, and Room library engine under `moe.rukamori.archivetune.*` while
implementing its presentation layer and v2 feature subsystems under `app.vibra.*`.

## Module layout (`settings.gradle.kts`)

```text
:app                  Android application (app.vibra.* + moe.rukamori.archivetune.*)
:core                 InnerTube / streaming client, parsers, shared models
:lyrics:*             Lyrics provider modules:
                        kugou, lrclib, simpmusic, paxsenix, betterlyrics, unison, youlyplus
:lastfm               Last.fm API integration
:shazamkit            Audio recognition client
:spotifycore          Spotify API & sync core
:morideobfuscator     Stream deobfuscation helper
:module-bridge        Bridge contracts for external audio/source modules
:baselineprofile      Optional Macrobenchmark module (-PenableBaselineProfiles=true)
```

## Package layout (`:app`)

```text
app.vibra.*
├── ui/
│   ├── shell/        VibraAppShell (NavHost, BottomScrimOverlayHost, overlays)
│   ├── dock/         VibraDock & VibraDockState (profile · mini-player · search)
│   ├── player/       VibraPlayerSheet, queue, lyrics, NowPlaying snapshot adapter
│   ├── detail/       VibraMediaDetailScaffold, VibraArtistDetail (shared detail chrome)
│   ├── home/         Home views (Vibra For You / Classic)
│   ├── library/      Habit-ordered library views
│   ├── profile/      Profile, edit mode, stats views
│   ├── search/       VibraSearchLayer (in-shell search overlay)
│   ├── blocks/       Home/library/profile block system
│   ├── components/   VibraSharedBlurLayer, VibraCollapsibleHeaderState, VibraGlass,
│   │                 VibraModalHost, VibraBrandLoaderController, artwork, marquee, top bar
│   ├── motion/       VibraMotion, Liquid, LiquidSheet, LiquidMorphShape, ExpansionMotion,
│   │                 TapBounce, PlaybackSpin, ReorderWobble, VibraNavTransitions, LiquidGoo
│   ├── haptics/      VibraHaptics (semantic haptic vocabulary)
│   ├── navigation/   VibraItemActions (unified open/play/menu policy)
│   ├── theme/        VibraColors, typography (Google Sans Flex), dimensions, shapes
│   └── onboarding/ lyrics/ mood/ settings/ state/ qa/
├── algo/             Recommendation engine (AlgoEngine, AlgoPrefs, AlgoTuning)
├── dj/               Auto DJ & transition planner (DjTransitionPlanner,
│                     DjCompatibilityScorer, AudioWindowDecoder, CachePreWarmer)
├── spotify/          Bilateral Spotify sync & fusion (SpotifySyncEngine,
│                     SpotifySyncWorker, SpotifyLibraryFusion, SpotifyOutboxDrainer)
├── modules/          External modules/addons runtime (core, di, http, mochy, quickjs,
│                     security, ui)
├── update/           In-app GitHub releases updater (VibraUpdates, VibraRelease,
│                     VibraInstaller)
└── backup/ cache/ canvas/ diagnostics/ domain/ home/ hybrid/ library/ login/
    metadata/ mood/ network/ performance/ playback/ player/ power/ search/
    startup/ stats/ upcoming/

moe.rukamori.archivetune.*  (engine — kept intact)
├── playback/         MusicService (Media3), PlayerConnection, queues, downloads, caching
├── db/               Room MusicDatabase & DAOs
├── viewmodels/       Hilt ViewModels shared across engine and Vibra screens
├── ui/               Inherited screens, menus, and dialogs (settings, legacy flows)
└── about/ ai/ androidauto/ auth/ backup/ cast/ constants/ di/ downloads/ equalizer/
    library/ localmedia/ lyrics/ network/ playlist*/ podcast/ repository/ scrobbling/
    search/ settings/ sponsorblock/ spotify/ storage/ utils/ widget/
```

## App frame (`MainActivity` → `VibraAppShell`)

`MainActivity` manages service binding (`PlayerConnection`), intents/deep links, backup
restore, onboarding, haptic preference wrapping (`LocalHapticFeedback`), root frame-rate
hinting (`Modifier.preferredFrameRate`), `VibraBrandLoaderController`, and the root
`VibraModalHost`. Inside it, `VibraAppShell` composes:

```text
MainActivity
  ├─ VibraBrandLoaderController (cold-start choreography)
  ├─ VibraModalHost (in-window dialogs / sheets over modal backdrop)
  ├─ VibraAppShell
  │    ├─ VibraNavHost (NavHost: engine routes + Vibra routes, edge-to-edge)
  │    ├─ VibraSearchLayer (in-shell search overlay)
  │    ├─ BottomScrimOverlayHost (floating overlay host, e.g. profile filter chips)
  │    ├─ VibraDockHost / VibraDock (floating bottom dock)
  │    └─ VibraPlayerSheet (expands from the dock mini-player; owns player chrome blur)
  ├─ BottomSheetMenu (engine context menus)
  └─ NetworkStatusBanner
```

## Core architectural boundaries

1. **Single source of truth for playback:** `MusicService` (Media3) owns the player.
   `MainActivity` binds `PlayerConnection` and the UI consumes immutable snapshots
   (`NowPlaying`). Components do not keep independent copies of playback state.
2. **Reuse over duplication:** `app.vibra.*` calls engine ViewModels, DAOs, queues, and
   menus directly, sharing cross-cutting policies (`VibraItemActions`, `QueueReorder`,
   `SongDownloads`).
3. **Shared screen scaffolds:** Album/playlist detail screens share
   `VibraMediaDetailScaffold`; artist pages share `VibraArtistDetail`; collapsible heroes
   share `VibraCollapsibleHeaderState`.
4. **Shared blur ownership:** `VibraAppShell` owns `appSharedBlur` (`BottomStrip`),
   `searchBackdropBlur`, and `searchFeedSharedBlur` (`VibraSharedBlurLayer`), passing them
   down via `LocalVibraSharedBlur`. `VibraPlayerSheet` manages its own backdrop blur while
   open.
5. **Motion & haptics:** `VibraMotion`, `Liquid`, `LiquidSheet`, `ExpansionMotion`, and
   `VibraHaptics` centralize physics and semantic tactile feedback. (`LiquidGoo.kt` keeps
   `GooSurface` for goo/metaball rendering with a normal-blur shadow mask where used.)
6. **Subsystems (`algo/`, `dj/`, `spotify/`, `modules/`, `update/`):** Kept in dedicated
   `app.vibra.*` packages decoupled from UI composables.

## Project identity & build metadata

- `applicationId`: `vibra.music.com` (`versionName` `2.0.2`, `versionCode` `30`).
- Variants: `debug` adds `.debug` suffix; `-PvibraBeta=true`
  builds `vibra.music.com.beta` (`2.0.2-beta`, `versionCode` `30`, updater disabled);
  `benchmark` / `nonMinifiedBenchmark` add `.benchmark`; `nightly` adds `.nightly`.
- Kotlin namespace remains `moe.rukamori.archivetune` for the engine; new code lives in
  `app.vibra.*`.
- **In-app updater:** `app.vibra.update` reads `VIBRA_UPDATE_URL`, which defaults on
  standard `release` builds to `https://api.github.com/repos/progettarsi/vibra-music/releases/latest`.
  Legacy upstream `UPDATER_AVAILABLE` and `GATEKEEPER_ENABLED` flags remain `false`.
- **Build variants & tooling:** see [`SETUP.md`](SETUP.md).
- **Release signing & privacy:** upstream ArchiveTune keystore and hosted data server are
  not used.
