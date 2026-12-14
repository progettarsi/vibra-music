# Audit prestazioni Release — VIBRA

> Stato rilevato il 10 dicembre 2026 su Galaxy S23 SM-S911B. Audit del sorgente presente nel checkout, che era già modificato localmente all'inizio. Nessun file sorgente/build è stato cambiato; questo report è l'unico file creato nel repository.

## Info Build & ART

| Campo | Valore verificato |
|---|---|
| Device | Galaxy S23, SM-S911B, seriale R5CW81QWV1F |
| Package scelto | vibra.music.com, applicationId Release di app/build.gradle.kts:69 |
| Package esclusi | vibra.music.com.algo = DEBUGGABLE; vibra.music.com.beta = build beta Alpha 2.0.0-alpha8. Entrambi distinti dal package di produzione |
| Flags | DEBUGGABLE assente in dumpsys package vibra.music.com |
| Versione | versionName 1.7.1, versionCode 27 |
| ART/dexopt | status=verify, reason=install, primary-abi arm64. Il codice non risulta compilato speed-profile |
| Display | 1080×2340, mode attivo 120.00001 Hz; app frame-rate override 120.00001 Hz |
| Release build config | minify=true, shrinkResources=true; proguard-android-optimize.txt e app/proguard-rules.pro |
| R8/log | stripping di android.util.Log e Timber presente in app/proguard-rules.pro:84-99 |
| Toolchain | AGP 9.4.1, Kotlin 2.4.21, Compose 1.13.1 (gradle/libs.versions.toml:2-6) |
| Baseline profile | profileinstaller 1.4.1 incluso (app/build.gradle.kts:343); nessun baseline-prof.txt trovato in app/src o baselineprofile. Il modulo macrobenchmark è incluso solo con enableBaselineProfiles=true (settings.gradle.kts:80-81) |

Il package vibra.music.com era in foreground durante i livelli. Non sono stati aperti menu o dialog non previsti. La gerarchia UI ha restituito “could not get idle state” dopo il test estremo; lo screenshot ADB ha confermato Home con player chiuso.

## Coordinate UI rilevate via UIAutomator

La build installata non espone tab Home/Libreria nella dock. L'XML mostra Account, mini-player e Search. Account apre Profilo, che contiene la sezione “Your library” e i filtri Playlists/Albums/Artists; questo è il passaggio Libreria usato nel benchmark. Non è stato simulato un tab che l'interfaccia non presenta.

| Controllo/superficie | Bounds XML o coordinata usata |
|---|---|
| Scroll Home | root scrollable [0,0][1080,2340]; swipe al centro x=540, da y=1700 a y=750 e ritorno |
| Account → Profilo/Libreria integrata | [56,2084][225,2253], tap x=140 y=2168 |
| “Your library” in Profilo | [56,1704][428,1802]; scrollable root [0,0][1080,2340] |
| Filtri Libreria | barra [56,1899][1020,2034]; chips All, Playlists, Albums, Artists |
| Ritorno a Home da Profilo | Back XML [56,126][337,261], tap x=120 y=190 |
| Mini-player | [248,2084][832,2253], tap x=540 y=2168 |
| Player progress SeekBar | [56,1657][1024,1758]; scrub usato a y=1708, da x=120 a x=940 |
| Previous / Next | Previous [249,1871][401,2023], centro x=325 y=1947; Next [679,1871][831,2023], centro x=755 y=1947 |
| Chiusura player pulita | pulsante Close player XML [56,126][185,255], tap x=120 y=190 |
| Drag player → dock | swipe di chiusura verificato da x=540 y=500 a x=540 y=2200 |

## Tabella comparativa dei 3 livelli

Le percentuali e i percentili totali/GPU provengono dal riepilogo dumpsys gfxinfo dopo reset. Framestats è uno snapshot distinto degli ultimi 120 frame; i P50/P95 sotto sono differenze delle colonne HandleInputStart→IssueDrawCommandsStart e IssueDrawCommandsStart→GpuCompleted, calcolate con nearest-rank.

