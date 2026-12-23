# Windows + non-ASCII workspace path: Gradle's test worker argfile uses a native code page
# that can break class loading for paths containing Chinese characters. Copying the project
# to an ASCII temp path and running the JVM tests there is deterministic and keeps the source here.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$dst = Join-Path $env:TEMP 'OneTicket-test'
if (Test-Path -LiteralPath $dst) { Remove-Item -LiteralPath $dst -Recurse -Force }
New-Item -ItemType Directory -Force -Path $dst | Out-Null
robocopy $root $dst /E /XD build .gradle dist .git /NFL /NDL /NJH /NJS /NP | Out-Null
if ($LASTEXITCODE -ge 8) { throw "robocopy failed with exit code $LASTEXITCODE" }
$jdk = 'C:\Program Files\Android\Android Studio\jbr'
if (-not $env:JAVA_HOME -and (Test-Path $jdk)) { $env:JAVA_HOME = $jdk }
if (-not $env:JAVA_HOME) { throw 'JAVA_HOME is not set (JDK 17+ required).' }
Set-Location -LiteralPath $dst
& .\gradlew.bat :app:testDebugUnitTest --console=plain
$code = $LASTEXITCODE
$total = 0; $failed = 0; $errors = 0
Get-ChildItem (Join-Path $dst 'app\build\test-results\testDebugUnitTest') -Filter '*.xml' -ErrorAction SilentlyContinue | ForEach-Object {
    [xml]$x = Get-Content -LiteralPath $_.FullName -Encoding UTF8 -Raw
    $total += [int]$x.testsuite.tests
    $failed += [int]$x.testsuite.failures
    $errors += [int]$x.testsuite.errors
    Write-Output ($x.testsuite.name + ': tests=' + $x.testsuite.tests + ' failures=' + $x.testsuite.failures + ' errors=' + $x.testsuite.errors)
}
Write-Output "TOTAL: tests=$total failures=$failed errors=$errors"
exit $code
