# Linux桌面 原生组件清单

获取日期：2026-12-24（Asia/Shanghai）。目标：arm64-v8a（荣耀 X70 / Android 16）。
全部组件来自官方渠道，下载后逐个与官方索引 sha256 核对一致（见下表）；ELF 逐个 `file`+`readelf -d` 验证。

## 概览

- `jniLibs/arm64-v8a/` 共 108 个文件，合计 23497100 B（22.41 MiB 未压缩；zip -9 实测约 9.62 MB，即 APK 内增量量级）。
- 架构：107 个 ELF aarch64 + 1 个 32 位 ARM（`libexec_proot_loader32.so`，proot 的 32 位 loader，本就该是 32 位）。
- 依赖闭包：全部文件 NEEDED 已逐个核对，除 Android 系统库（libc/libm/libdl/liblog/libandroid/libEGL/libGLESv2/libz/libaaudio/libmediandk/libOpenSLES 等）外，所需库全部在包内，无缺失。
- 打包要求（app 侧）：`packagingOptions.jniLibs.useLegacyPackaging = true`（或 manifest `android:extractNativeLibs="true"`），保证 .so 解压到 nativeLibraryDir 可 exec；`abiFilters "arm64-v8a"`。
- 运行时要求：首启在 filesDir 下做符号链接农场把真名还原（映射见文件清单表「真名」列），并设 `LD_LIBRARY_PATH=<农场lib目录>:<nativeLibraryDir>`。原因：这些二进制的 RUNPATH 烘焙的是 Termux 路径 `/data/data/com.termux/files/usr/lib`（virgl 例外，RUNPATH=$ORIGIN），在 com.linuxdesk 下不存在，必须靠 LD_LIBRARY_PATH+真名软链解析 NEEDED（如 `libtalloc.so.2`、`libbusybox.so.1.38.0`、`module-aaudio-sink.so`）。
- 可执行文件伪装名统一 `libexec_<真名>.so`；库文件尽量保留 SONAME，SONAME 不以 .so 结尾的加 `.so` 后缀（如 `libtalloc.so.2.so`）；PulseAudio 模块加 `lib` 前缀（`libmodule-*.so`）。

## 组件来源（官方 .deb / APK）

Termux 官方仓库索引：https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages.gz（2026-12-24 抓取，Release 日期 2026-12-23）。

| 包 | 版本 | .deb 字节 | .deb sha256 | 来源 URL |
|---|---|---|---|---|
| proot | 5.1.107.105 | 116476 | `da329490a50b9708d3be17357013cb3cd1c20b84c1849b51d437cb19ea2b1439` | https://packages.termux.dev/apt/termux-main/pool/main/p/proot/proot_5.1.107.105_aarch64.deb |
| libtalloc | 2.6.0 | 34444 | `9e1a28ccd53d96cf3f45ee51275f006f642cada4ee551dc38a1a96d4978d753d` | https://packages.termux.dev/apt/termux-main/pool/main/libt/libtalloc/libtalloc_2.6.0_aarch64.deb |
| libandroid-shmem | 0.7 | 7216 | `0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6` | https://packages.termux.dev/apt/termux-main/pool/main/liba/libandroid-shmem/libandroid-shmem_0.7_aarch64.deb |
| virglrenderer-bin | 1.3.0-3 | 555136 | `d181b1f318fa23fa7826b476a6a11ca7892f345643f4de1df9b66f1f55face5b` | https://packages.termux.dev/apt/termux-main/pool/main/v/virglrenderer-bin/virglrenderer-bin_1.3.0-3_aarch64.deb |
| virglrenderer-android | 1.3.0-3 | 896 | `1be511e4803c9cbc3009630dd59ce2c2d363eb5fba590de94ff293d723464bfd` | https://packages.termux.dev/apt/termux-main/pool/main/v/virglrenderer-android/virglrenderer-android_1.3.0-3_aarch64.deb |
| angle-android | 2.1.24923-f09a19ce-2 | 3006888 | `3e421cecefc8cb5ca9c57ffe1eb38f77dc315d88d99f1018ef0fdd2add6ca330` | https://packages.termux.dev/apt/termux-main/pool/main/a/angle-android/angle-android_2.1.24923-f09a19ce-2_aarch64.deb |
| busybox | 1.38.0-1 | 471928 | `1bb7f1d4c00cadd0e1117b6dd7110311b8bf749ef00b486e96cfdc11c98f8fd9` | https://packages.termux.dev/apt/termux-main/pool/main/b/busybox/busybox_1.38.0-1_aarch64.deb |
| libandroid-selinux | 14.0.0.11-2 | 59252 | `bd12262a7adbad8b827a9ac9d43576e9eb5ecf419abb5ba4cc4ba48a20b6b7b7` | https://packages.termux.dev/apt/termux-main/pool/main/liba/libandroid-selinux/libandroid-selinux_14.0.0.11-2_aarch64.deb |
| pcre2 | 10.50 | 1096116 | `969ac071b689f7b18aff3443270be8ad87d10c55378de7d0acae86399fb292ee` | https://packages.termux.dev/apt/termux-main/pool/main/p/pcre2/pcre2_10.50_aarch64.deb |
| pulseaudio | 17.0-5 | 848676 | `4e110e32007fee5aaf67cfa2f35ae67c11ed53f45da857d0def426e2ca66f8c8` | https://packages.termux.dev/apt/termux-main/pool/main/p/pulseaudio/pulseaudio_17.0-5_aarch64.deb |
| dbus | 1.16.6 | 428268 | `7fdc2d7891b80504808e762e010aff221555f7e7b66ad89b3a19e56add490e1b` | https://packages.termux.dev/apt/termux-main/pool/main/d/dbus/dbus_1.16.6_aarch64.deb |
| libc++ | 30 | 341604 | `53d0b84a7ba7459024257cb94d5b136fe13ef858567f65a8064b35950799f2ca` | https://packages.termux.dev/apt/termux-main/pool/main/libc/libc++/libc++_30_aarch64.deb |
| libltdl | 2.6.2 | 17996 | `7b4643fe9d0ab42c0c3c8a1018640816bdb43d422f2268a5e4ea80675624f539` | https://packages.termux.dev/apt/termux-main/pool/main/libl/libltdl/libltdl_2.6.2_aarch64.deb |
| libsndfile | 1.2.2-3 | 223576 | `1e1fb77b14ec26f3ff6ded069e9ec816ab7535ae5d074122c6727b0f59d8aff3` | https://packages.termux.dev/apt/termux-main/pool/main/libs/libsndfile/libsndfile_1.2.2-3_aarch64.deb |
| libsoxr | 0.1.3-8 | 282436 | `a1c5f66aae3b9900e9a492b43901b2b98586870c7905feb9f3c835cc9af464be` | https://packages.termux.dev/apt/termux-main/pool/main/libs/libsoxr/libsoxr_0.1.3-8_aarch64.deb |
| libwebrtc-audio-processing | 2.1 | 325772 | `42d9e12e057dbbbbd513cab67a902ebff0f991c4b1cfe58a42374ab18c278be0` | https://packages.termux.dev/apt/termux-main/pool/main/libw/libwebrtc-audio-processing/libwebrtc-audio-processing_2.1_aarch64.deb |
| speexdsp | 1.2.1-1 | 37332 | `21cd5d122a8d24dffb9b2926dff7059f8f42cde7c5a91f27ea5c9b4f40356be0` | https://packages.termux.dev/apt/termux-main/pool/main/s/speexdsp/speexdsp_1.2.1-1_aarch64.deb |
| abseil-cpp | 20260817.0 | 1214712 | `b698963bb7096494ad928ce89cd869a53e6adf0b05f5f407b40fda9c85c6e2b0` | https://packages.termux.dev/apt/termux-main/pool/main/a/abseil-cpp/abseil-cpp_20260817.0_aarch64.deb |
| libandroid-execinfo | 0.1-3 | 14964 | `725dd2c6da7fc96e860fcc928e18aa9fb0e85e0bdcaf4f8ce0f0654ca6860fc2` | https://packages.termux.dev/apt/termux-main/pool/main/liba/libandroid-execinfo/libandroid-execinfo_0.1-3_aarch64.deb |
| libflac | 1.5.0-1 | 202828 | `d1d6fcac6fd6d15c36f34464cb01d5e2140e321d8448dfc396cd7eb1536b1f6c` | https://packages.termux.dev/apt/termux-main/pool/main/libf/libflac/libflac_1.5.0-1_aarch64.deb |
| libogg | 1.3.6-1 | 188636 | `4f1700a532f251ad3600f44f88cd764f1f6b0542d3343391117944b47a92802d` | https://packages.termux.dev/apt/termux-main/pool/main/libo/libogg/libogg_1.3.6-1_aarch64.deb |
| libopus | 1.6.1 | 191480 | `005a9335ce0ec0f510bbe6e0229c901d6f920cc375fcda56461e96cef70f8ff0` | https://packages.termux.dev/apt/termux-main/pool/main/libo/libopus/libopus_1.6.1_aarch64.deb |
| libvorbis | 1.3.7-4 | 261740 | `6bfd70c4b570b85594bd06116b75a6f8109ec58cbc123e938b630a6eefdedf4e` | https://packages.termux.dev/apt/termux-main/pool/main/libv/libvorbis/libvorbis_1.3.7-4_aarch64.deb |
| libmp3lame | 4.1 | 101844 | `a7d6c13c198f719d519e06e324436bea2f9d8dd4b3433e5acba1d8dfe744255d` | https://packages.termux.dev/apt/termux-main/pool/main/libm/libmp3lame/libmp3lame_4.1_aarch64.deb |
| libmpg123 | 1.33.7 | 175116 | `883b104faae53820b2e758363300ccf99e28f627a263d766af61ae07b73b07b3` | https://packages.termux.dev/apt/termux-main/pool/main/libm/libmpg123/libmpg123_1.33.7_aarch64.deb |
| libiconv | 1.19.1 | 562252 | `a1c6323eff4f660e16ae6f5832356444b3269c19a4f61146355a49e7c4be5ed1` | https://packages.termux.dev/apt/termux-main/pool/main/libi/libiconv/libiconv_1.19.1_aarch64.deb |

