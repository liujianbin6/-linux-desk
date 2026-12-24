#!/usr/bin/env python3
# check_ui.py：控件 id、主题 6 套、版本、中文文案、清单与结构抽查。任一失败退出码 1。
import os, re, sys
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
passed = failed = 0
def ok(cond, name):
    global passed, failed
    if cond: passed += 1
    else:
        failed += 1
        print("FAIL:", name)
def read(p):
    with open(os.path.join(ROOT, p), encoding="utf-8") as f:
        return f.read()

manifest = read("app/AndroidManifest.xml")
ok('package="com.linuxdesk"' in manifest, "包名 com.linuxdesk")
ok('android:versionCode="16"' in manifest, "versionCode 16")
ok('android:versionName="2.5"' in manifest, "versionName 2.5")
ok('android:minSdkVersion="28"' in manifest, "minSdk 28")
ok('android:targetSdkVersion="34"' in manifest, "targetSdk 34")
ok('extractNativeLibs="true"' in manifest, "extractNativeLibs（nativeLibraryDir 执行）")
ok(':xserver' in manifest, "X server 独立进程")
ok('ContainerProvider' in manifest and 'MANAGE_DOCUMENTS' in manifest, "SAF DocumentsProvider")
ok('UpdateJobService' in manifest, "定时更新 JobService")
ok('KeepAliveService' in manifest, "保活前台服务")

strings = read("app/res/values/strings.xml")
ok("Linux桌面" in strings, "app 名 Linux桌面")

themes = read("src/core/com/linuxdesk/core/Themes.java")
for name in ["玻璃蓝紫", "暗夜黑", "浅色清新", "暖橙落日", "墨绿", "樱粉"]:
    ok(name in themes, f"主题 {name}")

ui = read("src/app/com/linuxdesk/Ui.java")
main = read("src/app/com/linuxdesk/MainActivity.java")
ids_block = ui[ui.index("class Ids"):]
ids = re.findall(r"\b([A-Z_]+) = (\d+)", ids_block)
ok(len(ids) >= 40, f"控件 id 数量 {len(ids)}")
values = [v for _, v in ids]
ok(len(values) == len(set(values)), "控件 id 不重复")
for name, _ in ids:
    ok(f"Ids.{name}" in main, f"控件 id 被使用 {name}")

for word in ["终端", "桌面", "容器管理", "设置", "诊断", "帮助", "开始安装",
             "常用操作", "连服务器", "电池白名单", "重新检测", "备份", "主题",
             "图形档位", "定时检查更新", "剪贴板", "返回"]:
    ok(word in main, f"中文文案「{word}」")
ok("onBackPressed" in main and "NavStack" in main, "返回键逐级退")
ok("BACK_BTN" in main, "页面顶部返回按钮")

