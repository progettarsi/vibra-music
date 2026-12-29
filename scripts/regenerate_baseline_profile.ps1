<#
.SYNOPSIS
    Regenerates app/src/main/baseline-prof.txt via the :baselineprofile Macrobenchmark module
    and validates R8 ART profile compilation.

.DESCRIPTION
    Runs the full milestone regeneration workflow against an isolated `.benchmark` package
    (`vibra.music.com.benchmark`), never modifying `vibra.music.com` or `vibra.music.com.beta`:
      1. Builds and installs the nonMinifiedBenchmark APK.
      2. Bootstraps onboarding in `.benchmark` via StartupBenchmarkSetupActivity.
      3. Runs BaselineProfileGenerator on the connected device/emulator.
      4. Merges & LF-normalizes the collected HRF profile into app/src/main/baseline-prof.txt.
      5. Verifies :app:compileFossMobileArm64ReleaseArtProfile parses the resulting profile cleanly.

.PARAMETER Distribution
    Product flavor distribution (default: foss).

.PARAMETER Abi
    Target ABI flavor (default: arm64).

.PARAMETER Serial
    Optional ADB device serial (sets ANDROID_SERIAL for Gradle connected tests).

.PARAMETER SuppressEmulatorError
    Pass androidx.benchmark.suppressErrors=EMULATOR when collecting on an AVD emulator.
#>
param(
    [ValidateSet("foss", "gms")]
    [string]$Distribution = "foss",
    [ValidateSet("arm64", "universal")]
    [string]$Abi = "arm64",
    [string]$Serial = "",
    [switch]$SuppressEmulatorError
)

$ErrorActionPreference = "Stop"

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
Push-Location $repoRoot
try {
    if (-not $env:JAVA_HOME -or -not (Test-Path $env:JAVA_HOME)) {
        $jbr = "C:\Program Files\Android\Android Studio\jbr"
        if (Test-Path $jbr) {
            $env:JAVA_HOME = $jbr
        }
    }
    $defaultSdk = Join-Path $env:LOCALAPPDATA "Android\Sdk"
    if ((-not $env:ANDROID_HOME -or -not (Test-Path $env:ANDROID_HOME)) -and (Test-Path $defaultSdk)) {
        $env:ANDROID_HOME = $defaultSdk
    }
    if ((-not $env:ANDROID_SDK_ROOT -or -not (Test-Path $env:ANDROID_SDK_ROOT)) -and $env:ANDROID_HOME -and (Test-Path $env:ANDROID_HOME)) {
        $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
    }
    if ($Serial) {
        $env:ANDROID_SERIAL = $Serial
    }

    $adb = if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "platform-tools\adb.exe" } else { Join-Path $defaultSdk "platform-tools\adb.exe" }
    if (-not (Test-Path $adb)) { $adb = "adb" }

    $capDist = $Distribution.Substring(0, 1).ToUpperInvariant() + $Distribution.Substring(1)
    $capAbi = $Abi.Substring(0, 1).ToUpperInvariant() + $Abi.Substring(1)
    $installTask = ":app:install${capDist}Mobile${capAbi}NonMinifiedBenchmark"
    $artProfileTask = ":app:compile${capDist}Mobile${capAbi}ReleaseArtProfile"

    Write-Host "==> [1/4] Installing isolated benchmark target ($installTask)..." -ForegroundColor Cyan
    & .\gradlew.bat $installTask
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    Write-Host "==> [2/4] Bootstrapping onboarding on vibra.music.com.benchmark..." -ForegroundColor Cyan
    $adbArgs = @()
    if ($Serial) { $adbArgs += @("-s", $Serial) }
    $adbArgs += @(
        "shell", "am", "start", "-W",
        "-n", "vibra.music.com.benchmark/app.vibra.startup.StartupBenchmarkSetupActivity",
        "--es", "experiment", "combined",
        "--ez", "bootstrap", "true"
    )
    & $adb @adbArgs
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    $shortBuildDirArg = $null
    if ($repoRoot.Length -gt 45 -and $env:TEMP) {
        $shortBuildDir = Join-Path $env:TEMP "vbp"
        $shortBuildDirArg = "-PbaselineBuildDir=$shortBuildDir"
    }

    Write-Host "==> [3/4] Collecting Baseline Profile via :baselineprofile..." -ForegroundColor Cyan
    $gradleArgs = @(
        ":baselineprofile:connectedNonMinifiedBenchmarkAndroidTest",
        "-PenableBaselineProfiles=true",
        "-PbaselineDistribution=$Distribution",
        "-PbaselineAbi=$Abi",
        "-Pandroid.testInstrumentationRunnerArguments.class=app.vibra.benchmark.BaselineProfileGenerator"
    )
    if ($shortBuildDirArg) {
        $gradleArgs += $shortBuildDirArg
    }
    if ($SuppressEmulatorError) {
        $gradleArgs += "-Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR"
    }
    & .\gradlew.bat @gradleArgs
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    Write-Host "==> [4/4] Syncing HRF profile into app/src/main/baseline-prof.txt and validating R8 ART compilation..." -ForegroundColor Cyan
    $syncArgs = @(
        ":baselineprofile:syncBaselineProfile",
        "-PenableBaselineProfiles=true",
        "-PbaselineDistribution=$Distribution",
        "-PbaselineAbi=$Abi"
    )
    if ($shortBuildDirArg) {
        $syncArgs += $shortBuildDirArg
    }
    & .\gradlew.bat @syncArgs
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    & .\gradlew.bat $artProfileTask "-PvibraBeta=true"
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    Write-Host "Baseline Profile regeneration and validation completed successfully." -ForegroundColor Green
} finally {
    Pop-Location
}
