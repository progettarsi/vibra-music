# PERF_DEEP_TRACE — Galaxy S23 Release

## 1. Verdetto esecutivo

- **Dimostrato:** FrameTimeline riporta Buffer Stuffing in 538/685 frame Trace A e 513/632 Trace B; i frame più lenti includono `Choreographer#doFrame`/`animation`/`traversal` e `RenderThread DrawFrames` fino a 131/63 ms.
- **Dimostrato:** gli intervalli fra frame attesi restano 8,33 ms; intervalli osservati di 16,7/25/33 ms indicano frame saltati, non una confermata commutazione fisica a 60 Hz. Display mode letto: 120 Hz.
- **Dimostrato ma non sufficiente:** ART `speed` riduce i valori misurati (P50 totale 20→16 ms, janky 33,58→27,96%); resta oltre budget. Automazione T3 e raccolta non perfettamente sincronizzata impediscono quantificare la quota causale.
- **Non attribuibile con questi dati:** la prova idle supera 10 frame ma la finestra device non concorda sempre con i 10 s host e sul device era visibile l’overlay T3. Nessun singolo composable è dimostrato come causa del ghost.
- **Non eseguito:** Compose Compiler Metrics; avviare Gradle avrebbe scritto output intermedi sotto `app/build`, vietati dal vincolo di sola scrittura del report.

## 2. Idle Ghost Test

Stesso package Release `vibra.music.com`, Home/player-paused/player-open-paused. Reset `gfxinfo`, pausa host 10 s, lettura `dumpsys gfxinfo`; percentili GPU dalla stessa lettura. Il contatore `Total frames rendered` supera 10 in tutte le condizioni.

| Stato | Total frames | Janky | Totale P50/P95 | GPU P50/P95 | Playback verificato |
|---|---:|---:|---:|---:|---|
| Idle A — Home, chiuso, pausa | 646 | 20 (3,10%) | 5 / 13 ms | 2 / 3 ms | PAUSED |
| Idle B — Home, chiuso, play | 5.982 | 61 (1,02%) | 7 / 15 ms | 2 / 5 ms | PLAYING |
| Idle C — player espanso, pausa | 3.002 | 114 (3,80%) | 7 / 17 ms | 2 / 4 ms | PAUSED |

**Ghost:** presente nei contatori (A e C: 646 e 3.002 frame). **Attribuzione: BLOCCATA.** La differenza fra `Uptime` e `Stats since` in alcuni dump non coincide con la pausa host di 10 s; inoltre T3 mostra il proprio overlay “Working” sullo schermo durante l’automazione. Non uso questi conteggi per derivare FPS o attribuire redraw all’app senza una ripetizione non strumentata.

Ricerca statica dei loop: `rememberInfiniteTransition` in [VibraAtmosphere.kt:563-573,612-623] anima wallpaper/drift solo quando `ambientMotionAllowed && LocalChromeBlurEnabled`; la pausa è esplicita quando `moving=false`. Non è il percorso Home visto nella schermata. In Home, [VibraHomeScreen.kt:198-205] attende due frame una sola volta dopo il caricamento. I dati non nominano un colpevole preciso `file:riga` per Idle A/C.

## 3. Perfetto & FrameTimeline Forensics

### Configurazione e integrità della cattura

- APK: `vibra.music.com`, versione 1.7.1/versionCode 27, processo osservato PID 4857 nelle tracce; app non debuggable.
- `<profileable android:shell="true" android:enabled="true"/>` è in `app/src/release/AndroidManifest.xml:3-5` e nei merged/packaged manifest GMS Release `app/build/intermediates/{merged_manifests,packaged_manifests}/gmsMobileArm64Release/.../AndroidManifest.xml:100`. `dumpsys package` non elenca il flag `DEBUGGABLE`.
- Config `duration_ms=11000`, buffer 65536 KB, `linux.ftrace` con categorie richieste (`gfx,input,view,wm,am,res,dalvik,sched,sync,hal,freq,idle,binder_driver`), `atrace_apps=vibra.music.com`, eventi `sched_switch`, `sched_waking`, `cpu_frequency`, FrameTimeline e GPU memory. La configurazione passata via stdin è stata accettata; `GPU Memory` compare nei `counter_track` di Trace Processor.
- Destinazioni: `/data/misc/perfetto-traces/vibra_scroll.pftrace` e `vibra_player.pftrace`; entrambe tirate in `$env:TEMP`, analizzate con Trace Processor ufficiale v59.1 e poi rimosse insieme alla probe. Gesti inviati tramite Device panel, per rispettare il controllo del device.
- Limite: l’overlay T3 era attivo e i gesti sono dispatch automatizzati; i trace descrivono questa sessione strumentata. Non sono un test al tocco umano senza overlay.

