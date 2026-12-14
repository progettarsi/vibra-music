## 1. Allineamento Codice vs Trace

- `git rev-parse --short HEAD`: `b6b1cce`; il tag di release `v1.7.1` indicato nel README è `4f1a54b`, quindi HEAD non coincide con quel commit. Configurazione standard Gradle (senza `-PvibraBeta=true`): `versionName=1.7.1`, `versionCode=27`; i valori corrispondono alla versione del trace, ma non dimostrano che questo working tree sia il sorgente della release.
- `git status --short` sui file copiati: `M` `VibraAtmosphere.kt`, `VibraHomeHeaderGrid.kt`, `VibraDock.kt`, `VibraHomeScreen.kt`, `LiquidSheet.kt`, `ArtworkFlightScene.kt`, `CoverStage.kt`, `VibraQueue.kt`; `VibraBlockCards.kt` pulito. Gli otto file marcati `M` sono stati copiati dal working tree attuale senza modificarne il contenuto.
- Build eseguita: `:app:assembleGmsMobileArm64Release -PenableComposeCompilerReports=true`; esito `BUILD SUCCESSFUL` (Gradle 9.8.1, 122 task, 4m45s). Anche `:app:compileGmsMobileArm64ReleaseKotlin -PenableComposeCompilerReports=true --rerun-tasks` termina `BUILD SUCCESSFUL`.

## 2. Configurazione Gradle & Compiler (`app/build.gradle.kts`)

- Kotlin/Compose Compiler plugin: Kotlin `2.4.21` (`gradle/libs.versions.toml`). Non c’è un override esplicito Strong Skipping in `app/build.gradle.kts`; l’ultimo `app-module.json` compiler disponibile riporta `featureFlags.StrongSkipping=true`.
- Stability configuration: `composeCompiler.stabilityConfigurationFiles` include `app/compose_compiler_config.conf`. Target Java/Kotlin: Java 21, `jvmToolchain(21)`, `compilerOptions.jvmTarget=JVM_21`; non è presente un blocco `kotlinOptions` legacy.
- Release: `isMinifyEnabled=true`, `isShrinkResources=true`; regole `proguard-android-optimize.txt` e `app/proguard-rules.pro`. Le regole app conservano attributi `RuntimeVisibleAnnotations`, `AnnotationDefault`, `Signature`, `*Annotation*`, `EnclosingMethod`, `InnerClasses`; `-dontwarn kotlinx.coroutines.**`. Non risultano regole `-keep` specifiche per Compose.
- Baseline profile: dipendenza `androidx.profileinstaller:profileinstaller:1.4.1`; `:baselineprofile` è incluso solo con `-PenableBaselineProfiles=true` (`settings.gradle.kts:80-81`; raccolta Macrobenchmark). La build Release odierna ha eseguito `mergeGmsMobileArm64ReleaseStartupProfile UP-TO-DATE`; non è stato eseguito un task di raccolta profilo su dispositivo.

## 3. Compose Compiler Metrics (Reali)

- **Emissione nella compilazione odierna:** proprietà `-PenableComposeCompilerReports=true` passata sia alla build Release sia alla compilazione Kotlin forzata. Quest’ultima è riuscita; dopo aver svuotato esclusivamente `app/build/compose_metrics/`, il task non ha prodotto `*-classes.txt`, `*-composables.txt` o `*-module.json`. Gradle non ha emesso un errore di compilazione: esito `BUILD SUCCESSFUL`, output metriche assente. I file precedentemente presenti sono stati ripristinati e hanno timestamp `2026-11-29 17:10:16 +01:00`; i numeri sotto sono dati effettivi di quell’ultimo report compiler disponibile, **non verificati come aggiornati al working tree odierno**.
- `app-module.json` (ultimo output disponibile): composables totali **5299**; skippable **3757**; restartable **5111**; classi stable/effectively stable **814**, unstable **287**, uncertain **187** (`totalClasses=1288`). Il file segnala Strong Skipping `true`.
- **Top 25 non-skippable** nei package richiesti: l’ultimo `app-composables.txt` disponibile contiene **1** composable non-skippable (quindi meno di 25): `app.vibra.ui.player.rememberAddToPlaylistLauncher(metadata: MediaMetadata?)`; parametro compiler: `stable metadata: MediaMetadata?`. Non contiene parametri marcati `unstable` per questa firma.
- **Top 20 classi/modelli unstable usati come parametri nei composable sopra:** **0** nel perimetro estratto: la firma non ha parametri `unstable`, quindi non c’è un campo instability da attribuire senza inferenze manuali.

## 4. Mappa Path dei 9 File Copiati

| File in `audit_pack_2/` | Path originale nel repository | Righe |
|---|---|---:|
| `VibraHomeScreen.kt` | `app/src/main/kotlin/app/vibra/ui/home/VibraHomeScreen.kt` | 1454 |
| `VibraHomeHeaderGrid.kt` | `app/src/main/kotlin/app/vibra/ui/components/VibraHomeHeaderGrid.kt` | 982 |
| `VibraAtmosphere.kt` | `app/src/main/kotlin/app/vibra/ui/components/VibraAtmosphere.kt` | 620 |
| `VibraBlockCards.kt` | `app/src/main/kotlin/app/vibra/ui/blocks/VibraBlockCards.kt` | 1089 |
| `VibraDock.kt` | `app/src/main/kotlin/app/vibra/ui/dock/VibraDock.kt` | 1601 |
| `LiquidSheet.kt` | `app/src/main/kotlin/app/vibra/ui/motion/LiquidSheet.kt` | 179 |
| `CoverStage.kt` | `app/src/main/kotlin/app/vibra/ui/player/CoverStage.kt` | 1133 |
| `ArtworkFlightScene.kt` | `app/src/main/kotlin/app/vibra/ui/player/ArtworkFlightScene.kt` | 183 |
| `VibraQueue.kt` | `app/src/main/kotlin/app/vibra/ui/player/VibraQueue.kt` | 987 |
