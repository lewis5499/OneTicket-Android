# OneTicket ADB input bridge (PC companion)
# Runs on the PC while an Android phone is connected with USB debugging enabled.
# The OneTicket app listens on loopback port 18945; "adb forward" exposes it to this script.
# Commands from the app are executed as `adb shell input tap|swipe` (shell UID), which reaches
# real Damai's self-drawn buttons that ignore AccessibilityService gesture injection.
param([string]$Serial = '')

$ErrorActionPreference = 'Stop'
$adb = $null
$candidates = @()
if ($env:LOCALAPPDATA) { $candidates += (Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe') }
if ($env:ANDROID_SDK_ROOT) { $candidates += (Join-Path $env:ANDROID_SDK_ROOT 'platform-tools\adb.exe') }
if ($env:ANDROID_HOME) { $candidates += (Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe') }
foreach ($c in $candidates) { if ($c -and (Test-Path -LiteralPath $c)) { $adb = $c; break } }
if (-not $adb) {
    $cmd = Get-Command adb.exe -ErrorAction SilentlyContinue
    if ($cmd) { $adb = $cmd.Source }
}
if (-not $adb) { throw 'adb.exe not found. Set ANDROID_SDK_ROOT or put platform-tools on PATH.' }

if (-not $Serial) {
    $list = & $adb devices | Where-Object { $_ -match "^\S+\s+device$" }
    $pick = $list | Where-Object { $_ -notmatch '^emulator-' } | Select-Object -First 1
    if (-not $pick) { $pick = $list | Select-Object -First 1 }
    if (-not $pick) { throw 'No authorized Android device. Connect the phone with USB debugging enabled.' }
    $Serial = (($pick -split '\s+')[0]).Trim()
}

Write-Host "OneTicket ADB input bridge: device $Serial"
Write-Host 'Keep this window open while OneTicket is running. Press Ctrl+C to stop.'
$port = 18945
& $adb -s $Serial forward tcp:$port tcp:$port | Out-Null

while ($true) {
    $token = $null
    try {
        $line = & $adb -s $Serial logcat -d -s OneTicketBridge:I -t 5000 2>$null |
            Select-String -Pattern 'READY port=18945 token=([0-9a-f]+)' | Select-Object -Last 1
        if ($line -and $line.Line -match 'token=([0-9a-f]+)') { $token = $Matches[1] }
    } catch { }
    if (-not $token) { Start-Sleep -Milliseconds 600; continue }

    $client = $null
    try {
        $client = New-Object System.Net.Sockets.TcpClient
        $client.Connect('127.0.0.1', $port)
        $stream = $client.GetStream()
        $reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::UTF8)
        $writer = New-Object System.IO.StreamWriter($stream, [System.Text.Encoding]::UTF8)
        $writer.AutoFlush = $true
        $writer.WriteLine("HELLO $token")
        $auth = $reader.ReadLine()
        if ($auth -ne 'AUTH_OK') { $client.Close(); Start-Sleep -Milliseconds 600; continue }
        Write-Host 'Bridge connected. Waiting for input commands...'
        while ($true) {
            $cmd = $reader.ReadLine()
            if ($null -eq $cmd) { break }
            $cmd = $cmd.Trim()
            if (-not $cmd) { continue }
            $parts = $cmd -split '\s+'
            $ok = $false
            try {
                if ($parts[0] -eq 'tap' -and $parts.Count -eq 3 -and $parts[1] -match '^\d+$' -and $parts[2] -match '^\d+$') {
                    & $adb -s $Serial shell input tap $parts[1] $parts[2] | Out-Null
                    $ok = ($LASTEXITCODE -eq 0)
                } elseif ($parts[0] -eq 'swipe' -and $parts.Count -eq 6 -and (($parts[1..5] | Where-Object { $_ -match '^\d+$' }).Count -eq 5)) {
                    & $adb -s $Serial shell input swipe $parts[1] $parts[2] $parts[3] $parts[4] $parts[5] | Out-Null
                    $ok = ($LASTEXITCODE -eq 0)
                }
            } catch { $ok = $false }
            $writer.WriteLine($(if ($ok) { 'OK' } else { 'ERR' }))
            Write-Host ("{0} {1} -> {2}" -f (Get-Date -Format 'HH:mm:ss.fff'), $cmd, $(if ($ok) { 'OK' } else { 'ERR' }))
        }
    } catch {
        # App not running yet, bridge not ready, or connection dropped; retry with a fresh token.
    } finally {
        if ($client) { try { $client.Close() } catch {} }
    }
    Start-Sleep -Milliseconds 350
}