### 1) FrameTimeline Jank Breakdown

Conteggi per `actual_frame_timeline_slice` del processo (upid 9). Le categorie composte sono lasciate separate perché un frame può avere più tag.

**Trace A — Home scroll/Profile:** 685 frame effettivi.

| jank_type | jank_tag | present_type | n |
|---|---|---|---:|
| Buffer Stuffing | Buffer Stuffing | On-time Present | 515 |
| App Deadline Missed, App Resynced Jitter | Self Jank | Late Present | 87 |
| App Deadline Missed | Self Jank | Late Present | 25 |
| App Resynced Jitter, Buffer Stuffing | Self Jank | On-time Present | 23 |
| SurfaceFlinger Scheduling, App Resynced Jitter | Self Jank | Early Present | 22 |
| App Deadline Missed, App Resynced Jitter, Non Animating | Self Jank | Late Present | 6 |
| Non Animating | Non-perceivable Jank | Unspecified Present | 2 |
| SurfaceFlinger Scheduling | Other Jank | Early Present | 2 |
| App Deadline Missed, Non Animating | Self Jank | Late Present | 1 |
| App Deadline Missed, SurfaceFlinger Stuffing | Self Jank | Late Present | 1 |
| None | No Jank | On-time Present | 1 |

Totali per presenza del flag nella categoria: Buffer Stuffing 538; App Deadline Missed 120; SurfaceFlinger GPU Deadline Missed 0; SurfaceFlinger CPU Deadline Missed 0. I conteggi per flag si sovrappongono.

**Trace B — player open/close, scrub/skip:** 632 frame effettivi.

| jank_type | jank_tag | present_type | n |
|---|---|---|---:|
| Buffer Stuffing | Buffer Stuffing | On-time Present | 491 |
| App Deadline Missed, App Resynced Jitter | Self Jank | Late Present | 53 |
| App Deadline Missed | Self Jank | Late Present | 26 |
| SurfaceFlinger Scheduling, App Resynced Jitter | Self Jank | Early Present | 26 |
| App Resynced Jitter, Buffer Stuffing | Self Jank | On-time Present | 22 |
| Non Animating | Non-perceivable Jank | Unspecified Present | 5 |
| None | No Jank | On-time Present | 3 |
| SurfaceFlinger Scheduling | Other Jank | Early Present | 3 |
| App Deadline Missed, Non Animating | Self Jank | Late Present | 1 |
| App Resynced Jitter, Dropped Frame | Self Jank | Dropped Frame | 1 |
| SurfaceFlinger CPU Deadline Missed, App Deadline Missed, App Resynced Jitter | Self Jank | Late Present | 1 |

Totali per presenza: Buffer Stuffing 513; App Deadline Missed 82; SurfaceFlinger GPU Deadline Missed 0; SurfaceFlinger CPU Deadline Missed 1. I conteggi per flag si sovrappongono.

### 2) Refresh rate / intervalli attesi

`expected_frame_timeline_slice.dur` vale 8,33 ms in ogni campione (A 685, B 632). Non si osserva una modalità attesa a 16,67 ms. Sul display, `dumpsys display` riportava active mode 120,00001 Hz. I delta `ts` mostrano salti:

| Traccia | delta ~8,33 ms | delta ~16,67 ms | delta ~25 ms | delta ~33,3 ms | delta >40 ms |
|---|---:|---:|---:|---:|---:|
| A | 533/685 | 52/685 | 36/685 | 19/685 | presenti, fino a 66,75 ms |
| B | circa 510/632 (inclusi intervalli 8,03–8,37) | 47/632 | 23/632 | 6/632 | presenti, fino a 83,33 ms |

Conclusione: il trace mostra deadline/intervalli persi mentre il frame atteso rimane 120 Hz; non prova un cambio del modo fisico LTPO a 60 Hz. Intervalli di 16,7 ms corrispondono a un refresh saltato, 25 ms a circa due.

