# Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
# Pre-warms Gradle Daemon and Kotlin Compile Daemon outside ephemeral agent shells.

$ErrorActionPreference = "Stop"

$javaHome = "C:\Program Files\Android\Android Studio\jbr"
if (-not (Test-Path -LiteralPath $javaHome -PathType Container)) {
    Write-Error "JAVA_HOME non trovato: '$javaHome'. Installa Android Studio o verifica il percorso del JBR."
    exit 1
}

$env:JAVA_HOME = $javaHome
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path

Push-Location $repoRoot
try {
    Write-Host "[Vibra] Warmup Gradle + Kotlin Compile Daemon in $repoRoot..."
    & .\gradlew.bat :app:compileFossMobileArm64DebugKotlin --offline
    if ($LASTEXITCODE -ne 0) {
        exit $LASTEXITCODE
    }

    Write-Host "[Vibra] Stato daemon:"
    & .\gradlew.bat --status
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