termux-x11：GitHub 官方 nightly release「Nightly Release 20261223」，target commit `d55f1b7e575de0a7d2b03c5882d5e3d375d01a4f`，
资产 `termux-x11-default-release.apk` 12389975 B，sha256 `182e03c287aa60591966bcdb5e9d18940c0bbf06ba02ffdf801f03633412bc8e`（与 GitHub API digest 一致），
URL：https://github.com/termux/termux-x11/releases/download/nightly/termux-x11-default-release.apk
只取其中 `lib/arm64-v8a/libXlorie.so`（3076184 B）。APK 内无 assets（仅 dexopt baseline），classes.dex 1063648 B 不取（Java 层从源码 vendor，见下）。

## 各组件说明

### 1. proot 5.1.107.105（GPL-2.0）+ libtalloc 2.6.0（GPL-3.0，termux-packages 标注）+ libandroid-shmem 0.7（BSD 3-Clause）
- `libexec_proot.so` 295928 B，NEEDED libtalloc.so.2/libandroid-shmem.so/libc.so，解释器 /system/bin/linker64。
- loader/loader32 静态链接无依赖。运行时设 `PROOT_LOADER=<nativeLibraryDir>/libexec_proot_loader.so`、`PROOT_LOADER_32=...loader32.so`、`PROOT_TMP_DIR=<filesDir>/proot_tmp`（tiny 同款做法）。
- 注意这是 termux 官方 proot，无 tiny fork 的 --tiny-storage/--assured-path 私货参数。

### 2. termux-x11 lorie（GPLv3，app 整体 GPLv3 并随包附源码）
- `libXlorie.so` 3076184 B，SONAME libXlorie.so，NEEDED 全部系统库（libGLESv2/libandroid/libmediandk/liblog/libm/libz/libEGL/libdl/libc）。导出符号仅 JNI_OnLoad + lorieMain（+弱符号 AHardwareBuffer/ASurfaceControl 系列），JNI 全部 RegisterNatives 动态注册。
- **烘焙警告**：nightly .so 内烘焙 APPLICATION_ID=`com.termux.x11`（strings 实证，含 `--nice-name=termux-x11 com.termux.x11`、xkb 回退路径 `/data/data/com.termux/files/usr/share/X11/xkb`）。这影响 shell-loader 的 `main/lorieMain` 路径（pm path 查包+签名校验），**不要走 loader 路径**；直接 JNI 启动（见下进程模型）不经过该校验——此判断基于源码阅读，未真机实测。正规长期路线是从源码以 host=com.linuxdesk 重编 lorie library 模块（其 build.gradle 自动探测宿主 applicationId 烘焙），需 NDK/CMake+16 个子模块。
- Java 层必须与 .so 版本匹配：DroidDesk 仓里的 CmdEntryPoint stub（static native start）对应其自带旧版 libXlorie（3511584 B，sha256 36dad3cb…），与 nightly 版（实例方法 start/windowChanged/cursorWindowChanged 等）签名不一致，**不可混用**。以 termux-x11 源码（克隆 HEAD cd8b72dc，2026-12-23）为准 vendor。