### 3) Quindici frame janky più lenti

Durata di `actual_frame_timeline_slice`; per ciascuno, le tre slice Main/Render con massima sovrapposizione/durata. Le etichette descrivono lavoro contiguo annidato, quindi **non vanno sommate**.

**Trace A**

| # | Frame ms | Jank | MainThread / RenderThread slice dominanti (ms) |
|---:|---:|---|---|
| 1 | 190,48 | App Deadline + Resynced | `Choreographer#doFrame` 131,26; `traversal` 70,85 |
| 2 | 123,45 | App Deadline + Resynced | `Choreographer#doFrame` 92,67; `traversal` 61,70 |
| 3 | 114,34 | App Deadline + Resynced | RT `DrawFrames` 62,75; `Drawing` 60,75 |
| 4 | 98,39 | App Deadline + Resynced | `Choreographer#doFrame` 64,03; `animation` 56,60 |
| 5 | 87,09 | App Deadline | `Choreographer#doFrame` 60,34; secondo doFrame 46,27 |
| 6 | 79,84 | App Deadline + Resynced | `Choreographer#doFrame` 58,54; `animation` 43,78 |
| 7 | 79,37 | App Deadline + Resynced | RT `DrawFrames` 62,75; `Drawing` 60,75 |
| 8 | 78,30 | App Deadline + Resynced | `Choreographer#doFrame` 64,03; `animation` 56,60 |
| 9 | 76,02 | App Deadline + Resynced | `Choreographer#doFrame` 41,36; RT `DrawFrames` 35,74 |
| 10 | 75,78 | App Deadline + Resynced | `Choreographer#doFrame` 51,97; RT `DrawFrames` 32,43 |
| 11 | 70,63 | App Deadline + Resynced | `Choreographer#doFrame` 46,27; next doFrame 41,36 |
| 12 | 68,18 | App Deadline + Resynced | RT `DrawFrames` 38,45; `Choreographer#doFrame` 33,20 |
| 13 | 67,93 | App Deadline + Resynced | `Choreographer#doFrame` 51,93; `traversal` 46,96 |
| 14 | 64,02 | App Deadline + Resynced | RT `DrawFrames` 39,10; `Drawing` 37,71 |
| 15 | 60,98 | App Deadline | RT `DrawFrames` 34,11; `Choreographer#doFrame` 33,68 |

**Trace B**

| # | Frame ms | Jank | MainThread / RenderThread slice dominanti (ms) |
|---:|---:|---|---|
| 1 | 123,67 | App Deadline + Resynced | RT `DrawFrames` 63,15; `Drawing` 61,97 |
| 2 | 97,66 | App Deadline + Resynced | `Choreographer#doFrame` 93,44; `animation` 74,57 |
| 3 | 81,67 | App Deadline + Resynced | `Choreographer#doFrame` 67,27; `animation` 52,96 |
| 4 | 81,06 | App Deadline + Resynced | RT `DrawFrames` 62,56; `Drawing` 61,97 |
| 5 | 74,20 | App Deadline | `Choreographer#doFrame` 42,11; RT `DrawFrames` 32,99 |
| 6 | 72,38 | App Deadline + Resynced | RT `DrawFrames` 63,15; `Choreographer#doFrame` 59,95 |
| 7 | 61,70 | App Deadline + Resynced | RT `DrawFrames` 49,76; `Choreographer#doFrame` 42,39 |
| 8 | 59,88 | App Deadline + Resynced | RT `DrawFrames` 49,76; `Choreographer#doFrame` 42,39 |
| 9 | 57,32 | App Deadline + Resynced | `Choreographer#doFrame` 33,17; RT `DrawFrames` 23,63 |
| 10 | 56,94 | App Deadline + Resynced | RT `DrawFrames` 32,99; `Choreographer#doFrame` 29,75 |
| 11 | 53,14 | App Deadline + Resynced | `Choreographer#doFrame` 30,66; RT `DrawFrames` 22,17 |
| 12 | 51,14 | App Deadline + Resynced | RT `DrawFrames` 36,16; `Drawing` 35,34 |
| 13 | 50,52 | App Deadline + Resynced | RT `DrawFrames` 36,16; `Drawing` 35,34 |
| 14 | 48,52 | Resynced + Dropped | RT `DrawFrames` 22,17; next `DrawFrames` 21,13 |
| 15 | 47,57 | App Deadline + Resynced | RT `DrawFrames` 23,35; `Choreographer#doFrame` 23,04 |

