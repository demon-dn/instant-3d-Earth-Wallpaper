$ErrorActionPreference = "Stop"

$env:JAVA_HOME = "C:\Android\jdk-21"
$env:ANDROID_HOME = "C:\Android\Sdk"
$env:ANDROID_SDK_ROOT = "C:\Android\Sdk"
$env:PATH = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:PATH"

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$localProps = Join-Path $repoRoot "local.properties"

if (-not (Test-Path $localProps)) {
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($localProps, "sdk.dir=C\:\\Android\\Sdk`n", $utf8NoBom)
}

$gradlewBat = Join-Path $repoRoot "gradlew.bat"
if (-not (Test-Path $gradlewBat)) {
    throw "gradlew.bat not found at $gradlewBat. Run tools/setup_local_sdk.ps1 first."
}

Push-Location $repoRoot
try {
    & $gradlewBat @args
    $exitCode = $LASTEXITCODE
} finally {
    Pop-Location
}

exit $exitCode