| Metrica | Veloce | Velocissimo | Estremo |
|---|---:|---:|---:|
| Gesti eseguiti | 6 scroll Home, Profilo/Libreria e 4 scroll, 2 cicli player, scrub e 2 skip | 10 fling totali alternati tra Home e Profilo/Libreria, 4 cicli player, 2 scrub e 4 skip | 14 fling totali inversi, 6 aperture/chiusure interrotte dopo 120 ms, raffica di 6 skip e scrub |
| Total frames | 1460 | 1250 | 740 |
| Janky frames | 210 (14,38%) | 83 (6,64%) | 43 (5,81%) |
| Frame totale P50/P90/P95/P99 (ms) | 13 / 32 / 42 / 77 | 10 / 21 / 32 / 61 | 11 / 19 / 29 / 65 |
| GPU P50/P90/P95/P99 (ms) | 5 / 6 / 8 / 9 | 5 / 8 / 9 / 12 | 5 / 7 / 8 / 10 |
| Slow UI thread | 189 | 73 | 36 |
| Slow issue draw commands | 206 | 82 | 40 |
| Slow bitmap uploads | 9 | 0 | 1 |
| Framestats HandleInputStart→IssueDrawCommandsStart P50/P95 (ms) | 1,13 / 2,26 | 1,05 / 1,50 | 1,28 / 1,83 |
| Framestats IssueDrawCommandsStart→GpuCompleted P50/P95 (ms) | 5,72 / 7,07 | 5,75 / 7,39 | 6,16 / 6,79 |

## Diagnosi secca

Il budget teorico a 120 Hz è 8,33 ms. Il P50 totale supera il budget in tutti i livelli: 13 ms, 10 ms e 11 ms. Il cedimento inizia già al Veloce; il livello Estremo ha meno frame classificati janky, ma P90/P95 restano 19/29 ms e quindi non dimostrano 120 fps stabili.

Il sospetto principale è CPU/UI e submission dei draw command: slow UI thread e slow issue draw commands sono elevati nel livello Veloce e restano presenti negli altri. Il GPU è un contributore vicino al limite: gfxinfo GPU P95 è 8/9/8 ms, mentre lo snapshot framestats dà P95 7,07/7,39/6,79 ms. La differenza deriva da finestre statistiche diverse; non attribuire il tail totale alla sola GPU. Le bitmap upload non sono il collo di bottiglia prevalente: 9 nel primo livello, 0 nel secondo e 1 nell'estremo, dopo warmup e cache già popolata.

Il report DEBUG precedente registrava 42,05% janky, P95 200 ms e 25 slow bitmap uploads. Il Release Veloce ha 14,38%, 42 ms e 9 upload. È un confronto indicativo, non paired: il precedente era manuale e la sequenza/cache non sono identiche. Per attribuire i singoli spike a una schermata serve FrameTimeline/Perfetto, non raccolto in questo audit.

## Mappa superfici blur/shader/render

