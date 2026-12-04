# 把 libs/flow-0.4.15 里的 8 个框架模块安装进本地 Maven 仓库。
# 背景：cc.eamon.open:flow-*:0.4.15 没有发布到私服（central.horsecoder.com），
#       公网也没有，所以必须先执行本脚本，后端才能 mvn install 成功。
#
# 用法（在仓库根目录或任意目录）：
#   powershell -ExecutionPolicy Bypass -File scripts\install-flow-0.4.15.ps1
# 自定义仓库路径（可选）：
#   ... -Repo D:\my-m2
# 自定义 mvn 路径（可选）：
#   ... -Mvn "C:\apache-maven-3.9.6\bin\mvn.cmd"

param(
    [string]$Mvn  = "mvn",
    [string]$Repo = ""
)

$ErrorActionPreference = "Stop"

$libs = Join-Path (Split-Path -Parent $PSScriptRoot) "libs\flow-0.4.15"
if (-not (Test-Path $libs)) { throw "找不到框架包目录: $libs" }

$repoArgs = @()
if ($Repo) { $repoArgs = @("-Dmaven.repo.local=$Repo") }

# 父 pom 必须最先装，其余模块的 pom 都以它为 parent
$order = @(
    "flow",
    "flow-model",
    "flow-config",
    "flow-remote",
    "flow-route",
    "flow-core",
    "flow-spring-boot-starter",
    "flow-test"
)

Write-Host "==> 开始安装 flow 0.4.15（来源: $libs）"

foreach ($name in $order) {
    $modDir = Join-Path $libs $name
    if (-not (Test-Path $modDir)) {
        Write-Host "  [skip] $name （目录不存在）"
        continue
    }
    $pom = Get-ChildItem $modDir -Filter *.pom | Select-Object -First 1
    $jar = Get-ChildItem $modDir -Filter *.jar | Select-Object -First 1
    if (-not $pom) { throw "$name 缺少 pom" }

    if ($jar) {
        & $Mvn @repoArgs install:install-file "-Dfile=$($jar.FullName)" "-DpomFile=$($pom.FullName)" "-Dpackaging=jar" -q
    } else {
        # flow 是聚合 pom，没有 jar
        & $Mvn @repoArgs install:install-file "-Dfile=$($pom.FullName)" "-DpomFile=$($pom.FullName)" "-Dpackaging=pom" -q
    }
    if ($LASTEXITCODE -ne 0) { throw "安装 $name 失败（mvn 退出码 $LASTEXITCODE）" }
    Write-Host "  [ok] $name"
}

Write-Host "==> flow 0.4.15 安装完成，现在可以执行: mvn clean install -DskipTests"