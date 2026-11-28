# 启动后端（Windows）
# 用法：在仓库根目录执行  .\run-backend.ps1
# 前置：mvn install -DskipTests; mvn -pl core-test test-compile;
#       mvn -pl core-test dependency:build-classpath -Dmdep.outputFile=cp.txt

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot

# 1. 选 java：优先 JAVA_HOME（必须是 JDK 8）
$java = if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe")) { "$env:JAVA_HOME\bin\java.exe" } else { 'java' }
$ver = (& $java -version 2>&1 | Select-Object -First 1)
Write-Host "使用 JDK：$ver"
if ($ver -notmatch '1\.8') { Write-Warning '当前不是 JDK 8，编译与运行可能失败，建议设置 JAVA_HOME 指向 JDK 8' }

# 2. 检查编译产物
$cpTxt = Join-Path $root 'core-test\cp.txt'
$cps = @(
  'core-test\target\test-classes',
  'core-starter\target\classes',
  'core-web\target\classes',
  'core-common\target\classes',
  'core-flow\target\classes',
  'core-flow-domain\target\classes'
) | ForEach-Object { Join-Path $root $_ }

foreach ($p in $cps) {
  if (-not (Test-Path $p)) { throw "缺少编译产物：$p`n请先执行 README 第 2 节的三条 mvn 命令" }
}
if (-not (Test-Path $cpTxt)) { throw "缺少 core-test\cp.txt`n请执行：mvn -pl core-test dependency:build-classpath -Dmdep.outputFile=cp.txt" }

# 3. 拼 classpath 并启动
$deps = (Get-Content $cpTxt -Raw).Trim()
$cp = ($cps -join ';') + ';' + $deps
Write-Host '启动 AppTestStarter（端口 39910，约 30–105 秒）…'
& $java -Dfile.encoding=UTF-8 -cp $cp com.horsecoder.common.whuTalent.core.test.starter.AppTestStarter