for core_file, words in [
    ("src/core/com/linuxdesk/core/DownloadPlan.java", ["jsDelivr", "gh-proxy", "断点续传", "竞速"]),
    ("src/core/com/linuxdesk/core/SafeExtract.java", ["symlink", "硬链接转复制"]),
    ("src/core/com/linuxdesk/core/ProotCommand.java", ["--link2symlink", "--kernel-release=6.6.0", "--change-id=0:0", "PULSE_SERVER", "/android"]),
    ("src/core/com/linuxdesk/core/GraphicsTier.java", ["turnip", "virgl", "llvmpipe", "kgsl", "virtio_gpu", "VIRGL_SOCKET_PATH", "swrast", "freedreno_icd.json", "GRAPHICS="]),
    ("src/app/com/linuxdesk/AppEnv.java", ["graphics.env", "graphics.conf"]),
    ("src/app/com/linuxdesk/MainActivity.java", ["清华镜像", "约600MB", "Wi-Fi", "暂停安装", "v2.5"]),
    ("src/app/com/linuxdesk/SetupController.java", ["清华镜像", "MirrorAssembler", "手动导入", "SetupGate", "单飞", "安装已在进行中"]),
    ("src/app/com/linuxdesk/MirrorAssembler.java", ["清华", "sha256", "断点", "aptGateCommand", "aptPrecheckCommand", "aptListsPresent", "暂停", "seedCaBundle", "http 兜底", "CaInfo", "missingCandidates", "线路结果", "ensureBaseTools", "ensureAwkLink", "cleanStaleApt", "killGuestTree", "DPkg::Lock::Timeout", "lockFileFree"]),
    ("src/core/com/linuxdesk/core/CaBundle.java", ["cacert.pem", "curl.se", "EXPECTED_SHA256", "MIN_CERTS", "countCerts"]),
    ("src/core/com/linuxdesk/core/DebianMirror.java", ["mirrors.tuna.tsinghua.edu.cn", "mirrors.ustc.edu.cn", "mirrors.aliyun.com", "deb.debian.org", "trixie-security"]),
    ("src/core/com/linuxdesk/core/AssemblyPlan.java", ["BOOTSTRAP_SEEDS", "FULL_PACKAGES", "xfce4", "firefox-esr", "start-desktop", "约 600 MB", "dpkg --configure -a", "Error-Mode=any", "CaBundle.countCommand", "missingCandidates", "aptListsUsable", "ensureBaseToolsCommand", "mawk", "aptRepairCommand", "AptLock.LOCK_TIMEOUT_OPT"]),
    ("src/core/com/linuxdesk/core/DebianIndex.java", ["InRelease", "SHA256", "resolveClosure"]),
    ("src/app/com/linuxdesk/Downloader.java", ["downloadOrdered", "LinuxDesk/2.5"]),
    ("src/core/com/linuxdesk/core/SetupPipeline.java", ["FIXES", "幂等"]),
    ("src/core/com/linuxdesk/core/TerminalScreen.java", ["OSC", "备用屏幕", "回滚"]),
    ("src/core/com/linuxdesk/core/ClipboardBridge.java", ["32", "敏感"]),
    ("src/core/com/linuxdesk/core/AudioSupervisor.java", ["退避", "麦克风"]),
    ("src/core/com/linuxdesk/core/X11Bridge.java", ["lorie", "触控板", "直触"]),
    ("src/app/com/linuxdesk/NativeBridge.java", ["libexec_proot.so", "libXlorie.so", "nativeLibraryDir", "PROOT_LOADER"]),
    ("src/app/com/linuxdesk/PtyNative.java", ["openPty", "libpty"]),
    ("src/app/com/linuxdesk/Downloader.java", ["竞速", "Range"]),
    ("src/app/com/linuxdesk/SetupController.java", ["sha256", "phantom"]),
]:
    text = read(core_file)
    for w in words:
        ok(w in text, f"{os.path.basename(core_file)} 含「{w}」")

for core_file, words in [
    ("src/core/com/linuxdesk/core/AptLock.java", ["findStaleKillList", "lock-frontend", "DPkg::Lock::Timeout", "ASSEMBLER_MARKERS", "parsePpid"]),
    ("src/core/com/linuxdesk/core/SetupGate.java", ["tryAcquire", "单飞"]),
]:
    text = read(core_file)
    for w in words:
        ok(w in text, f"{os.path.basename(core_file)} 含「{w}」")

build = read("build.sh")
for w in ["aapt2", "d8", "zipalign", "apksigner", "native/jniLibs/arm64-v8a", "linuxdesk.jks"]:
    ok(w in build, f"build.sh 含 {w}")
for density in ["mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"]:
    ok(os.path.isfile(os.path.join(ROOT, f"app/res/mipmap-{density}/ic_launcher.png")), f"图标 {density}")
ok(os.path.isfile(os.path.join(ROOT, "native/README.md")), "native 集成说明")
ok(os.path.isfile(os.path.join(ROOT, "说明草稿.md")), "说明草稿")
ok(os.path.isfile(os.path.join(ROOT, "说明.md")), "说明定稿")

