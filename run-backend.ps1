# Start the backend on Windows.
# Usage (from the repository root):
#   .\run-backend.ps1
# Prerequisites (see README section 2):
#   mvn install -DskipTests
#   mvn -pl core-test test-compile
#   mvn -pl core-test dependency:build-classpath -Dmdep.outputFile=cp.txt
# Note: this file is intentionally ASCII-only so it works in both
#       Windows PowerShell 5.1 and PowerShell 7.

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
Set-Location $root   # pin CWD to repo root: QaSupport resolves .\notes\repair-set.json from here

# 1. pick java (JAVA_HOME should point to JDK 8)
if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe")) {
    $java = "$env:JAVA_HOME\bin\java.exe"
} else {
    $java = 'java'
}
$ver = (& cmd /c "`"$java`" -version 2>&1" | Select-Object -First 1)
Write-Host "JDK: $ver"
if ($ver -notmatch '1\.8') {
    Write-Warning 'JDK 8 is required. Set JAVA_HOME to a JDK 8 directory.'
}

# 2. check build output
$cpTxt = Join-Path $root 'core-test\cp.txt'
$dirs = @(
    'core-test\target\test-classes',
    'core-starter\target\classes',
    'core-web\target\classes',
    'core-common\target\classes',
    'core-flow\target\classes',
    'core-flow-domain\target\classes'
) | ForEach-Object { Join-Path $root $_ }

foreach ($p in $dirs) {
    if (-not (Test-Path $p)) {
        throw "Missing build output: $p`nRun the three mvn commands in README section 2 first."
    }
}
if (-not (Test-Path $cpTxt)) {
    throw "Missing core-test\cp.txt`nRun: mvn -pl core-test dependency:build-classpath -Dmdep.outputFile=cp.txt"
}

# 3. build classpath and start
# IMPORTANT: dependency jars must come FIRST. The flow loader resolves the
# first classpath entry named "flow"; if a directory (target/classes/flow)
# wins, it breaks with "no protocol: f" and no flow gets registered.
$deps = (Get-Content $cpTxt -Raw).Trim()
$cp = $deps + ';' + ($dirs -join ';')
Write-Host 'Starting AppTestStarter on port 39910 (30-105 seconds)...'
& $java '-Dfile.encoding=UTF-8' '-cp' $cp 'com.horsecoder.common.whuTalent.core.test.starter.AppTestStarter'