Non sono emersi `shader compilation`, `inflate` o `binder transaction` fra le slice dominanti dei 15 frame; ciò non prova che siano assenti altrove. Trace A contiene GC concorrente in `HeapTaskDaemon` fino a 182,62 ms; non è dimostrato un blocco GC del MainThread.

### 4) Top 15 slice aggregate (somma / massimo)

**Trace A**

| Thread | Slice | Sum ms | Max ms |
|---|---|---:|---:|
| RT | `Drawing … 1080x2340` | 5.841,72 | 60,75 |
| Main | `traversal` | 3.283,33 | 70,85 |
| Main | `draw-VRI[DefaultIconAlias]` | 3.203,44 | 70,77 |
| RT | `flush commands` | 2.768,33 | 34,94 |
| RT | `OpsTask::onExecute` | 2.219,74 | 14,54 |
| Main | `postAndWait` | 2.191,35 | 32,18 |
| Main | `animation` | 1.709,90 | 60,26 |
| RT | `flush layers` | 1.161,26 | 37,51 |
| RT | `FillRectOp` | 963,08 | 11,23 |
| Main | `Record View#draw()` | 958,94 | 69,63 |
| Main | `AndroidOwner:measureAndLayout` | 893,82 | 62,20 |
| RT | `OpsTask::onPrepare` | 804,38 | 7,46 |
| Main | `Recomposer:animation` | 800,76 | 52,51 |
| RT | `eglSwapBuffersWithDamageKHR` | 711,31 | 5,47 |
| RT | `queueBuffer` | 698,84 | 5,17 |

**Trace B**

| Thread | Slice | Sum ms | Max ms |
|---|---|---:|---:|
| RT | `Drawing … 1080x2340` | 5.011,93 | 61,97 |
| RT | `flush commands` | 2.869,62 | 33,80 |
| Main | `traversal` | 2.601,83 | 39,64 |
| Main | `draw-VRI[DefaultIconAlias]` | 2.520,06 | 39,55 |
| RT | `OpsTask::onExecute` | 1.988,22 | 49,53 |
| Main | `postAndWait` | 1.766,55 | 37,91 |
| Main | `animation` | 1.276,54 | 74,57 |
| Main | `Recomposer:recompose` | 750,83 | 73,80 |
| RT | `queueBuffer` | 711,90 | 10,98 |
| Main | `Record View#draw()` | 709,86 | 18,03 |
| RT | `FillRectOp` | 705,03 | 19,71 |
| RT | `eglSwapBuffersWithDamageKHR` | 691,04 | 11,34 |
| RT | `OpsTask::onPrepare` | 669,83 | 6,41 |
| RT | `flush layers` | 525,15 | 50,56 |
| Main | `Compose:recompose` | 519,35 | 47,82 |

Le slice Compose/Choreographer sono aggregate per nome; il trace non assegna il costo a un singolo `@Composable` o parametro.

### 5) CPU scheduling durante finestre janky

Intersezione con finestre janky unite (ms; non conteggio duplicato per ogni frame). `R`/`R+` = runnable/runnable-priority; `D` = uninterruptible; `S` = sleeping; `Running` = schedulato.

| Trace | Thread | R | R+ | D | S | Running |
|---|---|---:|---:|---:|---:|---:|
| A | Main | 850,46 | 206,77 | 89,86 | 3.478,79 | 2.455,24 |
| A | RenderThread | 674,36 | 271,21 | 172,60 | 1.398,33 | 4.567,75 |
| B | Main | 935,33 | 223,93 | 50,43 | 3.817,21 | 3.262,46 |
| B | RenderThread | 745,43 | 271,29 | 58,45 | 1.679,47 | 5.535,66 |

CPU in stato Running, ordine CPU0…CPU7, ms durante finestre janky:

