#!/usr/bin/env bash
# 启动后端（Linux / macOS）
# 用法：在仓库根目录执行  bash run-backend.sh
set -e
ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"   # 工作目录固定到仓库根，QaSupport 才会读到 notes/repair-set.json

if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then JAVA="$JAVA_HOME/bin/java"; else JAVA=java; fi
echo "使用 JDK：$($JAVA -version 2>&1 | head -1)"

for m in core-test/target/test-classes core-starter/target/classes core-web/target/classes \
         core-common/target/classes core-flow/target/classes core-flow-domain/target/classes; do
  if [ ! -d "$ROOT/$m" ]; then
    echo "缺少编译产物：$ROOT/$m"
    echo "请先执行 README 第 2 节的三条 mvn 命令"
    exit 1
  fi
done

if [ ! -f "$ROOT/core-test/cp.txt" ]; then
  echo "缺少 core-test/cp.txt，请执行：mvn -pl core-test dependency:build-classpath -Dmdep.outputFile=cp.txt"
  exit 1
fi

CP="$ROOT/core-test/target/test-classes:$ROOT/core-starter/target/classes:$ROOT/core-web/target/classes:$ROOT/core-common/target/classes:$ROOT/core-flow/target/classes:$ROOT/core-flow-domain/target/classes:$(cat "$ROOT/core-test/cp.txt")"

echo "启动 AppTestStarter（端口 39910，约 30–105 秒）…"
exec "$JAVA" -Dfile.encoding=UTF-8 -cp "$CP" com.horsecoder.common.whuTalent.core.test.starter.AppTestStarter
