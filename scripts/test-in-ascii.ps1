# Windows + non-ASCII workspace path: Gradle's test worker argfile uses a native code page
# that can break class loading for paths containing Chinese characters. Copying the project
# to an ASCII temp path and running the JVM tests there is deterministic and keeps the source here.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$dst = Join-Path $env:TEMP ("OneTicket-test-" + [Guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $dst | Out-Null
foreach ($name in @("build.gradle", "settings.gradle", "gradle.properties", "gradlew.bat", "gradle", "app", "mockdamai")) {
    $item = Join-Path $root $name
    if (Test-Path -LiteralPath $item -PathType Leaf) {
        Copy-Item -LiteralPath $item -Destination $dst
    } else {
        robocopy $item (Join-Path $dst $name) /E /XD build .gradle /XJ /NFL /NDL /NJH /NJS /NP | Out-Null
        if ($LASTEXITCODE -ge 8) { throw "robocopy failed with exit code $LASTEXITCODE" }
    }
}
$jdk = 'C:\Program Files\Android\Android Studio\jbr'
if (-not $env:JAVA_HOME -and (Test-Path $jdk)) { $env:JAVA_HOME = $jdk }
if (-not $env:JAVA_HOME) { throw 'JAVA_HOME is not set (JDK 17+ required).' }
Push-Location -LiteralPath $dst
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
Pop-Location
$expected = [IO.Path]::GetFullPath($dst)
$actual = (Resolve-Path -LiteralPath $dst).ProviderPath
if ($actual -eq $expected -and (Split-Path -Parent $actual) -eq [IO.Path]::GetFullPath($env:TEMP).TrimEnd('\') -and
    (Split-Path -Leaf $actual) -match '^OneTicket-test-[0-9a-f]{32}$') {
    Remove-Item -LiteralPath $actual -Recurse -Force
}
exit $code