| Trace | Main CPU0…7 | RenderThread CPU0…7 |
|---|---|---|
| A | 188,71 · 87,35 · 86,98 · 376,89 · 389,83 · 529,06 · 502,64 · 293,78 | 66,38 · 32,15 · 100,06 · 883,31 · 915,25 · 1.092,49 · 1.080,07 · 398,05 |
| B | 135,94 · 97,01 · 97,66 · 446,30 · 882,01 · 695,89 · 679,18 · 228,46 | 48,36 · 71,13 · 179,76 · 919,26 · 1.481,92 · 1.084,69 · 953,06 · 797,48 |

Le attese `R` sono sostanziali su entrambi i thread; `D` è presente ma inferiore. La maggior parte del tempo unito è `S` o `Running`, quindi i dati non sostengono starvation continua del MainThread. Distribuzione CPU non equivale a frequenza CPU né prova che CPU0-2 siano la causa.

## 4. A/B ART (`verify` vs `speed`)

Protocollo: reset ART a `verify`, force-stop/riavvio, 2 swipe warm-up, Livello 1 Veloce con le stesse coordinate/pausa; compile `cmd package compile -m speed -f vibra.music.com`; nuovo force-stop/riavvio, 2 swipe warm-up e stesso giro. L’output compile è `Success`; `dumpsys package dexopt` ha mostrato `speed / reason=cmdline`. Alla fine `cmd package compile --reset vibra.music.com` → `Success`; controllo finale `status=verify / reason=install`.

| Metrica | `verify` pre | `speed` post | Delta osservato |
|---|---:|---:|---:|
| Total frames | 1.209 | 1.148 | — |
| Janky | 406 (33,58%) | 321 (27,96%) | −5,62 pp |
| Totale P50/P90/P95/P99 | 20 / 57 / 81 / 150 ms | 16 / 42 / 53 / 97 ms | −4 / −15 / −28 / −53 ms |
| GPU P50/P90/P95/P99 | 4 / 6 / 7 / 9 ms | 5 / 6 / 7 / 9 ms | mediana +1; tail invariato |
| Slow UI thread | 366 | 259 | −107 |
| Slow issue draw commands | 403 | 319 | −84 |

**Verdetto:** l’AOT speed sembra ridurre lavoro CPU e percentili, ma non basta: in `speed` P50 resta 16 ms e janky 27,96%. Non attribuire 5,62 punti percentuali al solo baseline profile: entrambe le sessioni hanno overlay Device panel, conteggi iniziali piccoli/variabili e app/database/cache che possono divergere. La direzione è compatibile con costo ART, il valore causale richiede benchmark fisico ripetuto senza overlay, stesso dataset/cache e tracciamento iniziale/finale.

## 5. Compose Compiler Metrics

**NOT RUN per il vincolo filesystem.** `compileReleaseKotlin`/release Gradle scrive classi incrementali e output in `app/build` nel repository; il solo file consentito era questo report. Non è stato lanciato Gradle e non sono disponibili `*-classes.txt`, `*-composables.txt` o `*-module.json` prodotti in questo giro.

| Richiesto | Esito |
|---|---|
| Totali skippable/non-skippable e stable/unstable | NOT RUN |
| Non-skippable per Home/HeaderGrid/BlockCards/Atmosphere/Profile/Library/Dock/Player/CoverStage/ArtworkFlightScene/Queue/Lyrics e parametro instabile | NOT RUN; non inferibile con sicurezza da sorgente Kotlin |
| Classi/modelli instabili più usati | NOT RUN |

Il Trace Processor mostra ricomposizione durante Trace B (`Compose:recompose` sum 519,35 ms, max incluso nel top slice 47,82 ms; `Recomposer:recompose` sum 750,83 ms, max 73,80 ms). Non identifica skipability o parametro responsabile.

## 6. Audit Refresh Rate & Fisica Gesture

### Refresh rate

- [MainActivity.kt:266-270] `onStart` imposta `window.attributes.preferredRefreshRate` al massimo fra i display mode supportati.
- [MainActivity.kt:694-700] `preferredFrameRate(FrameRateCategory.High)` sul root solo se `powerSaveLevel == OFF && !disableAnimations`.
- `rg` su Kotlin non trova widget o altri callsite che impongono refresh rate; solo `MainActivity` vota. Sullo S23 il dump registra mode attivo 120 Hz, modalità supportate 120/96/60/48/40/32/30/24/20/10. FrameTimeline atteso resta 8,33 ms.

### Sheet / Dock / player / scroll

