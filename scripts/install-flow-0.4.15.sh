#!/usr/bin/env bash
# 把 libs/flow-0.4.15 里的 8 个框架模块安装进本地 Maven 仓库（macOS / Linux / Git Bash）。
# 背景：cc.eamon.open:flow-*:0.4.15 没有发布到私服，公网也没有，必须先装本地的包。
#
# 用法：
#   bash scripts/install-flow-0.4.15.sh
# 自定义仓库路径：
#   REPO=/tmp/my-m2 bash scripts/install-flow-0.4.15.sh
# 自定义 mvn：
#   MVN=/opt/maven/bin/mvn bash scripts/install-flow-0.4.15.sh

set -e

MVN="${MVN:-mvn}"
REPO="${REPO:-}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
LIBS="$(cd "$SCRIPT_DIR/../libs/flow-0.4.15" && pwd)"

if [ ! -d "$LIBS" ]; then
  echo "找不到框架包目录: $LIBS" >&2
  exit 1
fi

REPO_ARG=""
if [ -n "$REPO" ]; then
  REPO_ARG="-Dmaven.repo.local=$REPO"
fi

# 父 pom 必须最先装
ORDER="flow flow-model flow-config flow-remote flow-route flow-core flow-spring-boot-starter flow-test"

echo "==> 开始安装 flow 0.4.15（来源: $LIBS）"
for name in $ORDER; do
  dir="$LIBS/$name"
  [ -d "$dir" ] || { echo "  [skip] $name"; continue; }
  pom=$(ls "$dir"/*.pom 2>/dev/null | head -n 1)
  jar=$(ls "$dir"/*.jar 2>/dev/null | head -n 1)
  [ -n "$pom" ] || { echo "$name 缺少 pom" >&2; exit 1; }
  if [ -n "$jar" ]; then
    $MVN $REPO_ARG install:install-file -Dfile="$jar" -DpomFile="$pom" -Dpackaging=jar -q
  else
    $MVN $REPO_ARG install:install-file -Dfile="$pom" -DpomFile="$pom" -Dpackaging=pom -q
  fi
  echo "  [ok] $name"
done

echo "==> flow 0.4.15 安装完成，现在可以执行: mvn clean install -DskipTests"