| File:riga | Tecnica e scala | Gate/cache | Problema o stato |
|---|---|---|---|
| app/src/main/kotlin/app/vibra/ui/components/VibraSharedBlur.kt:58-109,328-376,533-648,662-750 | RenderNode condiviso; scala 1/4 per radius ≥32 px, 1/2 per ≥12 px, altrimenti 1:1. Edge mask applicata a 1/4 | Effetti quantizzati e texture per source-generation/background; source accetta enabled/frozen e LocalSharedBlurFrozen; edge sample verifica attachment e visibilityAlpha; snapshot con vibraFrozenSnapshot | Architettura buona. Usata da Home (VibraHomeScreen.kt:719-726), Profile (VibraProfileScreen.kt:455-478), Library, search, detail, settings, dock, queue e modal |
| app/src/main/kotlin/app/vibra/ui/components/VibraGraduatedEdgeBlur.kt:33-47,287-377,461-599 | AGSL separabile a 2 bande: 1/2 e 1/4; riusa la texture 1/4 del motore condiviso | RenderNode/effetti riutilizzati per source generation, geometria e background; visibilityAlpha evita il disegno invisibile | Non fa blur per riga; creazione shader/effect avviene al rebuild della cache, non ogni frame |
| app/src/main/kotlin/app/vibra/ui/shell/VibraAppShell.kt:340-362,578-582; app/src/main/kotlin/moe/rukamori/archivetune/MainActivity.kt:634,706-707 | Haze source è fallback per API <31; su questo API 37 opera il motore RenderNode | modalBackdropBlur abilitato solo da modalHostState.isActiveOrAnimating; source app congelata quando modale/player copre la pagina | Nessun doppio Haze live sul device misurato |
| app/src/main/kotlin/app/vibra/ui/components/VibraHomeHeaderGrid.kt:520-532,540-602 | Sorgente e texture RenderNode a metà risoluzione; due pass AGSL RuntimeShader separabili | Tiene solo l'ultimo scrollStep; rebuild sincrono dentro draw quando cambia bucket. Nessun gate esplicito isActive/frozen sul rebuild | Finding prioritario: ricrea shader/effect chain e registra i nodi durante scroll quantizzato |
| app/src/main/kotlin/app/vibra/ui/components/VibraAtmosphere.kt:345-405; app/src/main/kotlin/app/vibra/ui/blocks/VibraBlockCards.kt:198-205,274 | ArtworkAtmosphere usa immagine Coil 96 px ma la porta a fillMaxSize e applica Modifier.blur a scala del componente; il blocco usa 26 dp. Mosaic blur è anch'esso sulla superficie del tile | URL e textureAlpha >0; moving è false nel callsite del blocco. Nessun gate di visibilità proprio del blur oltre composizione/alpha | Blur GPU su tutta la superficie card, pur con sorgente piccola; misurare il costo in scroll. Mosaic blur ha radius fisso |
| app/src/main/kotlin/app/vibra/ui/mood/MoodHeroAtmosphere.kt:45-101,212 | RuntimeShader AGSL a scala 1:1 del hero | shader ricordato; uniform di colore/dimensione in drawWithCache, scroll/pull aggiornati in draw. Nessun isActive interno, dipende dalla pagina | Nessuna allocazione di shader per frame; superficie aggiornata durante scroll/pull |
| app/src/main/kotlin/app/vibra/ui/components/StatsAmbientGlow.kt:156-245 | RuntimeShader e gradienti alla risoluzione del contenitore | shader e brushes in remember/drawWithCache; uniforms aggiornati nel draw, nessun loop infinito trovato nel componente | Non downscalato; usato nella pagina Stats. Non attribuito ai test Home/Profilo |
| app/src/main/kotlin/app/vibra/ui/player/OklchBackdropTone.kt:430-490 | RuntimeShader per tone mapping nel backdrop, dimensione del layer CoverStage | shader/effect memorizzati per CoverStage; non per-frame | Risoluzione dipende dal layer chiamante, non ridotta autonomamente da questo shader |
| app/src/main/kotlin/app/vibra/ui/player/VibraPlayer.kt:816-855; app/src/main/kotlin/app/vibra/ui/player/CoverStage.kt:580-659,686-753,1186 | Backdrop del Player precotto in ImageBitmap a 1/4; blur progressivo e tone mapping RenderEffect/OKLCH applicati durante bake | Bakes cached per URL/geometria; current cover prima dell'apertura, vicini dopo player settled; retainOnly quando chiuso; radius/brush/effect cache | Il Player non usa blur full-screen live a ogni frame. Un cambio traccia può avviare bake di più texture e layer |
| app/src/main/kotlin/app/vibra/ui/detail/VibraBlurReveal.kt:58-95; app/src/main/kotlin/app/vibra/ui/player/VibraPlayer.kt:2928-2951; app/src/main/kotlin/app/vibra/ui/lyrics/VibraLyricsList.kt:758-779; app/src/main/kotlin/app/vibra/ui/motion/LiquidGoo.kt:145-186,330-343 | RenderEffect di dettaglio, timer, testo e goo; scala del relativo layer (non ridotta nel codice chiamante) | LRU per blur/lyrics e remember per gli effetti del timer/goo; il goo è attivo solo durante morph | Non emerge allocazione RenderEffect continua per frame; le cache hanno miss quando cambia radius/shape |
| app/src/main/kotlin/app/vibra/ui/player/VibraQueue.kt:296-315 | Fade DstIn su un graphicsLayer Offscreen grande quanto il viewport della queue | Attivato quando top/bottom edge fade è visibile | Un FBO di viewport durante scroll/apertura queue; non è un FBO per riga, ma è il principale Offscreen da provare a sostituire/limitare |
| app/src/main/kotlin/app/vibra/ui/components/VibraAtmosphere.kt:557-621 | Wallpaper con rememberInfiniteTransition, durata 180 s; blob disegnati a scala contenitore | Loop presente solo con ambientMotionAllowed e LocalChromeBlurEnabled | Infinito ma con gate di motion/chrome; verificare che LocalChromeBlurEnabled sia spento per pagine coperte |
| app/src/main/kotlin/app/vibra/ui/components/VibraAtmosphere.kt:392-404; app/src/main/kotlin/app/vibra/ui/blocks/VibraBlockCards.kt:274; app/src/main/kotlin/moe/rukamori/archivetune/ui/component/LyricsV2.kt:498,684; app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/YearInMusicScreen.kt:791 | Tutti i callsite Modifier.blur trovati; quelli ultimi due sono schermate legacy | I primi due sono gated da composizione/URL o alpha, non da un gate globale isActive | Nessun .blur in loop per frame identificato; il blur di ArtworkAtmosphere resta full surface |