# lorie vendor + libpty 集成断言
for name in ["com.termux.x11.LorieApp", "com.termux.x11.MainActivity",
             "com.termux.x11.LoriePreferences", "KeyInterceptor",
             "LorieApp$Receiver", "LoriePreferences$Receiver"]:
    ok(name in manifest, f"manifest 并入 {name}")
for p in ["src/lorie/com/termux/x11/CmdEntryPoint.java",
          "src/lorie/com/termux/x11/LorieView.java",
          "src/lorie/com/termux/x11/LorieBinder.java",
          "src/lorie/com/termux/x11/MainActivity.java",
          "src/lorie/com/termux/x11/LorieApp.java",
          "src/lorie/com/termux/x11/LoriePreferences.java",
          "src/lorie/com/termux/x11/BroadcastRecorder.java",
          "src/lorie/com/termux/x11/ICmdEntryInterface.java",
          "src/lorie/com/termux/x11/IRemoteCmdImterface.java",
          "src/lorie/com/termux/x11/Prefs.java",
          "src/lorie/com/termux/x11/BuildConfig.java",
          "src/lorie/VENDOR.md",
          "app/res-lorie/xml/preferences.xml",
          "vendor-deps/DEPS.md",
          "native/jniLibs/arm64-v8a/libpty.so",
          "native-src/pty/pty.c",
          "native-src/pty/build-libpty.sh",
          "src/app/com/linuxdesk/PtyProcess.java"]:
    # 完整包不含 native .so 本体（见说明）：解包复验时该项跳过，工程树内照常断言
    if p.startswith("native/jniLibs/") and not os.path.isdir(os.path.join(ROOT, "native/jniLibs")):
        continue
    ok(os.path.isfile(os.path.join(ROOT, p)), f"集成文件 {p}")
ok('APPLICATION_ID = "com.linuxdesk"' in read("src/lorie/com/termux/x11/BuildConfig.java"),
   "lorie BuildConfig APPLICATION_ID=com.linuxdesk")
desk = read("src/app/com/linuxdesk/DesktopView.java")
for w in ["LorieView", "ICmdEntryInterface", "getXConnection", "startLogcat",
          "setHostService", "sendMouseEvent", "reloadPreferences"]:
    ok(w in desk, f"DesktopView 直连 {w}")
xs = read("src/app/com/linuxdesk/XServerService.java")
for w in ["CmdEntryPoint", "entry.start", "XKB_CONFIG_ROOT", "onBind"]:
    ok(w in xs, f"XServerService 直连 {w}")
ok("Class.forName" not in desk and "Class.forName" not in xs, "桌面/X 服务已去反射")
for w in ["vendor-deps", "res-lorie", "extra-packages", "r8-8.13.19"]:
    ok(w in build, f"build.sh 含 {w}")


# v1.1：未托管 manifest 自动下载入口必须停用
for gone in ["MANIFEST_URLS", "606 MiB", "托管未定"]:
    ok(gone not in main and gone not in read("src/app/com/linuxdesk/SetupController.java"),
       f"旧托管入口文案已停用「{gone}」")
ok(not os.path.exists(os.path.join(ROOT, "assets/rootfs-manifest-placeholder.json")),
   "占位 manifest 资源已删除")
# v1.6：内置 Mozilla CA 束随包（assets/cacert.pem，113 张根证书）
_ca = os.path.join(ROOT, "assets/cacert.pem")
ok(os.path.isfile(_ca) and open(_ca, encoding="utf-8", errors="ignore").read().count(
    "BEGIN CERTIFICATE") >= 100, "内置 CA 证书束 assets/cacert.pem 证书张数>=100")



