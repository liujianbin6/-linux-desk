#!/bin/bash
set -e
# Linux桌面 v2.0 构建（主页遍历防御版）（首启清华镜像组装版）：无 Gradle，aapt2 + javac + d8 + zipalign + apksigner。
# native 组件：native/jniLibs/arm64-v8a/*.so 打进 APK lib/arm64-v8a/。
# lorie Java 层 vendor 在 src/lorie（com.termux.x11，见 src/lorie/VENDOR.md），
# 依赖 AAR/JAR 在 vendor-deps/（官方 Google Maven/Maven Central，清单 vendor-deps/DEPS.md），
# 隐藏 API stub 在 src/lorie-stub（compileOnly，不进 dex）。
if locale -a 2>/dev/null | grep -qiE '^(C\.UTF-8|C\.utf8|en_US\.UTF-8|en_US\.utf8)$'; then
  export LC_ALL=C.UTF-8 LANG=C.UTF-8
fi
ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "$SDK" ]; then
  for c in /opt/android-sdk "$HOME/android-sdk"; do
    if [ -d "$c/build-tools" ]; then SDK="$c"; break; fi
  done
fi
if [ -z "$JAVA_HOME" ]; then
  for c in /opt/jdk17 /usr/lib/jvm/java-17-openjdk-amd64 /usr/lib/jvm/java-17-openjdk "$HOME/jdk17"; do
    if [ -x "$c/bin/java" ]; then JAVA_HOME="$c"; break; fi
  done
fi
if [ -z "$SDK" ] || [ ! -d "$SDK/build-tools/34.0.0" ]; then
  echo "找不到 Android SDK（build-tools 34.0.0）：请设置 ANDROID_SDK_ROOT" >&2; exit 1
fi
if [ -z "$JAVA_HOME" ] || [ ! -x "$JAVA_HOME/bin/java" ]; then
  echo "找不到 JDK 17：请设置 JAVA_HOME 或安装 JDK 17" >&2; exit 1
fi
BT=$SDK/build-tools/34.0.0
AJAR=$SDK/platforms/android-34/android.jar
export JAVA_HOME
export PATH=$JAVA_HOME/bin:$PATH
cd "$ROOT"
rm -rf build
mkdir -p build/gen build/classes build/dex out keystore

echo "[1/8] vendor 依赖解包（vendor-deps/*.aar|jar -> classes.jar + res）"
mkdir -p build/deps build/deps-res
python3 - <<'PYEOF2'
import os, re, zipfile, io, shutil
# ktx 旧版与新版主包重复类（d8 报 duplicate），且无 Kotlin 调用方，排除
EXCLUDE = {"activity-ktx-1.5.1.aar", "collection-ktx-1.1.0.jar", "lifecycle-runtime-ktx-2.5.1.aar"}
jars, packages = [], {"com.termux.x11"}
for f in sorted(os.listdir("vendor-deps")):
    if f in EXCLUDE or not (f.endswith(".aar") or f.endswith(".jar")):
        continue
    if f.endswith(".jar"):
        # strip module-info / multi-release entries: d8 (build-tools 34) NPEs on them
        zin = zipfile.ZipFile("vendor-deps/" + f)
        with zipfile.ZipFile("build/deps/" + f, "w", zipfile.ZIP_DEFLATED) as zout:
            for item in zin.infolist():
                if item.filename == "module-info.class" or item.filename.startswith("META-INF/versions/"):
                    continue
                zout.writestr(item, zin.read(item.filename))
        jars.append("build/deps/" + f)
        continue
    z = zipfile.ZipFile("vendor-deps/" + f)
    base = f[:-4]
    for name in z.namelist():
        if name == "classes.jar" or (name.startswith("libs/") and name.endswith(".jar")):
            out = "build/deps/" + base + ("-" + os.path.basename(name) if name != "classes.jar" else ".jar")
            zin = zipfile.ZipFile(io.BytesIO(z.read(name)))
            with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zout:
                for item in zin.infolist():
                    if item.filename == "module-info.class" or item.filename.startswith("META-INF/versions/"):
                        continue
                    zout.writestr(item, zin.read(item.filename))
            jars.append(out)
        elif name.startswith("res/") and not name.endswith("/"):
            dest = os.path.join("build/deps-res", base, name[4:])
            os.makedirs(os.path.dirname(dest), exist_ok=True)
            open(dest, "wb").write(z.read(name))
    try:
        manifest = z.read("AndroidManifest.xml").decode("utf-8", "ignore")
        m = re.search(r'package="([^"]+)"', manifest)
        if m:
            packages.add(m.group(1))
    except KeyError:
        pass
open("build/deps-jars.txt", "w").write("\n".join(jars) + "\n")
open("build/extra-packages.txt", "w").write(":".join(sorted(packages)) + "\n")
print(f"依赖 jar {len(jars)} 个，extra-packages {len(packages)} 个")
PYEOF2
DEPS_CP=$(paste -sd: build/deps-jars.txt)

