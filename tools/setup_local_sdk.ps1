$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
Add-Type -AssemblyName System.IO.Compression.FileSystem

$androidRoot = "C:\Android"
$downloadDir = Join-Path $androidRoot ".downloads"
$jdkHome = Join-Path $androidRoot "jdk-21"
$gradleHome = Join-Path $androidRoot "gradle-8.12.1"
$sdkRoot = Join-Path $androidRoot "Sdk"
$cmdlineLatest = Join-Path $sdkRoot "cmdline-tools\latest"
$sdkManager = Join-Path $cmdlineLatest "bin\sdkmanager.bat"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)

New-Item -ItemType Directory -Force -Path $androidRoot, $downloadDir, $sdkRoot | Out-Null

function Invoke-FileDownload {
    param(
        [Parameter(Mandatory = $true)][string]$Url,
        [Parameter(Mandatory = $true)][string]$Destination
    )
    if ((Test-Path $Destination) -and ((Get-Item $Destination).Length -gt 102400)) {
        Write-Host "[skip] Cached archive exists: $Destination"
        return
    }
    $tmpFile = "$Destination.part"
    if (Test-Path $tmpFile) { Remove-Item -Force $tmpFile }
    Write-Host "[download] $Url -> $Destination"
    & curl.exe -fL --retry 3 --connect-timeout 30 -o $tmpFile $Url
    if ($LASTEXITCODE -ne 0) {
        throw "curl.exe failed downloading $Url (exit code $LASTEXITCODE)"
    }
    Move-Item -Force $tmpFile $Destination
}

# 1. Portable Eclipse Adoptium Temurin OpenJDK 21
$javaExe = Join-Path $jdkHome "bin\java.exe"
if (-not (Test-Path $javaExe)) {
    $jdkZip = Join-Path $downloadDir "temurin-jdk21-win-x64.zip"
    Invoke-FileDownload `
        -Url "https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jdk/hotspot/normal/eclipse" `
        -Destination $jdkZip

    $extractTmp = Join-Path $androidRoot ".tmp-jdk21"
    if (Test-Path $extractTmp) { Remove-Item -Recurse -Force $extractTmp }
    Write-Host "[extract] OpenJDK 21 -> $jdkHome"
    [System.IO.Compression.ZipFile]::ExtractToDirectory($jdkZip, $extractTmp)

    $extractedJava = Get-ChildItem -Path $extractTmp -Recurse -Filter "java.exe" |
        Where-Object { $_.FullName -match "\\bin\\java\.exe$" } |
        Select-Object -First 1
    if (-not $extractedJava) {
        throw "java.exe not found inside extracted OpenJDK archive"
    }
    $extractedRoot = Split-Path (Split-Path $extractedJava.FullName -Parent) -Parent
    if (Test-Path $jdkHome) { Remove-Item -Recurse -Force $jdkHome }
    Move-Item -Force $extractedRoot $jdkHome
    if (Test-Path $extractTmp) { Remove-Item -Recurse -Force $extractTmp }
} else {
    Write-Host "[ok] OpenJDK 21 already installed at $jdkHome"
}

$env:JAVA_HOME = $jdkHome
$env:ANDROID_HOME = $sdkRoot
$env:ANDROID_SDK_ROOT = $sdkRoot
$env:PATH = "$jdkHome\bin;$env:PATH"

# 2. Official Gradle 8.12.1 + Gradle Wrapper generation
$gradleBat = Join-Path $gradleHome "bin\gradle.bat"
if (-not (Test-Path $gradleBat)) {
    $gradleZip = Join-Path $downloadDir "gradle-8.12.1-bin.zip"
    Invoke-FileDownload `
        -Url "https://services.gradle.org/distributions/gradle-8.12.1-bin.zip" `
        -Destination $gradleZip

    $extractTmp = Join-Path $androidRoot ".tmp-gradle"
    if (Test-Path $extractTmp) { Remove-Item -Recurse -Force $extractTmp }
    Write-Host "[extract] Gradle 8.12.1 -> $gradleHome"
    [System.IO.Compression.ZipFile]::ExtractToDirectory($gradleZip, $extractTmp)
    $innerGradle = Join-Path $extractTmp "gradle-8.12.1"
    if (-not (Test-Path $innerGradle)) {
        throw "gradle-8.12.1 directory not found inside archive"
    }
    if (Test-Path $gradleHome) { Remove-Item -Recurse -Force $gradleHome }
    Move-Item -Force $innerGradle $gradleHome
    if (Test-Path $extractTmp) { Remove-Item -Recurse -Force $extractTmp }
} else {
    Write-Host "[ok] Gradle 8.12.1 already installed at $gradleHome"
}

$wrapperJar = Join-Path $repoRoot "gradle\wrapper\gradle-wrapper.jar"
$wrapperProps = Join-Path $repoRoot "gradle\wrapper\gradle-wrapper.properties"
$gradlewUnix = Join-Path $repoRoot "gradlew"
$gradlewWin = Join-Path $repoRoot "gradlew.bat"

