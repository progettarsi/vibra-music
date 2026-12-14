# Audit prestazioni Android — VIBRA

> **AVVISO CRITICO — baseline raccolta su build DEBUG.** Sul telefono il target del checkout `vibra.music.com.algo` è `DEBUGGABLE` (versione 1.7.1). Questi numeri non rappresentano una build release; confrontare prima/dopo sulla stessa variante e ripetere poi su release.

## Baseline ADB

Dispositivo fisico: Galaxy S23 (`SM-S911B`, seriale `R5CW81QWV1F`), display 1080×2340, modalità attiva 120 Hz. Flusso manuale richiesto: scroll Home/Libreria, apertura/chiusura player, scrub e cambio traccia, circa 15 s. Package profilato: `vibra.music.com.algo`.

| Misura | Valore |
|---|---:|
| Total frames | 799 |
| Janky frames | 336 (42,05%) |
| 50° / 90° / 95° / 99° percentile frame | 17 / 113 / 200 / 550 ms |
| GPU 50° / 90° / 95° / 99° percentile | 5 / 8 / 9 / 13 ms |
| Slow UI thread | 318 |
| Slow issue draw commands | 292 |
| Slow bitmap uploads | 25 |
| Budget teorico a 120 Hz | 8,33 ms/frame |
| Draw / Prepare / Process / Execute | **N/D**: `Profile data in ms` era vuoto nel dump del device |

Il dump `framestats` successivo ha fornito solo una finestra mobile di 120 frame, distinta dalla baseline: `HandleInputStart → IssueDrawCommandsStart` 1,48 ms P50 / 2,64 ms P95; `IssueDrawCommandsStart → GpuCompleted` 4,18 ms P50 / 4,81 ms P95; frame completo 6,44 ms P50 / 8,71 ms P95. Sono intervalli derivati, non i bucket Draw/Prepare/Process/Execute e non vanno confusi con i 799 frame del test.

## Diagnosi secca

**CPU/UI e invio dei draw command sono il sospetto principale per i picchi; GPU mista/secondaria, ma vicina o oltre il budget nei frame alti.** Il 42,05% di jank e il P99 totale di 550 ms non sono spiegati dal solo P99 GPU di 13 ms; `Slow UI thread` (318) e `Slow issue draw commands` (292) sono elevati. GPU P95 a 9 ms supera comunque gli 8,33 ms, quindi gli effetti grafici possono aggiungere frame persi durante scroll/transizioni. `gfxinfo` non consente qui di attribuire ogni frame alle fasi richieste: per la causalità per-frame serve una traccia Perfetto/FrameTimeline sulla stessa sequenza.

## Fix ordinati per impatto

### P0 — nessun difetto di codice P0 dimostrato

La variante DEBUG è un limite critico della baseline, non una causa dimostrata nel codice. Non applicare correzioni globali sulla base di una sola misura debug.

### P1 — togliere il rebuild AGSL sincrono dal percorso di scroll Home

**Riferimenti:** `VibraHomeHeaderGrid.kt:349-369`, `:520-532`, `:566-602`.

In tier `HIGH`, `scrollProgress` viene quantizzato in sei livelli; `drawBehind` chiama `drawBlurredHeader`. Quando cambia `lastStep`, `needsRebuild` avvia sincronicamente `rebuild`, che registra source/blur/cache RenderNode e crea/compone due `RuntimeShader` effects. Un rapido scroll avanti/indietro attraversa i livelli e ripete lavoro di blur/render sul frame che li attraversa; è coerente con i molti frame lenti nell’emissione dei draw command, ma il dump aggregato non prova da solo che questi siano i frame janky.

**Implementazione per l’agente:** lasciare `drawBehind` solo come replay di un `RenderNode` già pronto. Evitare il rebuild sul cambio bucket durante il gesto: usare le bitmap `restBitmap`/`scrolledBitmap` già precalcolate e interpolarne l’alpha sullo scroll, oppure mantenere cache separate dei sei livelli indicizzate da bitmap, dimensione, rotazione e sfondo, preparandole fuori dal frame interattivo/in piccoli batch prima dello scroll. Invalidare le cache solo quando cambiano gli input o su `discard()`. Questo finding si applica al percorso `HomeVisualTier.HIGH` (API 33+); il tier effettivo dell’utente non è stato letto dal device.

### P1 — riusare la geometria del morph del player

**Riferimenti:** `ArtworkFlightScene.kt:79-103`, `:132-174`; chiamata da `VibraPlayer.kt:947-955`.

Il `graphicsLayer` legge il frame animato; durante la fase poligonale `FlightClip.createOutline` crea a ogni frame un nuovo `Path` con `morph.toPath`, un `FloatArray(4)`, una `Matrix` e `Outline.Generic`. È lavoro CPU/render-thread nel percorso di apertura/chiusura del player, proprio mentre bounds e clip si muovono; è un candidato concreto per i picchi UI/draw-command, non una causa isolata dimostrata dal riepilogo `gfxinfo`.

**Implementazione per l’agente:** mantenere `Outline.Rounded` per la fase arrotondata e riusare il path/matrice/array nella fase poligonale tramite scratch buffer a ring (pattern già presente in `AutoDjTransitionOverlay.kt:1023-1030`), evitando le allocazioni in `createOutline`. Conservare il morph visivo e verificare che la forma riusata non venga mutata prima che il RenderThread abbia consumato il frame; se il ring buffer non è sicuro, precomputare una piccola sequenza di outline riutilizzabili e campionarla senza creare oggetti per frame.

### P2 — nessun altro problema ad alto impatto confermato

Nei flussi letti, i campionamenti posizione sono isolati in `PlayerProgressSection` (`VibraPlayer.kt:2362-2393`), progress/drag del mini-player sono passati come lambda e letti in draw/layer (`VibraDock.kt:1177-1188`, `:1438-1458`), le liste principali hanno `key` e `contentType` (Home `VibraHomeScreen.kt:784-852`, Libreria `VibraLibrary.kt:687-696`) e le artwork visibili specificano la dimensione di decode. Nessun fix per questi punti è giustificato dai dati attuali.

**Compose Compiler Metrics: NOT RUN.** Il loro output richiede file aggiuntivi, vietati dal vincolo di scrivere solo questo report; l’instabilità dei modelli non è quindi dichiarata come finding senza metriche.

## Comandi di verifica prima/dopo

Usare lo stesso telefono, variante, impostazioni di refresh/risparmio e identica sequenza manuale di 15 s. L’output della riga `reset` contiene le statistiche precedenti: leggere come baseline solo il dump successivo.

```powershell
$adb = "$env:ANDROID_SDK_ROOT\platform-tools\adb.exe"
& $adb devices
& $adb -s R5CW81QWV1F shell monkey -p vibra.music.com.algo 1
Start-Sleep -Seconds 5
& $adb -s R5CW81QWV1F shell dumpsys gfxinfo vibra.music.com.algo reset
# Interagire per 15 s: scroll Home/Libreria, player, scrub, cambio traccia
& $adb -s R5CW81QWV1F shell dumpsys gfxinfo vibra.music.com.algo
& $adb -s R5CW81QWV1F shell dumpsys gfxinfo vibra.music.com.algo framestats
```

Confrontare `Total frames`, `Janky frames (%)`, percentili e GPU percentili; usare `framestats` per gli intervalli per-frame e una traccia Perfetto/FrameTimeline se serve verificare quale transizione coincide con gli spike. Non interpretare il confronto DEBUG come risultato release.