# v1.2 启动闪退修复：启动防御 / 延迟加载 / 崩溃日志 / 错误页
ok('android:name="com.linuxdesk.LinuxDeskApp"' in manifest, "自有 Application LinuxDeskApp")
ok('CrashActivity' in manifest and ':crash' in manifest, "中文错误页独立进程")
ok('androidx.startup.InitializationProvider' not in manifest, "首屏不依赖 androidx.startup provider")
ok('CoreComponentFactory' not in manifest, "首屏不依赖 CoreComponentFactory")
ok('foregroundServiceType="specialUse"' in manifest, "前台服务类型 specialUse 已声明")
for fp, words in [
    ("src/app/com/linuxdesk/LinuxDeskApp.java", ["attachBaseContext", "CrashGuard.install", "super.onCreate"]),
    ("src/app/com/linuxdesk/CrashGuard.java", ["setDefaultUncaughtExceptionHandler", "CrashLog.FILE_NAME",
        "DIRECTORY_DOWNLOADS", "CrashLog.DOWNLOAD_DIR_NAME", "CrashActivity", "getExternalFilesDir"]),
    ("src/app/com/linuxdesk/CrashActivity.java", ["复制日志", "重新打开 Linux桌面", "ERROR_COPY_LOG", "ERROR_RETRY"]),
    ("src/core/com/linuxdesk/core/CrashLog.java", ["shouldLaunchErrorPage", ":crash", "原生组件加载失败"]),
    ("src/app/com/linuxdesk/MainActivity.java", ["showStartupError", "复制日志", "ERROR_COPY_LOG",
        "renderInternal", "startAudioQuietly", "libpty.so"]),
    ("src/app/com/linuxdesk/DesktopView.java", ["libXlorie.so 加载失败", "CrashGuard.record"]),
    ("src/app/com/linuxdesk/XServerService.java", ["libXlorie.so", "CrashGuard.record"]),
    ("src/app/com/linuxdesk/KeepAliveService.java", ["FOREGROUND_SERVICE_TYPE_SPECIAL_USE", "CrashGuard.record"]),
    ("src/app/com/linuxdesk/UpdateJobService.java", ["scheduleInternal", "CrashGuard.record"]),
    ("src/app/com/linuxdesk/PtyNative.java", ["loadError", "延迟加载"]),
]:
    text = read(fp)
    for w in words:
        ok(w in text, f"{os.path.basename(fp)} 含「{w}」")
# 首屏不许加载 native：Application/MainActivity 无 loadLibrary，lorie 静态加载只在桌面类
for fp in ["src/app/com/linuxdesk/LinuxDeskApp.java", "src/app/com/linuxdesk/MainActivity.java",
           "src/lorie/com/termux/x11/LorieApp.java"]:
    ok("loadLibrary" not in read(fp), f"启动路径无 loadLibrary {fp}")
ok('System.loadLibrary("Xlorie")' in read("src/lorie/com/termux/x11/LorieView.java"),
   "Xlorie 仅桌面视图类静态加载（延迟）")

# v2.0：主页已安装状态只查固定路径，占用后台统计；遍历统一 walkFileTree 防御
ops = read("src/core/com/linuxdesk/core/ContainerOps.java")
backup = read("src/core/com/linuxdesk/core/Backup.java")
ok("isConfigured" in ops and "etc/linuxdesk-configured" in ops,
   "已配置判定只查固定标记文件")
ok("walkFileTree" in ops and "visitFileFailed" in ops,
   "ContainerOps walkFileTree+visitFileFailed 防御")
ok("walkFileTree" in backup and "visitFileFailed" in backup,
   "Backup walkFileTree+visitFileFailed 防御")
ok("Files.walk(" not in ops and "Files.walk(" not in backup,
   "ContainerOps/Backup 无 Files.walk 迭代遍历")
home_block = main[main.index("private void renderHome()"):main.index("private String homeStatusText()")]
ok("Linux 系统已就绪" in home_block and "HOME_STATUS" in home_block,
   "主页已安装状态渲染在位")
ok("ContainerOps.dirSize(" not in home_block and "updateDirSizeAsync" in home_block
   and "后台统计中" in home_block,
   "主页渲染不同步遍历 rootfs，占用后台统计")
ok("updateDirSizeAsync" in main and "renderGeneration" in main,
   "占用后台统计带渲染代次保护")