GraphicsLayer Offscreen espliciti aggiuntivi: ArtworkPress.kt:67 solo durante press; VibraMediaDetailBackdrop.kt:329 e VibraArtistDetail.kt:685 durante reveal; CoverStage.kt:270 e CanvasVideo.kt:420 durante maschere/transizioni player; UnifiedCoverField.kt:128; schermate Lyrics legacy. Non sono il fade di una LazyColumn Home.

## Immagini e hot path

| Area | Fatti nel sorgente | Valutazione |
|---|---|---|
| Loader globale | `moe/rukamori/archivetune/App.kt:468-484,520-526`: Coil abilita crossfade e hardware bitmap da API P, memory cache attiva e disk cache configurabile (default 512 MiB) | Config favorevole a riuso; questi dati non provano che ogni immagine visibile sia già residente |
| Request artwork | `VibraArtwork.kt:167-206`: request/model ricordati per URL e size; URL Google/YouTube ridimensionate lato CDN dove supportato, altrimenti decode con `.size(sizePx,sizePx)` | Le richieste visibili in questo componente hanno una size esplicita; non risulta decode full-size sistematico da questo path |
| Palette | `performance/ArtworkPalettes.kt:16-23,83-115`: lavoro su `Dispatchers.Default`, request software limitata a circa 160 px, cache condivisa limitata | Non emerge estrazione Palette sincrona sul main; miss cache e download possono comunque concorrere durante handoff |
| Lista/queue | `VibraQueue.kt:458-461`: item lazy con key/contentType; `VibraPlayer.kt:351-359`: next index viene dal player e lo skip usa `seekToNext` | Cambio traccia O(1) nell'hot path osservato; nessuna ricostruzione esplicita O(n) della queue in questo percorso |
| Gesture | `VibraPlayer.kt:2181-2186` conserva callback/stato aggiornati con `rememberUpdatedState`; `dock/VibraDock.kt:950-1012` gestisce seek con bounds/progress correnti | Nessuna cattura stale evidente nei gesture esaminati. I test sintetici non misurano il costo dei singoli callback |
| Handoff | `VibraPlayer.kt:816-855` avvia bake del backdrop al cambio metadata e dei vicini dopo il settle; `CoverStage.kt:580-659,1186` crea bitmap/layer a 1/4 | È il candidato più concreto a lavoro concorrente agli skip; verificare thread e tempi con trace prima di attribuire i frame lenti |

Nel checkout sono inoltre presenti loop animati gated da `ambientMotionAllowed` e `LocalChromeBlurEnabled` (`VibraAtmosphere.kt:506-548,557-621`) e un loop `withFrameNanos` per l'onda About (`settings/VibraAboutWaveShader.kt:140-152`), confinato alla schermata impostazioni. Non è stato trovato un loop infinito dentro StatsAmbientGlow o MoodHeroAtmosphere. Le letture UI di stato continuo sono soprattutto in draw/layer nei componenti esaminati; questa ricerca mirata non equivale a una scansione statica completa di ogni composable.

## Lista fix ordinata

### P0 — critico

Nessun difetto P0 dimostrato dai dati raccolti.

### P1 — alto

