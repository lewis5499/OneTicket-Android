param([switch]$Offline, [switch]$Publish)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$jdk = 'C:\Program Files\Android\Android Studio\jbr'
if (-not $env:JAVA_HOME -and (Test-Path $jdk)) { $env:JAVA_HOME = $jdk }
if (-not $env:JAVA_HOME) { throw 'JAVA_HOME is not set (JDK 17+ required; Android Studio JBR works).' }
Set-Location -LiteralPath $root
$gradleArgs = @(':app:assembleRelease', ':app:assembleDebug', ':mockdamai:assembleDebug', '--console=plain')
if ($Offline) { $gradleArgs += '--offline' }
& .\gradlew.bat @gradleArgs
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
if (-not $Publish) {
    Write-Output 'Built APKs under app/build/outputs and mockdamai/build/outputs. The tracked dist/ release snapshot was left unchanged; run scripts\build.cmd -Offline -Publish to refresh dist/.'
    exit 0
}
New-Item -ItemType Directory -Force -Path (Join-Path $root 'dist') | Out-Null
Copy-Item (Join-Path $root 'app\build\outputs\apk\release\app-release.apk') (Join-Path $root 'dist\OneTicket-v1.3.0.apk') -Force
Copy-Item (Join-Path $root 'app\build\outputs\apk\debug\app-debug.apk') (Join-Path $root 'dist\OneTicket-v1.3.0-debug.apk') -Force
Copy-Item (Join-Path $root 'mockdamai\build\outputs\apk\debug\mockdamai-debug.apk') (Join-Path $root 'dist\mockdamai-test-fixture.apk') -Force
$hashes = Get-FileHash (Join-Path $root 'dist\OneTicket-v1.3.0.apk'), (Join-Path $root 'dist\OneTicket-v1.3.0-debug.apk'), (Join-Path $root 'dist\mockdamai-test-fixture.apk') -Algorithm SHA256
$hashes | ForEach-Object { $_.Hash + '  ' + [System.IO.Path]::GetFileName($_.Path) } | Set-Content -LiteralPath (Join-Path $root 'dist\SHA256SUMS.txt') -Encoding ASCII
Write-Output 'Published dist/OneTicket-v1.3.0.apk (sideload-signed), debug APK, mock fixture and SHA256SUMS.txt.'