#### 嵌入所需 Java 类清单（包名必须保持 com.termux.x11，JNI 按类名注册）
核心（X server 进程 + 显示）：
- `com.termux.x11.CmdEntryPoint`（+AIDL `ICmdEntryInterface`、`IRemoteCmdImterface`）：native start(String[])/windowChanged(Surface)/cursorWindowChanged(Surface)/getXConnection()/getLogcatOutput()/reportFatalError(String)；native 回调 Java：sendBroadcast()、sendBroadcastDelayed()、setDocumentTag(String)。
- `com.termux.x11.LorieView`（含 $CriticalNativeProbe）：nativeInit/nativeDestroy/connect(fd)/connected/startLogcat/输入与剪贴板一系列 @FastNative；native 回调 setClipboardText/requestClipboard/onSyncReply。静态块 System.loadLibrary("Xlorie")。
- `com.termux.x11.LorieBinder`：native transactNative + transact/getService/readSurface/writeFileDescriptor（binder-adapter.cpp 按名查找）。
- `com.termux.x11.MainActivity`：nativeSetLaunchWindowingModeFreeform；native activity.cpp FindClass 引用。vendor 时可裁剪 UI 但类与方法签名须保留。
- `com.termux.x11.LorieApp`、`LoriePreferences`（含 $Receiver、生成的 Prefs.java）、`BroadcastRecorder`：偏好/广播链；不用偏好广播可裁，但 CmdEntryPoint 引用 LoriePreferences.Receiver 与 BuildConfig.APPLICATION_ID，裁剪需同步改引用。
输入层：`input/{TouchInputHandler,InputEventSender,InputStrategyInterface,InputStub,RenderData,SwipeDetector,TapGestureDetector}`、`extrakeys/{ExtraKeysView,ExtraKeysInfo,ExtraKeysConstants,ExtraKeyButton,SpecialButton,SpecialButtonState}`、`utils/{ImeHeightProvider,KeyInterceptor,SamsungDexUtils,TermuxX11ExtraKeys,X11ToolbarViewPager}`。
生成物：`Prefs.java`（build.gradle generatePrefs 从 res/xml/preferences.xml 生成）、`BuildConfig`（VERSION_NAME/COMMIT/APPLICATION_ID，APPLICATION_ID 应填 com.linuxdesk）、R 类（res 全套：layout/drawable/values/xml/preferences.xml 等）。
依赖：androidx.preference、androidx.lifecycle-viewmodel-ktx、kotlin-stdlib（lorie/build.gradle）；compileOnly shell-loader stub（android.app.ActivityThread 等隐藏 API 桩，CmdEntryPoint 用到 IActivityManager/IIntentSender/IIntentReceiver）。
assets 需求：无。xkb 数据不在 APK 内，运行时靠 XKB_CONFIG_ROOT 指向 guest rootfs 的 usr/share/X11/xkb（或自带一份）。

#### 进程模型与启动流程（推荐，DroidDesk 结构+上游签名）
1. X server 独立进程 `:xserver`（Service，android:process=":xserver"）：设 env TMPDIR=<filesDir>/tmp（建 .X11-unix 子目录，X socket 落 $TMPDIR/.X11-unix/X0）、XDG_RUNTIME_DIR、HOME、XKB_CONFIG_ROOT；删残留 socket。
2. 该进程内 `new CmdEntryPoint()` 后在 HandlerThread 调 native `start(new String[]{":0","-nolock"})`（上游 CmdEntryPoint.main 的等价物，去掉 app_process/broadcast 部分；sendBroadcast 回调需改成进程内通知或空实现——native 在 knock 时回调它）。
3. UI 进程：经 AIDL/Binder 从 :xserver 拿 getXConnection()/getLogcatOutput() 的 ParcelFileDescriptor，`lorieView.connect(fd.detachFd())`、`startLogcat(fd)`；Surface 由 LorieView 内部经 native 送往 server（windowChanged 路径）。
4. guest 侧：proot bind $TMPDIR/.X11-unix 到 guest /tmp/.X11-unix（或整 tmp），DISPLAY=:0。
5. 停服：杀 :xserver 进程（native 无干净停机接口，DroidDesk 同款 killProcess）。
Manifest 需并入：MainActivity（或自有 Activity 承载 LorieView）、LoriePreferences Activity、KeyInterceptor 无障碍 service、两个 Receiver、权限 FOREGROUND_SERVICE/INTERNET/POST_NOTIFICATIONS（WRITE_SECURE_SETTINGS 按需）。

### 3. virglrenderer 1.3.0-3（MIT，含 libepoxy MIT、gl4es 声明）+ ANGLE 2.1.24923-f09a19ce-2（BSD 3-Clause/Apache-2.0）
- `virglrenderer-android` 子包本身只有符号链接 `bin/virgl_test_server_android -> ../libexec/virglrenderer/virgl_test_server`（dpkg-deb -c 实证），本体在 virglrenderer-bin：libexec_virgl_test_server.so 134536 B + libvirglrenderer.so 2153544 B（RUNPATH=$ORIGIN，epoxy 静态编入，运行时 dlopen libEGL.so.1/libGLESv2.so.2 等）。
- ANGLE 只取 gl 后端一套（libEGL_angle/libGLESv1_CM_angle/libGLESv2_angle/libfeature_support_angle，合计 5730848 B）；vulkan/vulkan-null 两套未取（各约 6.8MB，如需可换）。
- 启动配方（未真机实测）：软链农场建 libEGL.so.1->libEGL_angle.so、libGLESv2.so.2->libGLESv2_angle.so、libGLESv1_CM.so.1->libGLESv1_CM_angle.so，LD_LIBRARY_PATH 指向农场，`virgl_test_server --use-egl-surfaceless --use-gles --socket-path=$TMPDIR/.virgl_test`；guest 内 GALLIUM_DRIVER=virpipe MESA_GL_VERSION_OVERRIDE=4.0，socket 目录 bind 进 guest。