1. **Mantenere P1: rebuild AGSL header sullo scroll.** VibraHomeHeaderGrid.kt:520-532,540-602. Quando cambia scrollStep il percorso draw chiama rebuild: reregistra sorgente e cache e crea gli effetti H/V RuntimeShader. Il sorgente è a metà risoluzione, ma il lavoro cade nel frame che attraversa il bucket. Fix chirurgico: precreare/cache separata per i sei step fuori dal gesto, oppure interpolare le bitmap rest/scrolled già pronte; draw deve solo riprodurre il nodo già disponibile. Rilanciare il benchmark Home e confrontare slow UI/issue e P95.

2. **P1 da profilare: bake del backdrop durante handoff traccia/player.** VibraPlayer.kt:816-828,836-856 chiama backdropBaker.bake da LaunchedEffect al variare metadata/URL e dopo il settle; CoverStage.kt:580-659 renderizza due bitmap per URL, creando GraphicsLayer e output a 1/4. Non c'è un dispatcher esplicito nel chiamante per il rendering. Verificare con Perfetto se il bake o la lettura delle immagini ricade sul main/render thread durante gli skip; limitare i vicini al bisogno e mantenere il bake fuori dai frame di interazione.

### P2 — medio

1. **Riclassificato da P1 a P2: geometria ArtworkFlightScene.** ArtworkFlightScene.kt:141-174 crea Path, FloatArray(4), Matrix e Outline.Generic in createOutline durante la fase poligonale del morph. È allocazione per frame nella transizione player, ma gfxinfo aggregato non separa i frame flight; mantenere fix mirato al riuso di path/matrice/buffer senza cambiare la sagoma. Riportare a P1 solo se trace del player conferma correlazione.
2. **Ridurre FBO del fade queue.** VibraQueue.kt:298-315 imposta Offscreen sull'intero viewport quando le edge fade sono attive. Valutare mask/render path condiviso o layer più stretto, preservando il fade; verificare GPU durante apertura e scroll queue.
3. **Controllare blur card full-surface.** VibraAtmosphere.kt:392-405 e VibraBlockCards.kt:198-205; input decodificato a 96 px ma renderizzato e blur-rasterizzato sulla superficie card. Cache/precuocere una texture ridotta o confinare il blur a un layer più piccolo; confrontare scroll con bitmap cache fredda e calda.
4. **Raccogliere profilo startup Release.** ART è verify/install e non speed-profile; profileinstaller è dipendenza ma baseline-prof.txt manca dal tree. Generare/impacchettare profilo baseline per startup/player entry e poi verificare status ART, senza confondere questo lavoro con la causa degli spike interattivi misurati.
5. **Tenere sotto controllo upload immagini, senza trattarli come causa primaria.** Slow bitmap uploads 9/0/1 nei tre livelli Release, contro 25 nella precedente prova DEBUG. App.kt:468-484 abilita hardware bitmap, memory cache e disk cache configurabile (default 512 MiB); VibraArtwork.kt:167-206 ricorda il model per URL/size e applica resize/size; ArtworkPalettes.kt:16-23,83-115 ha cache limitata e Palette su coroutine, con request software 160 px. Se un benchmark a cache fredda ripete gli upload, associare URL e dimensione ai frame prima di cambiare decode/cache.

## Script di verifica riutilizzabile

PowerShell su Windows; una singola chiamata adb shell contiene tutti i gesti del relativo livello. Partire dall'app Home con player chiuso; il livello precedente termina su Home. Fare il warmup una volta prima del primo reset. I bounds sono quelli XML riportati sopra.

~~~powershell
$adb = "$env:ANDROID_SDK_ROOT\platform-tools\adb.exe"
$serial = "R5CW81QWV1F"
$pkg = "vibra.music.com"

& $adb devices
& $adb -s $serial shell am start -n vibra.music.com/moe.rukamori.archivetune.MainActivity
# Confermare topResumedActivity e che la UI sia Home. Warmup: due scroll.
& $adb -s $serial shell input swipe 540 1700 540 750 280
& $adb -s $serial shell input swipe 540 750 540 1700 280