# v2.1：启动环境统一，execEnv 先确保农场新鲜（覆盖安装后 native 目录变化防 libtalloc 失效）
nb = read("src/app/com/linuxdesk/NativeBridge.java")
exec_block = nb[nb.index("public Map<String, String> execEnv()"):]
ok("ensureSymlinkFarm" in exec_block[:200], "execEnv 统一先确保符号链接农场（终端/桌面/组装/诊断共用）")
ok(".native-dir" in nb and "libtalloc.so.2" in nb, "农场新鲜度戳+关键库可达判定")
ok("终端启动失败：原生组件库链接失败" in main, "终端链接失败中文提示")

# v2.2：桌面启动链（rootfs TMPDIR 推导字体/xkb、预检补装、诊断区、降档重试）
xs = read("src/app/com/linuxdesk/XServerService.java")
ok("xserverTmpDir" in xs and "xserver-status.txt" in read("src/app/com/linuxdesk/AppEnv.java"),
   "X server TMPDIR 落 rootfs + 状态落盘")
ok("ensureXkbFonts" in xs and "xkb-data" in read("src/app/com/linuxdesk/AppEnv.java"),
   "X server 预检补装 xkb/字体")
ok("DESK_DIAG" in main and "复制诊断" in main and "deskDiagText" in main,
   "桌面诊断区+一键复制")
ok("nextTier" in main and "自动降档" in main, "桌面起不来自动降档重试")
ok("rebindXServer" in read("src/app/com/linuxdesk/DesktopView.java"),
   "桌面视图断开自动重连 bind")

# v2.3：图形探针定档（turnip@Adreno 810 真机 Vulkan 初始化失败实证）
gp = read("src/core/com/linuxdesk/core/GraphicsProbe.java")
ok("vulkaninfo" in gp and "LINUXDESK_PROBE_OK" in gp and "logShowsGlFailure" in gp,
   "图形探针脚本+标记判定+GL 日志识别")
ae = read("src/app/com/linuxdesk/AppEnv.java")
ok("gpu-probe.txt" in ae and "runGuestProbe" in ae and "desktopTier" in ae
   and "clearGpuProbeMemory" in ae, "探针记忆落盘+guest 探针执行+改档清记忆")
ok("runGuestProbe" in main and "logShowsGlFailure" in main and "killGuestDesktop" in main,
   "桌面启动先探针+看门狗认 GL 日志+重启真杀旧进程")
ok("图形探针" in main and "未连接原因推断" in main, "诊断区探针行+30 秒未连接中文原因")
ok("use_compositing" in read("src/core/com/linuxdesk/core/GuestScripts.java"),
   "llvmpipe 关 XFCE 合成器")
ok("connectRetries" in read("src/app/com/linuxdesk/DesktopView.java"),
   "桌面视图连接重试上限后重绑")

# v2.4：桌面视图连接链（LorieView 分离销毁 native 上下文 + onBind 返回 null 双坑）
lv = read("src/lorie/com/termux/x11/LorieView.java")
ok("mNativeContext == 0" in lv and "nativeInit()" in lv,
   "LorieView 重挂窗口重建 native 上下文")
xs = read("src/app/com/linuxdesk/XServerService.java")
ok("private final CmdEntryPoint entry = new CmdEntryPoint()" in xs,
   "XServerService entry 急切创建 onBind 永不返回 null")
dv = read("src/app/com/linuxdesk/DesktopView.java")
ok("connectionDiag" in dv and "onServiceConnected 回调" in dv and "linkToDeath" in dv,
   "桌面视图连接状态机中文诊断+binder 死亡监听")
ok("connectionDiag" in main, "诊断区带视图连接链行")
ok("killGuestDesktopProcesses" in read("src/app/com/linuxdesk/AppEnv.java")
   and "isGuestDesktopCmdline" in read("src/core/com/linuxdesk/core/X11Bridge.java"),
   "重启杀净 guest 桌面进程防双开")

