param([string]$Serial = '')
$ErrorActionPreference = 'Continue'
$adb = Join-Path $PSScriptRoot 'platform-tools\adb.exe'
$shizukuApk = Join-Path $PSScriptRoot 'Shizuku-v13.6.0.apk'
if (-not (Test-Path -LiteralPath $adb)) { throw 'platform-tools\adb.exe not found' }
Write-Host 'Connecting to phone... Enable USB debugging and allow this computer.'
& $adb start-server | Out-Null
if (-not $Serial) {
    $list = & $adb devices | Where-Object { $_ -match "^\S+\s+device$" }
    $pick = $list | Where-Object { $_ -notmatch '^emulator-' } | Select-Object -First 1
    if (-not $pick) { $pick = $list | Select-Object -First 1 }
    if (-not $pick) { throw 'No authorized Android phone found. Enable USB debugging, connect USB, and tap Allow on the phone.' }
    $Serial = (($pick -split '\s+')[0]).Trim()
}
Write-Host "Device: $Serial"
$pkg = 'moe.shizuku.privileged.api'
$installed = & $adb -s $Serial shell pm list packages $pkg
if ($installed -notmatch "package:$pkg") {
    Write-Host 'Shizuku is not installed. Installing Shizuku-v13.6.0.apk ...'
    & $adb -s $Serial install -r $shizukuApk | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Failed to install Shizuku APK' }
}
# Launch Shizuku once so first-run initialization is complete.
& $adb -s $Serial shell monkey -p $pkg -c android.intent.category.LAUNCHER 1 2>$null | Out-Null
Start-Sleep -Milliseconds 800
$line = & $adb -s $Serial shell pm path $pkg | Select-Object -First 1
if (-not $line) { throw 'Cannot resolve Shizuku install path' }
$base = $line.Trim() -replace '^package:', ''
$dir = $base.Substring(0, $base.LastIndexOf('/'))
$abi = (& $adb -s $Serial shell getprop ro.product.cpu.abi | Select-Object -First 1).Trim()
$candidates = @("$dir/lib/arm64/libshizuku.so", "$dir/lib/arm/libshizuku.so")
$starter = $null
foreach ($c in $candidates) {
    $exists = & $adb -s $Serial shell "test -f '$c' && echo yes" 2>$null
    if ($exists -match 'yes') { $starter = $c; break }
}
if (-not $starter) { throw 'libshizuku.so starter not found. Open Shizuku on the phone and use Start via wireless debugging.' }
Write-Host "Starting Shizuku ($abi) ..."
& $adb -s $Serial shell $starter
Write-Host 'Done. Open Shizuku app on the phone and check that it says Shizuku is running.'