### 4. PulseAudio 17.0-5（GPL-2.0，termux 标注）
- 取 daemon+pactl+全部 60 个 module-*.so 及其 NEEDED 传递闭包，共 92 文件 10498448 B（10.01 MiB）。闭包大头：libc++_shared 1.42MB、libiconv 1.08MB（经 libmp3lame）、libsoxr 0.96MB、libwebrtc-audio-processing-2 0.94MB、libsndfile 链（flac/ogg/vorbis/opus/mp3lame/mpg123）。
- 体积评估：完整 .deb 依赖链 27 包 deb 合计 8.30 MiB、解包含 locale/头文件等远超此数；只取 .so 闭包后 10.01 MiB 未压缩、压缩后约 4MB 量级，在 60–90MiB APK 预算内可接受，不必换替代方案。若要瘦身：砍到 26 个常用模块只省 0.85 MiB（9.16 MiB），不值得；真要大砍只能自编 PA（去掉 libsndfile/webrtc/soxr 依赖）或改 tiny 式 socket PCM 桥+AAudio 自研（工作量大、guest 需 pipewire 模块），列为二期选项。
- 注意：libdbus-1.so 在闭包内（daemon/core 硬 NEEDED），但不需要 dbus daemon；libx11 链不在闭包内（x11=disabled 构建，dpkg Depends 里的 dbus->libx11 是包级依赖，ELF 层不需要，已按 ELF 闭包剔除）。
- 配置：`config/pulseaudio/` 附官方 default.pa/daemon.conf/client.conf/system.pa 原件参考，内含 Termux 硬编码路径，运行时须生成自有配置：daemon.conf 设 dl-search-path=<农场modules目录>、default-script-file=<自有default.pa>；default.pa 至少 load-module module-aaudio-sink（官方默认是 module-sles-sink）、module-native-protocol-tcp auth-ip-acl=127.0.0.1 auth-anonymous=1、module-always-sink、module-suspend-on-idle 等；guest PULSE_SERVER=127.0.0.1。HOME/XDG_RUNTIME_DIR 指向 filesDir 下目录。

### 5. BusyBox 1.38.0-1（GPL-2.0）
- 不是静态版：termux 构建为 4320 B stub + libbusybox.so.1.38.0（876576 B）+ libandroid-selinux（Public Domain）+ libpcre2-8（BSD 3-Clause），合计 1.46 MiB。官方 busybox.net 静态 arm64 版需另行构建/获取，本次按任务口径取 termux 版；bootstrap 用途足够（软链农场兼 sh/cat/xz/gzip/sed/rm/unzip 等 applet 名，applet 全集未逐个验证）。

### 6. Mesa turnip+zink（guest 侧，本包不含文件，配方如下）
- 判定：/dev/kgsl-3d0 存在 = Adreno；proot 需 --bind /dev/kgsl-3d0。
- 关键坑：发行版 Mesa 多数不带 KGSL 后端（Arch Linux ARM 实证，Local Desktop 因此自编 guest Mesa 到 /opt/localdesktop-mesa，Mesa 26.2.5，-Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl -Dgallium-drivers=zink,softpipe）。Debian 13 guest 的 mesa-vulkan-drivers 是否带 kgsl 未验证——rootfs 路须实测 `vulkaninfo`/glxinfo，不行就照 Local Desktop 配方自编一份 guest Mesa（Docker linux/arm64 构建）随 rootfs 分发。Termux 侧 mesa-vulkan-icd-freedreno 是 Bionic 版，glibc guest 不能加载，不要拿来凑。
- guest 包（Debian 口径）：mesa-vulkan-drivers、libgl1-mesa-dri（zink/llvmpipe）、libegl-mesa0、mesa-utils、vulkan-tools；自编路线则 /opt 下整套+vkprobe 探测。
- 环境变量配方（DroidDesk/Local Desktop 实查合并）：
  - 通用：TU_DEBUG=noconform、ZINK_DESCRIPTORS=lazy、MESA_LOADER_DRIVER_OVERRIDE=zink、GALLIUM_DRIVER=zink、MESA_VK_WSI_DEBUG=sw（X11 无 dma-buf 时软件 WSI）、LIBGL_KOPPER_DRI2=1、MESA_GL_VERSION_OVERRIDE=4.6、MESA_GLES_VERSION_OVERRIDE=3.2、MESA_NO_ERROR=1。
  - 自编 Mesa 追加：VK_ADD_DRIVER_FILES=/opt/<mesa>/share/vulkan/icd.d/freedreno_icd.aarch64.json、__EGL_VENDOR_LIBRARY_FILENAMES=.../50_<vendor>.json、__GLX_VENDOR_LIBRARY_NAME=<vendor>；先 vkprobe 探测成功才启用，失败回退 llvmpipe（GALLIUM_DRIVER=llvmpipe）。
  - virgl 档：GALLIUM_DRIVER=virpipe；llvmpipe 档：LIBGL_ALWAYS_SOFTWARE=1 或 GALLIUM_DRIVER=llvmpipe。

## 许可证
全文在 `licenses/`：GPL-3.0（termux-x11）、GPL-2.0（proot/busybox/pulseaudio/dbus/libflac 部分）、LGPL-2.0/2.1（libsndfile/libsoxr/libmpg123/libmp3lame/libiconv/libflac）、Apache-2.0（ANGLE 部分/abseil）、proot-COPYING、angle/virglrenderer/libandroid-shmem/libandroid-execinfo/libogg/libopus/libvorbis/libwebrtc-audio-processing/speexdsp/libsoxr/pcre2 各自 copyright 文件。
其余依赖许可证（termux-packages build.sh 标注）：libtalloc GPL-3.0、libandroid-selinux Public Domain、libc++ NCSA、libltdl（libtool 包 GPL-2.0 标注）、libiconv LGPL-2.1/GPL-3.0。
随包义务：app 整体 GPLv3、附对应源码或书面要约（termux-x11/proot/pulseaudio/busybox 等源码获取方式写进 app 关于页）。

## 文件清单（jniLibs/arm64-v8a/）

