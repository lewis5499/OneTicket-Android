param([switch]$Offline, [switch]$Publish, [switch]$Review)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$jdk = 'C:\Program Files\Android\Android Studio\jbr'
if (-not $env:JAVA_HOME -and (Test-Path -LiteralPath $jdk)) { $env:JAVA_HOME = $jdk }
if (-not $env:JAVA_HOME) { throw 'JAVA_HOME is not set (JDK 17+ required).' }
if ($Review -and $Publish) { throw 'Review packages cannot be published.' }
if ($Publish) {
    foreach ($key in @('ONETICKET_KEYSTORE','ONETICKET_STORE_PASSWORD','ONETICKET_KEY_ALIAS','ONETICKET_KEY_PASSWORD')) {
        if (-not [Environment]::GetEnvironmentVariable($key)) { throw "Missing release signing configuration: $key" }
    }
}
Set-Location -LiteralPath $root
$gradleArgs = @(':app:assembleDebug', ':app:testDebugUnitTest', ':app:lintDebug', '--console=plain')
if ($Review) { $gradleArgs += @('-PisolatedReview', ':app:assembleDebugAndroidTest') }
else { $gradleArgs += @(':app:assembleRelease', ':app:lintRelease') }
if ($Offline) { $gradleArgs += '--offline' }
& .\gradlew.bat @gradleArgs
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
if (-not $Publish) {
    Write-Output 'Built under app/build/outputs/apk/. Without ONETICKET_KEYSTORE, release builds are unsigned.'
    exit 0
}
$source = Join-Path $root 'app\build\outputs\apk\release'
$meta = Get-Content -LiteralPath (Join-Path $source 'output-metadata.json') -Raw | ConvertFrom-Json
$version = $meta.elements[0].versionName
if ($version -notmatch '^\d+\.\d+\.\d+$' -or $meta.applicationId -ne 'com.helmd.oneticket' -or
        $meta.elements[0].outputFile -ne 'app-release.apk') { throw 'Unexpected release metadata' }
$release = Join-Path $source 'app-release.apk'
$dist = Join-Path $root "dist\v$version"
New-Item -ItemType Directory -Force -Path $dist | Out-Null
$target = Join-Path $dist "OneTicket-v$version.apk"
Copy-Item -LiteralPath $release -Destination $target -Force
$hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $target).Hash
($hash + '  ' + [IO.Path]::GetFileName($target)) | Set-Content -Encoding ASCII -LiteralPath (Join-Path $dist 'SHA256SUMS.txt')
Write-Output "Local release ready: $target"