- [LiquidSheet.kt:84-117] drag sincrono accumula `dragValue`, progress normalizzato al `dragRangePx`; allo stop decide direzione a `FlingVelocityPx=1200 px/s` e passa `initialVelocity=-velocityPx/range` alla spring.
- [LiquidSheet.kt:153-173] un job serializzato cancella settle precedente, fa `snapTo` e poi `animateTo`; quindi la spring è interrompibile, non una tween fissa.
- [VibraPlayer.kt:376-384,2903] queue sheet: `Liquid.container`, damping 1.0, stiffness 130, soglia 0,001. `Liquid.container` di default ha stiffness 300 e damping 1 [Liquid.kt:95-113,163]. La sheet player principale usa la stessa API e conserva velocity.
- [VibraDock.kt:1012-1042,1102-1171] `pointerInput(compact, hasMedia, seekEnabled)`, axis-lock dopo touch slop, usa `VelocityTracker`, `dragBy` per la sheet e `settleIfDragged(velocityY)` al rilascio. Callback/stato aggiornati con `rememberUpdatedState` [VibraDock.kt:950-957]. Lo scope è ricordato fuori dal blocco pointerInput. Durante drag, `LiquidSheetState.dragBy` lancia `snapTo(next)` a ogni delta [LiquidSheet.kt:85-95]: è il punto da profilare per latenza di aggancio dito, benché il commento dica che il valore sorgente è accumulato sincronicamente.
- [VibraPlayer.kt:2186-2220] swipe cover ha `pointerInput(connection)`, velocity tracker, spring interrompibile e velocity consegnata alla settle/commit; soglia fling 1.200 px/s [VibraPlayer.kt:2888]. Nessuna `AnchoredDraggable` usata per la sheet Vibra; gesture custom/`draggable` sono attese.
- [VibraDock.kt:1057-1099] loop pointer è `awaitPointerEvent` finché il dito è premuto; è input-driven, non poller autonomo. [VibraDock.kt:1438-1538] progress seek usa `snapshotFlow`/`withFrameNanos` durante lo stato di scrub/animazione, non deve essere attivo a riposo.

### Blur, atmosfera, polling e lavoro UI

- [VibraAppShell.kt:278-287] app chrome blur è congelato quando `playerSheet.isOpenOrOpening`; Dock blur disabilitato appena progress raggiunge 0,52. [VibraAppShell.kt:354-363] blur source app ha anche `frozen={modal attiva || playerSheet.isOpenOrOpening}`. [VibraPlayer.kt:531-543] il player abilita il proprio chrome blur solo oltre progress 0,35: non è una pausa generale di ogni layer player, è un layer proprio e la sua animazione è visibile.
- [VibraAtmosphere.kt:563-573] wallpaper 180 s dipende da `ambientMotionAllowed && LocalChromeBlurEnabled.current`; il local è false a player pienamente espanso via [VibraAppShell.kt:281-283]. Drift blobs sono ugualmente fermi quando `moving=false` [VibraAtmosphere.kt:518-520,612-623]. Quindi il wallpaper non continua durante il player completamente coprente; resta attivo durante apertura e chiusura prima del full cover.
- Home usa flow `collectAsStateWithLifecycle` per home, download, preview e playback [VibraHomeScreen.kt:175-186]; shell raccoglie rete/download/media [VibraAppShell.kt:289-316]. Trace mostra ricomposizione, ma non dimostra quale Flow né lavoro sincrono pesante sul Main. Non risultano slice `binder transaction` dominanti nei 15 frame peggiori.
- [VibraHomeHeaderGrid.kt:520-583] il cambio di `scrollStep` invalida la cache e registra RenderNode, aggiorna uniform e crea due `RuntimeShaderEffect` più la chain nel draw path. È un candidato concreto nei cambi bucket durante scroll, non è correlato individualmente ai frame nel trace.

## 7. MASTER FIX PLAN PER NEON (P0 / P1 / P2)

Ordine per evidenza e impatto osservato; dove la correlazione non è specifica al componente è indicato.

### P0

Nessun fix P0 dimostrato. Le tracce non mostrano un crash, blocco permanente o SurfaceFlinger GPU deadline miss.

### P1