| 组 | jniLibs 名 | 真名（软链农场还原） | 字节 | sha256 | NEEDED |
|---|---|---|---|---|---|
| busybox | `libandroid-selinux.so` | `libandroid-selinux.so` | 178664 | `1b895fbc1d05d0d83fb40a2e2aa2ca3976acbd6695119a8a278227c87a770a0e` | libpcre2-8.so, liblog.so, libc.so |
| busybox | `libbusybox.so.1.38.0.so` | `libbusybox.so.1.38.0` | 876576 | `b8153ac191754afcd6dd1896f961c7ecf3965cafd727a2690f648fdd9ba57cc1` | libandroid-selinux.so, libm.so, libc.so |
| busybox | `libexec_busybox.so` | `busybox` | 4320 | `db7f2a847ab051086c71d1c8c367e71adf59a3c39c8323ff801126ff11c84058` | libbusybox.so.1.38.0, libc.so |
| busybox | `libpcre2-8.so` | `libpcre2-8.so` | 475144 | `11777fde1b145c9efaa9302fcee088694794026673967cf1080b50e26de3fa84` | libc.so |
| proot | `libandroid-shmem.so` | `libandroid-shmem.so` | 14432 | `84475798e07c8174dbbfaec70a827fdb02f19ffa69a589380c13e7507fd0e731` | liblog.so, libc.so |
| proot | `libexec_proot.so` | `proot` | 295928 | `cc40ca2e090178eee6a5a2fa59105cf394e8c83230315abc8aa2aacc56136826` | libtalloc.so.2, libandroid-shmem.so, libc.so |
| proot | `libexec_proot_loader.so` | `loader` | 18136 | `1da54355333cca3fb6ee10e3b82a24df24fb230c99241ce83809bf9e240609b5` | - |
| proot | `libexec_proot_loader32.so` | `loader32` | 6244 | `c429996fee730e1a4fe12625b22dab5a5bc2847a4cae274d36fd4a19cd8299a8` | - |
| proot | `libtalloc.so.2.so` | `libtalloc.so.2` | 34096 | `71983028b0c38e5e3efe635a3c249724d6af73dfee7c40731430b397599e6cb5` | libc.so |
| pulseaudio | `libFLAC.so` | `libFLAC.so` | 210240 | `8754519258cfa87889a08856dddd8dc45fb899f172ca96b425b7ed7edaf24ff0` | libogg.so, libc.so, libm.so |
| pulseaudio | `libabsl_raw_logging_internal.so` | `libabsl_raw_logging_internal.so` | 36320 | `3a503c4fdcea77910a5013f503ea4f0af62f5da5ee0623e5b36007c716e3ad77` | libc++_shared.so, libdl.so, libc.so |
| pulseaudio | `libabsl_strings.so` | `libabsl_strings.so` | 162416 | `9d5bf81075a89a15ee58c0fc9d778c34eb9b8f38ba50746f0760195c180bebc0` | libabsl_strings_internal.so, libabsl_throw_delegate.so, libabsl_raw_logging_internal.so, libc.so, libc++_shared.so, libm.so, libdl.so |
| pulseaudio | `libabsl_strings_internal.so` | `libabsl_strings_internal.so` | 38120 | `05c308c20afdb9e372a411a91b7279d32ee13b907e9a4c63d5cceb0c03bee0a6` | libc.so, libabsl_raw_logging_internal.so, libc++_shared.so, libdl.so |
| pulseaudio | `libabsl_throw_delegate.so` | `libabsl_throw_delegate.so` | 42040 | `01aac4721151ee412f782b34761c03d06451eb3562adeb863b1b9cb0bb97ba91` | libc++_shared.so, libdl.so, libc.so |
| pulseaudio | `libandroid-execinfo.so` | `libandroid-execinfo.so` | 34696 | `778fa9eaf0a6f53282af6f24d2f93f56653c008b0f6c0041b6844dbda05aae3d` | libdl.so, libc.so |
| pulseaudio | `libc++_shared.so` | `libc++_shared.so` | 1423696 | `05bef9d3901910c3ff8ab450b03bc8b28383d363a2290f2f7b9aed7331ea6ff7` | libc.so, libm.so, libdl.so |
| pulseaudio | `libcli.so` | `libcli.so` | 8328 | `55069cfdb239df268cc3c69addf9dfe1245842706f2bca6ffae32d15d290dd1d` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libdbus-1.so` | `libdbus-1.so` | 307240 | `8fa00e8a0179cdbd2788bf95b42db7b7e2fc9d43e8fd9e745a203a7818bbafff` | libc.so |
| pulseaudio | `libexec_pactl.so` | `pactl` | 72336 | `808b93c501c9dce15424682bc930a6396d26affcbce5c72094e77f2b3da60090` | libpulsecommon-17.0.so, libpulse.so, libsndfile.so, libc.so |
| pulseaudio | `libexec_pulseaudio.so` | `pulseaudio` | 72224 | `9052c3654a149a33264ae5f13b9d551b150644373dd30a6d7febea05ab2aaad2` | libpulsecore-17.0.so, libpulsecommon-17.0.so, libpulse.so, libltdl.so, libdbus-1.so, libdl.so, libc.so |
| pulseaudio | `libiconv.so` | `libiconv.so` | 1083488 | `540df15e445f9117ce757dedf54fefd93c4db34ecf2caf06ef1cb397ac6fc940` | libc.so |
| pulseaudio | `libltdl.so` | `libltdl.so` | 36048 | `4a4173e037dc99e186fc2ffcdeb59165b62ecb3203e645d4f62aa4d38056012e` | libdl.so, libc.so |
| pulseaudio | `libmodule-aaudio-sink.so` | `module-aaudio-sink.so` | 18224 | `4577d144b51517bb7dd57fe26c1bc734c6c1a9880b209b83395f661a50176c65` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libaaudio.so, libc.so |
| pulseaudio | `libmodule-allow-passthrough.so` | `module-allow-passthrough.so` | 12312 | `5b2a33c9bbfe91af5c95dfa367517f1df625c0eb3bcb25f0cd4cbe1dbb9baebe` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-always-sink.so` | `module-always-sink.so` | 8744 | `8515f8b8c31122359e567b3b97a53bae271d592091c5c2f8cc46a8f5c6fd94d3` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-always-source.so` | `module-always-source.so` | 8776 | `3f8ed113822965d7f94e729bc593615a3ff0231408294baf0c3d60831bd1b096` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-augment-properties.so` | `module-augment-properties.so` | 14376 | `85b0bdaafa276c21104426d30cf36c1a260185049fa5fc478ff83e7037b84d25` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-card-restore.so` | `module-card-restore.so` | 19816 | `2cb32b97a8abeb26f389c701efa3532fefea0ec321d130715387a611b57073a6` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-cli-protocol-tcp.so` | `module-cli-protocol-tcp.so` | 8312 | `166cb0ff780b1645f7077c39314774c63c84fa913f343ffcc8630ab9b7088a18` | libprotocol-cli.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-cli-protocol-unix.so` | `module-cli-protocol-unix.so` | 7824 | `daaa9a070b70eafb7653b2cd9978186926bbc10b9d3361a14b2f8efbad54dfe7` | libprotocol-cli.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-cli.so` | `module-cli.so` | 7624 | `c7a19aacd2bff066d576557acbd58e8c4da5f37c5afa6123aaab0df3d7bee2db` | libcli.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-combine-sink.so` | `module-combine-sink.so` | 37664 | `ef56634827322aeb0c4df528e6670a619db0cde8b94c63e136d1d55d3c49d7bf` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-combine.so` | `module-combine.so` | 6112 | `569f50b3161aa89668803274faf864ce4aae999bfc504c97b9caa2a1800b6926` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-console-kit.so` | `module-console-kit.so` | 13800 | `dd6684dd3f45815e19e45f8fd6814ce7a157b6319dcc524f4385557186b20893` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libdbus-1.so, libc.so |
| pulseaudio | `libmodule-dbus-protocol.so` | `module-dbus-protocol.so` | 207168 | `13852843eea9941d18b8923887a18e1f4e1589255967cdd84c8ebff8fe4d1a6f` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libdbus-1.so, libc.so |
| pulseaudio | `libmodule-default-device-restore.so` | `module-default-device-restore.so` | 9416 | `ef16f678617d75667058e1c4575d84b3b3dddad3339fa17136d5ac51ea9c4cc9` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-detect.so` | `module-detect.so` | 5640 | `639f6c861aa6496b038cae3bae0262eafa849ae3e81a202a4111319233246499` | libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-device-manager.so` | `module-device-manager.so` | 36752 | `66f41921252958613e1e2f84dc80598ee9b9c4c66ad7803bf7963ad17b02c685` | libprotocol-native.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-device-restore.so` | `module-device-restore.so` | 32304 | `0a71c4e59a041e2cd08f1b206bdb6eb4e02a1283d604044ca3f8e6985255b320` | libprotocol-native.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-echo-cancel.so` | `module-echo-cancel.so` | 67912 | `a98815f74e74be2c71e5829b7e4da08ecf874b862e3887a5b8bc512041977876` | libwebrtc-util.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libm.so, libspeexdsp.so, libc.so |
| pulseaudio | `libmodule-filter-apply.so` | `module-filter-apply.so` | 22552 | `9e7a7a4c667ec76138eb6ca602e558ee75aab65182102d91a4a9a31d24e2eacf` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-filter-heuristics.so` | `module-filter-heuristics.so` | 10040 | `01166ea74f981bab92b7185b7cf92164f5e75833c309ad24c05e5898986c088f` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-http-protocol-tcp.so` | `module-http-protocol-tcp.so` | 8896 | `4023671402cdfca27d48cd9f6036aa909010c00fe527ffa40d089f069284b4fd` | libprotocol-http.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-http-protocol-unix.so` | `module-http-protocol-unix.so` | 8368 | `0e9f4586ba372c00f5b01a16bb94026a11a83eedc3f9a2c28543e868abc66658` | libprotocol-http.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-intended-roles.so` | `module-intended-roles.so` | 13136 | `57562e5474660520702be5d840abddafdd5107aa3b70fc2215d0490c6ce5c35b` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-ladspa-sink.so` | `module-ladspa-sink.so` | 40440 | `72e02fde12a20eee4a46fef9c3f0155a0d4f45c9b384e46d611832d79f1cc332` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libdbus-1.so, libm.so, libltdl.so, libc.so |
| pulseaudio | `libmodule-loopback.so` | `module-loopback.so` | 39296 | `c0f2460378455abcf2e835326357545afa2e3466b98ae23152017f0d4bfa17cc` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-match.so` | `module-match.so` | 10976 | `9281820d76cc65af711c3b4f39aecdd1e068c06728125509ff0392b81e0bfeac` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-mmkbd-evdev.so` | `module-mmkbd-evdev.so` | 9976 | `471f939644136dbd90e634c0e497f06ecf1fd407b93bbc66db633bfe7698b941` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-native-protocol-fd.so` | `module-native-protocol-fd.so` | 6576 | `5ab1b2de99c8708febf14adbf6bfdf644687bd60e80868ebe6aebc16395a4549` | libprotocol-native.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-native-protocol-tcp.so` | `module-native-protocol-tcp.so` | 9680 | `f6eca43649a788eaec9433d3c5b79bc87114c110de71e5570a07fa86cf49f3cd` | libprotocol-native.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-native-protocol-unix.so` | `module-native-protocol-unix.so` | 9360 | `b017ef53b6fabf0249f5beacec22d9671328732f967607a5e9f29821f66299e5` | libprotocol-native.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-null-sink.so` | `module-null-sink.so` | 17120 | `c9212f905f26f94ba12d6cb47302ce29850e32177e3d021ac607e6184c0a8649` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-null-source.so` | `module-null-source.so` | 14224 | `0cfb72de9cdc4a2969d02b610fcd412041da0c1cd01266a4e55efb3c918e781a` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-pipe-sink.so` | `module-pipe-sink.so` | 19448 | `a75b98aa79ce8fad855a99aa1d4b9ef2362b00df010341fab32dd88872bc6d49` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-pipe-source.so` | `module-pipe-source.so` | 15592 | `239018a1d99a58467dfd3d5ebc8018ce6f1c6a12a7f42d4b30d79b2bf057c520` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-position-event-sounds.so` | `module-position-event-sounds.so` | 8816 | `f3d852724ab940de3af851291a5111f045d5f2370ba7f5fd345f937d56384ae0` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-remap-sink.so` | `module-remap-sink.so` | 20240 | `e77543f1ac06ed2d85f3865eccba4bef7abf278d33682f1b694cfabcc9a4d100` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-remap-source.so` | `module-remap-source.so` | 19936 | `57a704b7ea0c65113a7dc1a2481f02fa97fe19f62b38a30afd183bc0b6269b29` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-rescue-streams.so` | `module-rescue-streams.so` | 4960 | `2074f03fb559695621367ab61c34219c2874916304075f680fa42ca8b89599fb` | libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-role-cork.so` | `module-role-cork.so` | 21920 | `983454580033c595375e6384ad045f69ad2ca352d944071f088f506664aeb7e3` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-role-ducking.so` | `module-role-ducking.so` | 22280 | `be1f76adf42c8f14642b2a9de00da0e29fd1face391504692fe435cefe2c3870` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-rtp-recv.so` | `module-rtp-recv.so` | 23912 | `e4749d19bb5df5459fb4accaf9ede441f38bb982b6f0bfc14e7c4dfcf2fd4a4b` | librtp.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-rtp-send.so` | `module-rtp-send.so` | 19944 | `e98754c0b5735fb71db01f18d61508b4fc6fa252da2e2e6d458e2d151f0ab4e5` | librtp.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-rygel-media-server.so` | `module-rygel-media-server.so` | 40432 | `ce5626950cbe52995ffb828c36d209277a0757650980b1e965ff10d05f7d0ded` | libprotocol-http.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libdbus-1.so, libc.so |
| pulseaudio | `libmodule-simple-protocol-tcp.so` | `module-simple-protocol-tcp.so` | 9144 | `b9b6fb907c0a5781e5a7d1984ad328142b7d0902c655c2cb3534227dd9c9c269` | libprotocol-simple.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-simple-protocol-unix.so` | `module-simple-protocol-unix.so` | 8624 | `8601d1b1b621ddeb0d5e38ee79243d2e21f717777d8f26931b76691a6083996c` | libprotocol-simple.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-sine-source.so` | `module-sine-source.so` | 13968 | `c16951decc06d133ff2ee15bae16fe4b2a01f5dbbf46ce2e1b0927539d35162a` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-sine.so` | `module-sine.so` | 10360 | `e6014dfffa68185f3a175da976ab0b2a85ff8dad5bacde1ee9cfa7abad07326e` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-sles-sink.so` | `module-sles-sink.so` | 19472 | `3028e8a80823ea8d2dd08a6cbb2ab0645864f4d973001fcbbdd9164855fe576f` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libOpenSLES.so, libc.so |
| pulseaudio | `libmodule-sles-source.so` | `module-sles-source.so` | 16048 | `3a444eb11fbdb4fbd07f2eb0b3a57142761ba6c5417fe3117165455f203d6a6e` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libOpenSLES.so, libc.so |
| pulseaudio | `libmodule-stream-restore.so` | `module-stream-restore.so` | 64808 | `b5f0243db57c6e43f97ffe017f15f3447642682211f4328a5d55296419a75379` | libprotocol-native.so, libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libdbus-1.so, libc.so |
| pulseaudio | `libmodule-suspend-on-idle.so` | `module-suspend-on-idle.so` | 18872 | `2674552adfdf91db32fbbe6289143e919e263b97f57f4de2eab09a0a996160e4` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-switch-on-connect.so` | `module-switch-on-connect.so` | 9960 | `9251aa940ee1020dd0c4390e3a6bee2396143bd7a6c796fc12510ee7134fb3c7` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-switch-on-port-available.so` | `module-switch-on-port-available.so` | 13376 | `9035f730160f34b2faf07288cb698aeef11da2d5981a8b024d6149daaa7aaa01` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-tunnel-sink-new.so` | `module-tunnel-sink-new.so` | 26616 | `9c7facf3b7b18426e86e200fc7e2756a2a72efe04d3c4a156a65120095228cb3` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-tunnel-sink.so` | `module-tunnel-sink.so` | 47472 | `06e1c88a5b085d1fbd0cb2aa99e422589d332b7f365f394e2d0f704af1c3ce34` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-tunnel-source-new.so` | `module-tunnel-source-new.so` | 25648 | `973a2b217ac4135d9736ea4a04a0692c0ca4734312e1432499b824056a7e30ee` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-tunnel-source.so` | `module-tunnel-source.so` | 43768 | `61c3e36f24295c3fa3bd3e56260ffaf1fa04c4e0c86f104b1592edb0a63aab4a` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-virtual-sink.so` | `module-virtual-sink.so` | 23824 | `9acc20a27550e9aea1ff497361488644d84c8592985ac72d139b71011bc7d5d9` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-virtual-source.so` | `module-virtual-source.so` | 25776 | `8303988a48ae542225f15ce7433edbbe8eb54724395c101835c9f841141d9282` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmodule-volume-restore.so` | `module-volume-restore.so` | 6424 | `9cfd05be16fa1d80cd19c0072011def0fdab0ee07163f13dc1e4d3db48fd3ca5` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libmp3lame.so` | `libmp3lame.so` | 197832 | `ef84e3a27467217b96f86da4532f8ebe47e20649969dad59212e8a21f9001fab` | libmpg123.so, libm.so, libc.so |
| pulseaudio | `libmpg123.so` | `libmpg123.so` | 241488 | `95672cee2379c1ebc9fc8296c78f08dac600ed114310a54568e3f74edce316de` | libm.so, libc.so |
| pulseaudio | `libogg.so` | `libogg.so` | 27760 | `bf430f65013e219a867ff927249022ee900edbd6642fa9c4f36104b7c681beaa` | libc.so |
| pulseaudio | `libopus.so` | `libopus.so` | 321240 | `6afdade25e445ddbd7ed1ad077acd8445ded67f4b295585ec0e9f501ce7305c7` | libm.so, libc.so |
| pulseaudio | `libprotocol-cli.so` | `libprotocol-cli.so` | 10736 | `9d7aeae74524fb7670d3febed6dceca8c855d420169590921e62145b2b40fe95` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libcli.so, libc.so |
| pulseaudio | `libprotocol-http.so` | `libprotocol-http.so` | 31008 | `e86a805f7cb86a2d4e72446b1871d67b3f063fdd37444a17d245acefc1d5da3c` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libprotocol-native.so` | `libprotocol-native.so` | 114080 | `b75270c41688c447c58ea596108650d4a6b9056ba6bc1fde3c6ad95f7a2c5dc5` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libprotocol-simple.so` | `libprotocol-simple.so` | 26368 | `1c2ed9f3c24841b8c5f53a1e2b54d646a390b76b6bdb0afe067a191279573bc7` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libpulse.so` | `libpulse.so` | 302104 | `b387a683f7a9c8fde2fb2396dce8184aaa8231740467efd46d49a4b0abc373aa` | libpulsecommon-17.0.so, libm.so, libdbus-1.so, libdl.so, libiconv.so, libc.so |
| pulseaudio | `libpulsecommon-17.0.so` | `libpulsecommon-17.0.so` | 483856 | `e4b03fd33d52e221e9c28d24b3a7b8da3d2a9db0f927eb58dc14cbe28de350bd` | libm.so, libdl.so, libc.so, libiconv.so, libsndfile.so, libdbus-1.so, libandroid-execinfo.so |
| pulseaudio | `libpulsecore-17.0.so` | `libpulsecore-17.0.so` | 598008 | `cca7e0a59b06c0682dbb9418d331cf178d9ed0d78fe4c8240ab5fb6e097b1bc5` | libpulsecommon-17.0.so, libm.so, libltdl.so, libc.so, libsndfile.so, libdbus-1.so, libsoxr.so, libspeexdsp.so |
| pulseaudio | `librtp.so` | `librtp.so` | 39408 | `428a59517cb8548b6f8da50cd01d0f3564fee3c59bdd38c9c98c4d926b349cf5` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libc.so |
| pulseaudio | `libsndfile.so` | `libsndfile.so` | 439352 | `079263392fddcdd975f2d452f6fd654e26f199fda1c85e08d67fedfbb4b55825` | libFLAC.so, libvorbis.so, libvorbisenc.so, libopus.so, libogg.so, libmpg123.so, libmp3lame.so, libm.so, libc.so |
| pulseaudio | `libsoxr.so` | `libsoxr.so` | 961800 | `57381eeaeb85f85a0ec046d428af91fc1f46ecbf7f1dd1ee21d04c8609c89fb7` | libm.so, libdl.so, libc.so |
| pulseaudio | `libspeexdsp.so` | `libspeexdsp.so` | 56792 | `0a6d83cc06f42852ff7b4e31e926956ad8f169f6edd770fd5ddaea3092d02f66` | libm.so, libc.so |
| pulseaudio | `libvorbis.so` | `libvorbis.so` | 150272 | `8d0b6676b7ae54287021095cd2210f8241741f3cfee0702c8ecd7eb8a9474f45` | libm.so, libogg.so, libc.so |
| pulseaudio | `libvorbisenc.so` | `libvorbisenc.so` | 647104 | `5aff8bb63cd4690364629e3b6024a8eb449277259406781cac3b726160bc0e36` | libvorbis.so, libogg.so, libc.so |
| pulseaudio | `libwebrtc-audio-processing-2.so` | `libwebrtc-audio-processing-2.so` | 937216 | `985321d39b860593463fd00b2db12ec8b5bed9dad7f3168627c14be179b2c461` | liblog.so, libc.so, libabsl_strings.so, libc++_shared.so, libm.so, libdl.so |
| pulseaudio | `libwebrtc-util.so` | `libwebrtc-util.so` | 39776 | `00970a537b1cae107d7b468f3f2f42160c7e43e65ede0633aea9bfb282810de5` | libpulse.so, libpulsecommon-17.0.so, libpulsecore-17.0.so, libwebrtc-audio-processing-2.so, libc.so, libc++_shared.so, libdl.so |
| termux-x11 | `libXlorie.so` | `libXlorie.so` | 3076184 | `f3542b3eee2864f5caa058b4f4ec2a3f53f4a612a5558b7f5744fefb0ec8a6f4` | libGLESv2.so, libandroid.so, libmediandk.so, liblog.so, libm.so, libz.so, libEGL.so, libdl.so, libc.so |
| virgl | `libEGL_angle.so` | `libEGL_angle.so` | 327536 | `902da0dabfdc87ed572b7c597e9007066f871e9674ba2ff7c1c73c51d6066a99` | libdl.so, libc.so |
| virgl | `libGLESv1_CM_angle.so` | `libGLESv1_CM_angle.so` | 299704 | `8495dcb6af2d5743283c783a58e744ed160d868e1baf6322aa7ee71b006cbe65` | libGLESv2_angle.so, libdl.so, libc.so |
| virgl | `libGLESv2_angle.so` | `libGLESv2_angle.so` | 4763080 | `31e5bd3df0a8b0a67633d168d6983ea818a02c4844d14e863f5fc53e9e5edb5f` | libdl.so, libm.so, libandroid.so, liblog.so, libc.so |
| virgl | `libexec_virgl_test_server.so` | `virgl_test_server (=virgl_test_server_android)` | 134536 | `acb4e66726ed42c86b2c6fe6d9b5f30414cafc0f779060e83b65811d3e4a369b` | libvirglrenderer.so, libc.so |
| virgl | `libfeature_support_angle.so` | `libfeature_support_angle.so` | 340528 | `afa4ffcda88fca52007ed8a40bfd9bfd27db34f465c753b1d4c4e0540ca7b252` | liblog.so, libdl.so, libm.so, libc.so |
| virgl | `libvirglrenderer.so` | `libvirglrenderer.so` | 2153544 | `1ab0785ec715ad2c1e0faffedcd2f9ec1227e91edd8a81328ead220d04867a7e` | libm.so, libdl.so, libc.so |

## 缺口与未测
- 全部组件未真机运行：libXlorie 直接 JNI 启动、virgl ANGLE dlopen 软链、PulseAudio dl-search-path、proot/busybox 在 com.linuxdesk 下 LD_LIBRARY_PATH 解析，均待荣耀 X70 实测。
- libXlorie 烘焙 APPLICATION_ID 问题见上；长期应源码重编 lorie。
- BusyBox applet 全集、Debian guest Mesa 的 KGSL 支持未验证。
- ANGLE vulkan 后端、virgl_render_server（venus）未取，需要再补。

## 2026-12-24 集成更新：lorie Java 层 + libpty

- lorie Java 层已 vendor 并入工程 src/lorie（com.termux.x11 全套、AIDL 生成类、
  Prefs/BuildConfig 手写等价物、res-lorie 资源、shell-loader stub compileOnly），
  依赖 AAR/JAR 在 vendor-deps/（官方 Google Maven/Maven Central，清单 DEPS.md）。
  XServerService/DesktopView 已由反射改为直连（bind binder + 内嵌 LorieView），
  宿主补丁与集成链见 src/lorie/VENDOR.md。真机 lorie 启动仍未测。
- libpty.so 新增（第 109 个组件）：native-src/pty/pty.c 自编，SDK 无 NDK，
  用 zig cc 0.14.1 交叉编译 arm64（stub libc.so 链接，DT_NEEDED 只有 libc.so），
  7312 B，sha256 `b5ff644ed2f762ae90a9c2a22722128ceac93e17b531abb667e8172df20f3f9e`，
  放 jniLibs/arm64-v8a/libpty.so，终端自动切真 PTY。宿主同源码实测通过，真机未测。
  构建脚本 native-src/pty/build-libpty.sh（有 NDK 时自动改走 NDK clang）。
