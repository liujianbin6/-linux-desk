# lorie Java 层 vendor 说明

来源：termux-x11 克隆 `termux-x11 上游仓库`，HEAD `cd8b72d`
（fix(lorie): keep the cursor surface at the pointer on Android 11-12L，2026-12-23），
与 native/jniLibs/arm64-v8a/libXlorie.so（nightly 20261223，target commit d55f1b7e）同代。
许可证 GPL-3.0，全文 `LICENSE.termux-x11`；app 整体 GPLv3 随包附源码。

## 并入内容（包名 com.termux.x11 不变，JNI 按类名注册）

- `src/lorie/com/termux/x11/`：CmdEntryPoint、LorieView、LorieBinder、MainActivity、
  LorieApp、LoriePreferences、BroadcastRecorder，及 input/（7）、extrakeys/（6）、utils/（5）
  全部上游 Java 源码（25 个文件，无 Kotlin 源码，不需要 kotlinc）。
- AIDL 生成类：ICmdEntryInterface、IRemoteCmdImterface 由 SDK build-tools 34 aidl 工具
  （-p platforms/android-34/framework.aidl）从上游 .aidl 生成，产物入源码树。
- 生成物手写等价物：Prefs.java（按上游 lorie/build.gradle generatePrefs 逻辑从
  app/res-lorie/xml/preferences.xml 生成，52 项）、BuildConfig.java
  （APPLICATION_ID=com.linuxdesk，VERSION_NAME=1.03.01-cd8b72d，COMMIT=cd8b72dc）。
- 资源：`app/res-lorie/` 为上游 lorie/src/main/res 全套（65 文件）+
  templates/xml/shortcuts.xml 生成的 xml/lorie_shortcuts.xml（APPLICATION_ID 已替换）。
- 隐藏 API stub：`src/lorie-stub/android/...`（上游 shell-loader/stub，compileOnly，
  只进 javac classpath，不进 dex；运行时由系统类替换）。
- 依赖：vendor-deps/ 下 AAR/JAR（androidx.preference 1.2.1、
  lifecycle-viewmodel-ktx 2.11.0、kotlin-stdlib-jdk8/stdlib 2.5.0 为上游 build.gradle
  钉版；appcompat 1.7.1、viewpager 1.0.0 为源码直接 import 补入；其余 POM 传递闭包），
  官方 Google Maven / Maven Central，版本与 sha256 见 vendor-deps/DEPS.md，
  复现脚本 vendor-deps/fetch_deps.py（最新版胜出，同 Gradle）。
  构建时排除 activity-ktx/collection-ktx/lifecycle-runtime-ktx 三个旧 ktx 包
  （与新版主包重复类且无 Kotlin 调用方）。
- d8：build-tools 34 的 d8 8.2 对 appcompat 1.7.1 / collection 1.5 类 NPE，
  改用 Google Maven com.android.tools:r8:8.13.19 jar 的 D8（build.sh 自动探测
  vendor-deps/r8-8.13.19.jar 或 vendor-deps/r8-8.13.19.jar）。

## 宿主补丁（均标 `linuxdesk host patch`，共 2 个文件）

- CmdEntryPoint：新增 public 无参构造，XServerService（:xserver 进程）直连创建后
  调 native start(args)，不走 app_process main()/shell-loader 路径
  （nightly .so 烘焙 APPLICATION_ID=com.termux.x11，loader 路径会查包+验签）。
- LorieView：新增 (Context) 构造供桌面页程序化嵌入；activity 为 null
  （不在上游 MainActivity 内）时 prefs 取 LorieApp.builtInPrefs、Surface 经
  setHostService(ICmdEntryInterface) 的 windowChanged/cursorWindowChanged 送 server、
  硬件键 dispatchKeyEventPreIme 直转 sendKeyEvent、mExtraKeys/mInputHandler 空守卫、
  sendSurface 改 public。上游 MainActivity 内行为不变。

## 宿主集成（com.linuxdesk 侧）

- AndroidManifest：application name=com.termux.x11.LorieApp；并入上游 MainActivity
  （非启动入口，桌面页「全屏桌面」打开）、MainActivity$MainActivityTagged、
  LoriePreferences、KeyInterceptor 无障碍 service、LoriePreferences$Receiver、
  LorieApp$Receiver、WRITE_SECURE_SETTINGS；另并入 androidx.startup/
  profileinstaller/emoji2/core 的 AAR manifest 组件。
- XServerService：设 TMPDIR/HOME/XDG_RUNTIME_DIR/XKB_CONFIG_ROOT、清残留 socket、
  CmdEntryPoint.ctx=this 后线程内 start([":0","-nolock"])；onBind 返回 entry binder；
  停止杀 :xserver 进程（native 无停机接口）。
- DesktopView：内嵌 LorieView，bind XServerService 拿 binder 后
  getLogcatOutput/startLogcat、getXConnection/connect、sendSurface、
  reloadPreferences（剪贴板 native 回调随之生效）；触摸双模式本层转发
  sendMouseEvent，键盘走 LorieView InputConnection + 硬件键直转。
  ACTION_START 广播链（LorieApp$Receiver→pendingConnections）保留兜底，
  直连成功后清 pending 避免上游 MainActivity 重复连接。

## 没测到的

- 真机 lorie 启动未测：直接 JNI 启动绕过烘焙 APPLICATION_ID 校验为源码阅读判断；
  Surface/输入/剪贴板/偏好广播均未在荣耀 X70 实测。