1. **Frame pacing / Buffer Stuffing** — Trace A 538 flag Buffer Stuffing/685 e B 513/632, principalmente On-time Present; delta attesi mostrano salti a 16,7–83,3 ms. **Fix:** dopo ogni modifica, misurare FrameTimeline con trace senza overlay; ridurre invalidazioni continue e work per frame nei flussi attivi, non inseguire solo GPU P50. **Target:** Buffer Stuffing e delta ≥16,7 ms drasticamente ridotti, 120 Hz stabile nella trace di gesto.
2. **Costo Main + RenderThread nei frame lenti** — `doFrame` 131 ms, `traversal` 70,85 ms; `DrawFrames` 63 ms; aggregate dominanti `Drawing`, `flush commands`, `traversal`, `animation`, `recompose`. **Fix:** partire dal composable parent e dagli aggiornamenti di stato/layer nei frame corrispondenti; isolare animazioni in layer/draw e rimuovere ricomposizioni non necessarie; ripetere top-15 join. **Target:** Main e RT p95 sotto 8,33 ms (o, in termini di intero frame, 120 Hz senza frame miss).
3. **Rebuild shader header per scroll bucket** — [VibraHomeHeaderGrid.kt:520-583], già presente nel precedente `PERF_AUDIT_RELEASE.md`: al cambio `scrollStep`, crea effetti AGSL e reregistra RenderNode sul percorso draw. Non attribuito dal trace a uno dei top frame. **Fix:** precreare i sei bucket o mantenere cache per bucket fuori dal gesto; draw seleziona texture pronta. **Target:** nessun rebuild shader durante scroll; ridurre `Slow UI thread`/`Slow issue draw commands` rispetto al 189/206 del precedente Livello 1.
4. **Raccolta ART/Baseline Profile** — A/B direzionale migliora P50 di 4 ms e UI slow di 107, ma resta P50 16 ms in speed; release iniziale senza profilo baseline secondo `PERF_AUDIT_RELEASE.md`. **Fix:** aggiungere baseline profile focalizzato startup e ingresso player/Home, poi separare benchmark ART da frame pacing. **Target:** migliorare startup e P50 Main in paired run; nessuna promessa di eliminare Buffer Stuffing o costi RT.

### P2

1. **Baking copertina durante skip/open** — [VibraPlayer.kt:816-856] + `CoverStage.kt:580-659,1186`, già rilevato nell’audit precedente. **Fix:** spostare bake fuori dal tratto interattivo, limitare i vicini al bisogno e correlare con trace/bitmap upload. **Target:** niente spike `DrawFrames`/`flush` coincidenti allo skip; Slow bitmap uploads sotto 9 del Livello 1 precedente.
2. **ArtworkFlightScene allocations** — [ArtworkFlightScene.kt:141-174], path/FloatArray/Matrix e `Outline.Generic` nel tratto poligonale. Il trace non identifica questa slice. **Fix:** riuso buffer/path/matrice preservando la geometria. **Target:** meno allocazioni per frame durante flight; promuovere a P1 solo se trace isolato dimostra correlazione.
3. **FBO queue fade e blur full-surface** — [VibraQueue.kt:296-315] crea Offscreen viewport durante edge fade; [VibraAtmosphere.kt:392-405] porta artwork 96 px a tutta superficie e applica blur; [VibraBlockCards.kt:198-205,265-274] atmosfera/mosaic blur. **Fix:** limitare layer e pre-bake texture mantenendo l’estetica. **Target:** meno `flush layers` e `Drawing` in trace player/scroll.
4. **Validare gesture latency reale** — [LiquidSheet.kt:85-95] lancia snap coroutine per delta pur mantenendo accumulator sincrono; Perfetto non dà timestamp down→first visual response con input fisico. **Fix:** misurare input-to-present con gesto umano/trace dedicata prima di cambiare fisica. **Target:** down→primo frame visibile <=1 refresh senza perdita velocity o animazione non interrompibile.

## Limiti di questa consegna

- Idle e A/B sono misure fatte da host + Device panel. I numeri non sono benchmark da laboratorio: l’overlay strumentale e la differenza tra clock host/device vanno rimossi/risolti in una ripetizione.
- Il codice sorgente del checkout era già ampiamente dirty prima dell’audit; il package installato è Release 1.7.1 e la corrispondenza binaria con il sorgente corrente non è stata verificata.
- Non sono stati scritti file sorgente/configurazione. Tracce e query temporanee sono state rimosse; l’unico file creato nel repository è questo report.