# v2.5：稳定性加固 + 横屏 + 附加键栏可隐藏 + stalled 自愈 + 全屏退出
stab = read("src/core/com/linuxdesk/core/Stability.java")
for w in ["Watchdog", "GIVE_UP", "lockDecision", "shouldRotate", "memoryPressure",
          "effectiveScalePercent", "classifyGuestWarnings", "stabilityReport",
          "stallDecision", "magicOsGuide"]:
    ok(w in stab, f"Stability 含 {w}")
cg = read("src/app/com/linuxdesk/CrashGuard.java")
for w in ["recordEvent", "readHistory", "checkPreviousExits", "getHistoricalProcessExitReasons"]:
    ok(w in cg, f"CrashGuard 崩溃必留痕 {w}")
ca = read("src/app/com/linuxdesk/CrashActivity.java")
ok("关闭（看完再关）" in ca and "onBackPressed" in ca, "崩溃页持久显示只能手动关")
ok("HOME_CRASH_COPY" in main and "复制崩溃记录" in main, "主页崩溃记录一键复制")
ok("guestWatchdog" in main and "xWatchdog" in main and "看门狗" in main, "guest/X 看门狗自愈计数诊断")
ok("一键稳定性自检" in main and "DOCTOR_STABILITY" in main and "runStabilityCheck" in main,
   "诊断页一键稳定性自检")
gs = read("src/core/com/linuxdesk/core/GuestScripts.java")
for w in ["flock -n 9", ".ICE-unix", "pm-is-supported", "DBUS_SYSTEM_BUS_ADDRESS",
          "linuxdesk-desktop.exit", "stability-v4"]:
    ok(w in gs, f"guest 脚本 v4 含 {w}")
ok("stability-v4" in read("src/core/com/linuxdesk/core/SetupPipeline.java"), "FIXES 13 稳定性迁移")
ok("cooldownExpired" in read("src/core/com/linuxdesk/core/AudioSupervisor.java"), "音频冷却自愈")
ok("heartbeat" in read("src/app/com/linuxdesk/XServerService.java"), "X server 心跳落盘")
dv = read("src/app/com/linuxdesk/DesktopView.java")
ok("pingBinder" in dv and "scheduleRebind" in dv, "视图 stalled 检测+自动重绑")
# 横屏
ok("applyDesktopOrientation" in main and "SCREEN_ORIENTATION_SENSOR_LANDSCAPE" in main,
   "桌面页横屏锁定")
ok("onConfigurationChanged" in main and "onOrientationChanged" in dv, "旋转不丢连接重同步")
ok("SET_ORIENTATION" in main and "锁定横屏" in main, "设置页方向锁定")
ok("forceOrientation" in read("src/app/com/linuxdesk/AppEnv.java"), "全屏方向偏好同步")
ok("adjustResolution" in read("src/app/com/linuxdesk/AppEnv.java"), "横竖屏分辨率自动换宽高")
ok("DESK_ROTATE" in main, "桌面页一键横竖屏按钮")
# 附加键栏可隐藏
lorie_main = read("src/lorie/com/termux/x11/MainActivity.java")
ok("initExtraKeysHandle" in lorie_main and "收起键栏" in lorie_main, "全屏键栏小把手收起/展开")
ok("SET_EXTRA_KEYS" in main and "附加键栏默认" in main, "设置页键栏默认显隐")
ok("syncExtraKeysDefault" in read("src/app/com/linuxdesk/AppEnv.java"), "键栏默认同步 lorie")
# stalled 自愈 + 中文提示
ok("stallDecision" in lorie_main and "X server 卡死" in lorie_main, "全屏 stalled 分级自愈+留痕")
strings_lorie = read("app/res-lorie/values/strings.xml")
ok("X server stalled" not in strings_lorie and "正在自动恢复" in strings_lorie,
   "stalled 英文 toast 换中文提示")
# 全屏退出
ok("initExitFullscreenButton" in lorie_main and "退出全屏" in lorie_main, "全屏悬浮退出按钮")
ok("back key always exits" in lorie_main, "全屏返回键必达退出")

print(f"check_ui: 通过 {passed}，失败 {failed}")
sys.exit(1 if failed else 0)
