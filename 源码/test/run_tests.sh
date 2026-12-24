#!/bin/bash
set -e
# 离线验证：core 编译 + Verify 断言 + check_ui 抽查
export LC_ALL=C.UTF-8 LANG=C.UTF-8
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JAVA_HOME="${JAVA_HOME:-$HOME/jdk17}"
export PATH="$JAVA_HOME/bin:$PATH"
cd "$ROOT"
rm -rf build/test-classes
mkdir -p build/test-classes
find src/core -name '*.java' > build/core-srcs.txt
DEPS_CP="vendor-deps/xz-1.10.jar:vendor-deps/aircompressor-2.0.3.jar"
javac -encoding UTF-8 -cp "$DEPS_CP" -d build/test-classes @build/core-srcs.txt test/Verify.java
java -cp "build/test-classes:$DEPS_CP" Verify
python3 test/check_ui.py
echo "全部离线验证通过"
