#!/bin/bash
# Build libpty.so (arm64-v8a) into native/jniLibs/arm64-v8a/.
# Preferred: Android NDK clang if ANDROID_NDK_HOME/NDK is set or found in the SDK.
# Fallback (no NDK): zig cc cross-compile against a generated stub libc.so
# (DT_NEEDED=libc.so, bionic errno shim via -DLINUXDESK_BIONIC_STUB).
set -e
export LC_ALL=C.UTF-8 LANG=C.UTF-8
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
JH="${JAVA_HOME:-$HOME/jdk17}"
OUT="$ROOT/native/jniLibs/arm64-v8a/libpty.so"
mkdir -p "$(dirname "$OUT")"
NDK="${ANDROID_NDK_HOME:-${NDK:-}}"
if [ -z "$NDK" ]; then
  for c in "$HOME/android-sdk/ndk"/* /opt/android-ndk*; do
    [ -d "$c/toolchains" ] && NDK="$c" && break
  done
fi
if [ -n "$NDK" ] && [ -d "$NDK/toolchains" ]; then
  CC=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin/aarch64-linux-android28-clang)
  echo "using NDK clang: $CC"
  "$CC" -shared -fPIC -O2 -Wall -I"$JH/include" -I"$JH/include/linux" \
    -o "$OUT" "$ROOT/native-src/pty/pty.c"
else
  ZIG="${ZIG:-zig}"
  [ -x "$ZIG" ] || ZIG=$(command -v zig || true)
  [ -n "$ZIG" ] || { echo "找不到 NDK 或 zig，无法构建 libpty.so" >&2; exit 1; }
  echo "using zig cc (stub libc): $ZIG"
  STUB=$(mktemp -d)
  echo 'void __linuxdesk_libc_stub(void){}' > "$STUB/empty.c"
  "$ZIG" cc -target aarch64-linux-gnu -shared -nostdlib \
    -Wl,-soname,libc.so -o "$STUB/libc.so" "$STUB/empty.c"
  # compile with zig's glibc headers (constants match bionic on arm64), then link
  # -nostdlib against the stub so DT_NEEDED is bionic libc.so with no GLIBC versions
  "$ZIG" cc -target aarch64-linux-gnu -c -fPIC -O2 -Wall \
    -fno-stack-protector -DLINUXDESK_BIONIC_STUB \
    -I"$JH/include" -I"$JH/include/linux" \
    -o "$STUB/pty.o" "$ROOT/native-src/pty/pty.c"
  "$ZIG" cc -target aarch64-linux-gnu -shared -nostdlib -s \
    -Wl,-soname,libpty.so -Wl,--no-as-needed \
    -o "$OUT" "$STUB/pty.o" "$STUB/libc.so"
  rm -rf "$STUB"
fi
ls -la "$OUT"
file "$OUT" || true