echo "[2/8] aapt2 compile + link（app res + lorie res + 依赖 res）"
$BT/aapt2 compile --dir app/res -o build/res-app.zip
$BT/aapt2 compile --dir app/res-lorie -o build/res-lorie.zip
RES_ZIPS="-R build/res-lorie.zip"
for d in build/deps-res/*/; do
  [ -d "$d" ] || continue
  name=$(basename "$d")
  $BT/aapt2 compile --dir "$d" -o "build/res-dep-$name.zip"
  RES_ZIPS="$RES_ZIPS -R build/res-dep-$name.zip"
done
RES_ZIPS="$RES_ZIPS -R build/res-app.zip"
# assets staging：合并 native/licenses 许可证全文随包
rm -rf build/assets && mkdir -p build/assets
cp -r assets/. build/assets/
if [ -d native/licenses ]; then
  mkdir -p build/assets/licenses
  cp native/licenses/* build/assets/licenses/ 2>/dev/null || true
fi
$BT/aapt2 link -o build/base.apk -I "$AJAR" \
  --manifest app/AndroidManifest.xml \
  $RES_ZIPS \
  -A build/assets \
  --java build/gen \
  --extra-packages "$(cat build/extra-packages.txt)" \
  --min-sdk-version 28 --target-sdk-version 34 \
  --auto-add-overlay

echo "[3/8] javac（app + core + lorie vendor + 生成 R；stub 仅编译期）"
mkdir -p build/stub-classes
find src/lorie-stub -name '*.java' > build/stub-srcs.txt
javac -nowarn -encoding UTF-8 -source 17 -target 17 -classpath "$AJAR" -d build/stub-classes @build/stub-srcs.txt
find src/app src/core src/lorie -name '*.java' > build/srcs.txt
find build/gen -name 'R.java' >> build/srcs.txt
javac -nowarn -encoding UTF-8 -source 17 -target 17 \
  -classpath "$AJAR:build/stub-classes:$DEPS_CP" -d build/classes @build/srcs.txt

echo "[4/8] d8（自有类 + 依赖 jar）"
find build/classes -name '*.class' > build/classes.txt
# build-tools 34 的 d8(8.2) 对 appcompat 1.7.1/collection 1.5 类 NPE，优先用新版 R8 jar
# （Google Maven com.android.tools:r8:8.13.19，sha256 7712edba…，见 vendor-deps/DEPS.md）
R8_JAR="${R8_JAR:-}"
if [ -z "$R8_JAR" ]; then
  for c in vendor-deps/r8-8.13.19.jar "vendor-deps/r8-8.13.19.jar"; do
    [ -f "$c" ] && R8_JAR="$c" && break
  done
fi
if [ -n "$R8_JAR" ]; then
  echo "d8 via R8 jar: $R8_JAR"
  java -cp "$R8_JAR" com.android.tools.r8.D8 --min-api 28 --lib "$AJAR" \
    --output build/dex @build/classes.txt $(cat build/deps-jars.txt)
else
  $BT/d8 --min-api 28 --lib "$AJAR" --output build/dex @build/classes.txt $(cat build/deps-jars.txt)
fi

echo "[5/8] merge dex"
cd build/dex && zip -q -X ../base.apk classes*.dex && cd "$ROOT"
echo "dex: $(ls build/dex/classes*.dex | wc -l) 个"

echo "[6/8] native 组件（native/jniLibs/arm64-v8a/*.so -> lib/arm64-v8a/，不压缩）"
NATIVE_SRC=""
for c in native/jniLibs/arm64-v8a native/arm64-v8a; do
  if ls $c/*.so >/dev/null 2>&1; then NATIVE_SRC=$c; break; fi
done
if [ -n "$NATIVE_SRC" ]; then
  mkdir -p build/native/lib/arm64-v8a
  cp $NATIVE_SRC/*.so build/native/lib/arm64-v8a/
  (cd build/native && zip -q -0 -X ../base.apk lib/arm64-v8a/*.so)
  echo "已打入 $(ls $NATIVE_SRC/*.so | wc -l) 个 native 组件（来源 $NATIVE_SRC）"
else
  echo "警告：native/jniLibs/arm64-v8a/ 下没有 .so，构建的是无原生组件空壳"
fi

echo "[7/8] zipalign"
$BT/zipalign -p -f 4 build/base.apk build/aligned.apk

echo "[8/8] sign"
KS="${KEYSTORE_PATH:-keystore/linuxdesk.jks}"
KS_PASS="${KEYSTORE_PASS:?请设置环境变量 KEYSTORE_PASS（签名口令，不随包分发）}"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -v -keystore "$KS" -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -alias linuxdesk -keyalg RSA -keysize 2048 -validity 10950 \
    -dname "CN=LinuxDesk, OU=Dev, O=LinuxDesk, L=Taian, ST=Shandong, C=CN" >/dev/null 2>&1
  echo "已生成自有 keystore: $KS"
fi
$BT/apksigner sign --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out out/LinuxDesk.apk build/aligned.apk

echo "--- verify ---"
$BT/apksigner verify --print-certs -v --min-sdk-version 24 out/LinuxDesk.apk | head -20
$BT/aapt2 dump badging out/LinuxDesk.apk | head -5
ls -la out/LinuxDesk.apk
sha256sum out/LinuxDesk.apk
keytool -list -v -keystore "$KS" -storepass "$KS_PASS" -alias linuxdesk 2>/dev/null | grep -A1 "SHA256:" | head -2