# LIVELLO 1 — reset, Home; 6 scroll Home, Account/Profilo (Libreria integrata), 4 scroll;
# 2 aperture/chiusure pulite; scrub, 2 cambi traccia, chiusura drag.
& $adb -s $serial shell dumpsys gfxinfo $pkg reset
$gestures = 'for i in 1 2 3 4 5 6; do input swipe 540 1700 540 750 280; sleep 0.4; done; input tap 140 2168; sleep 0.8; for i in 1 2 3 4; do input swipe 540 1700 540 750 280; sleep 0.4; done; input tap 120 190; sleep 0.8; for i in 1 2; do input tap 540 2168; sleep 0.7; input tap 120 190; sleep 0.7; done; input tap 540 2168; sleep 0.7; input swipe 120 1708 940 1708 300; sleep 0.9; input tap 325 1947; sleep 0.9; input tap 755 1947; sleep 0.9; input swipe 540 500 540 2200 400'
& $adb -s $serial shell $gestures
& $adb -s $serial shell dumpsys activity activities | Select-String "topResumedActivity"
& $adb -s $serial shell dumpsys gfxinfo $pkg
& $adb -s $serial shell dumpsys gfxinfo $pkg framestats

# LIVELLO 2 — reset, Home; 10 fling totali alternati (5 Home, 5 Profilo);
# 4 cicli player tap/drag alternati; 2 scrub e 4 skip.
& $adb -s $serial shell dumpsys gfxinfo $pkg reset
$gestures = 'input swipe 540 1700 540 750 110; sleep 0.12; input swipe 540 750 540 1700 110; sleep 0.12; input swipe 540 1700 540 750 110; sleep 0.12; input swipe 540 750 540 1700 110; sleep 0.12; input swipe 540 1700 540 750 110; input tap 140 2168; input swipe 540 750 540 1700 110; sleep 0.12; input swipe 540 1700 540 750 110; sleep 0.12; input swipe 540 750 540 1700 110; sleep 0.12; input swipe 540 1700 540 750 110; sleep 0.12; input swipe 540 750 540 1700 110; input tap 120 190; for i in 1 2 3 4; do input tap 540 2168; sleep 0.25; if [ $((i % 2)) -eq 1 ]; then input tap 120 190; else input swipe 540 500 540 2200 150; fi; sleep 0.25; done; input tap 540 2168; sleep 0.25; input swipe 120 1708 940 1708 100; sleep 0.3; input swipe 940 1708 120 1708 100; sleep 0.3; input tap 325 1947; sleep 0.3; input tap 755 1947; sleep 0.3; input tap 325 1947; sleep 0.3; input tap 755 1947; sleep 0.3; input swipe 540 500 540 2200 150'
& $adb -s $serial shell $gestures
& $adb -s $serial shell dumpsys activity activities | Select-String "topResumedActivity"
& $adb -s $serial shell dumpsys gfxinfo $pkg
& $adb -s $serial shell dumpsys gfxinfo $pkg framestats

# LIVELLO 3 — reset, Home; 14 fling inversi totali (7 Home, 7 Profilo), nessuna pausa;
# 6 cicli tap + 120 ms + drag opposto; 6 skip e scrub senza attesa.
& $adb -s $serial shell dumpsys gfxinfo $pkg reset
$gestures = 'for i in 1 2 3 4 5 6 7; do if [ $((i % 2)) -eq 1 ]; then input swipe 540 1700 540 750 65; else input swipe 540 750 540 1700 65; fi; done; input tap 140 2168; for i in 1 2 3 4 5 6 7; do if [ $((i % 2)) -eq 1 ]; then input swipe 540 750 540 1700 65; else input swipe 540 1700 540 750 65; fi; done; input tap 120 190; for i in 1 2 3 4 5 6; do input tap 540 2168; sleep 0.12; input swipe 540 500 540 2200 70; done; input tap 540 2168; input tap 755 1947; input tap 325 1947; input tap 755 1947; input tap 325 1947; input tap 755 1947; input tap 325 1947; input swipe 120 1708 940 1708 70; input swipe 540 500 540 2200 70'
& $adb -s $serial shell $gestures
& $adb -s $serial shell dumpsys activity activities | Select-String "topResumedActivity"
& $adb -s $serial shell dumpsys gfxinfo $pkg
& $adb -s $serial shell dumpsys gfxinfo $pkg framestats
~~~

Per una comparazione valida, conservare refresh rate, package, schermata iniziale e warmup; leggere i 120 record framestats separatamente dai contatori totali gfxinfo. Nessun Perfetto/FrameTimeline è stato registrato in questo audit.