if (-not ((Test-Path $wrapperJar) -and (Test-Path $wrapperProps) -and (Test-Path $gradlewUnix) -and (Test-Path $gradlewWin))) {
    Write-Host "[wrapper] Generating official Gradle 8.12.1 Wrapper into $repoRoot"
    $wrapperTmp = Join-Path $androidRoot ".tmp-wrapper-gen"
    if (Test-Path $wrapperTmp) { Remove-Item -Recurse -Force $wrapperTmp }
    New-Item -ItemType Directory -Force -Path $wrapperTmp | Out-Null
    [System.IO.File]::WriteAllText((Join-Path $wrapperTmp "settings.gradle.kts"), "rootProject.name = `"wrapper-gen`"`n", $utf8NoBom)

    Push-Location $wrapperTmp
    try {
        & $gradleBat wrapper --gradle-version 8.12.1 --distribution-type bin --no-daemon
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle wrapper generation failed with exit code $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }

    New-Item -ItemType Directory -Force -Path (Join-Path $repoRoot "gradle\wrapper") | Out-Null
    Copy-Item -Force (Join-Path $wrapperTmp "gradlew") $gradlewUnix
    Copy-Item -Force (Join-Path $wrapperTmp "gradlew.bat") $gradlewWin
    Copy-Item -Force (Join-Path $wrapperTmp "gradle\wrapper\gradle-wrapper.jar") $wrapperJar
    Copy-Item -Force (Join-Path $wrapperTmp "gradle\wrapper\gradle-wrapper.properties") $wrapperProps
    Remove-Item -Recurse -Force $wrapperTmp
} else {
    Write-Host "[ok] Gradle Wrapper files already present in $repoRoot"
}

# Ensure gradlew always uses LF line endings for Linux CI compatibility
$gradlewContent = [System.IO.File]::ReadAllText($gradlewUnix, $utf8NoBom) -replace "`r`n", "`n"
[System.IO.File]::WriteAllText($gradlewUnix, $gradlewContent, $utf8NoBom)

# 3. Android Command-Line Tools
if (-not (Test-Path $sdkManager)) {
    $cmdZip = Join-Path $downloadDir "commandlinetools-win-latest.zip"
    try {
        Invoke-FileDownload `
            -Url "https://dl.google.com/android/repository/commandlinetools-win-17093898_latest.zip" `
            -Destination $cmdZip
    } catch {
        Write-Warning "Primary cmdline-tools URL failed, falling back to 11076708_latest.zip"
        Invoke-FileDownload `
            -Url "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip" `
            -Destination $cmdZip
    }

    $extractTmp = Join-Path $androidRoot ".tmp-cmdline"
    if (Test-Path $extractTmp) { Remove-Item -Recurse -Force $extractTmp }
    Write-Host "[extract] Android Command-Line Tools -> $cmdlineLatest"
    [System.IO.Compression.ZipFile]::ExtractToDirectory($cmdZip, $extractTmp)
    $innerCmd = Join-Path $extractTmp "cmdline-tools"
    if (-not (Test-Path $innerCmd)) {
        throw "cmdline-tools folder not found inside archive"
    }
    New-Item -ItemType Directory -Force -Path (Split-Path $cmdlineLatest -Parent) | Out-Null
    if (Test-Path $cmdlineLatest) { Remove-Item -Recurse -Force $cmdlineLatest }
    Move-Item -Force $innerCmd $cmdlineLatest
    if (Test-Path $extractTmp) { Remove-Item -Recurse -Force $extractTmp }
} else {
    Write-Host "[ok] Android Command-Line Tools already installed at $cmdlineLatest"
}

# 4. Accept SDK licenses and install API 36 packages
$androidJar36 = Join-Path $sdkRoot "platforms\android-36\android.jar"
$aapt2Exe = Join-Path $sdkRoot "build-tools\36.0.0\aapt2.exe"
$adbExe = Join-Path $sdkRoot "platform-tools\adb.exe"
$androidCliExe = Join-Path $cmdlineLatest "bin\android.exe"

if (-not ((Test-Path $androidJar36) -and (Test-Path $aapt2Exe) -and (Test-Path $adbExe))) {
    if (Test-Path $androidCliExe) {
        Write-Host "[android-cli] Installing platform-tools, platforms;android-36, build-tools;36.0.0..."
        & $androidCliExe --no-metrics "--sdk=$sdkRoot" sdk install "platform-tools" "platforms;android-36" "build-tools;36.0.0"
        if ($LASTEXITCODE -ne 0) {
            throw "android.exe sdk install failed with exit code $LASTEXITCODE"
        }
    } else {
        Write-Host "[sdkmanager] Accepting Android SDK licenses and installing packages via --package_file..."
        $yesStream = ("y`r`n" * 40)
        $yesStream | & $sdkManager "--sdk_root=$sdkRoot" --licenses | Out-Null

        $pkgListFile = Join-Path $downloadDir "sdk-packages.txt"
        [System.IO.File]::WriteAllText($pkgListFile, "platform-tools`nplatforms;android-36`nbuild-tools;36.0.0`n", $utf8NoBom)
        $yesStream | & $sdkManager "--sdk_root=$sdkRoot" "--package_file=$pkgListFile"
        if ($LASTEXITCODE -ne 0) {
            throw "sdkmanager package installation failed with exit code $LASTEXITCODE"
        }
    }
} else {
    Write-Host "[ok] Android SDK API 36 packages already installed"
}

if (-not (Test-Path $androidJar36)) {
    throw "Missing expected Android 36 platform jar: $androidJar36"
}

# 5. Write gitignored local.properties (UTF-8 without BOM)
$localPropsPath = Join-Path $repoRoot "local.properties"
[System.IO.File]::WriteAllText($localPropsPath, "sdk.dir=C\:\\Android\\Sdk`n", $utf8NoBom)
Write-Host "[ok] Wrote $localPropsPath"
Write-Host "[done] Local JDK 21 + Gradle 8.12.1 + Android SDK 36 toolchain is ready."
