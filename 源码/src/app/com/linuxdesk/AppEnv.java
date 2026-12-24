package com.linuxdesk;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.*;
import android.view.Display;
import com.linuxdesk.core.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** app 环境：目录布局、设置、proot 配置拼装、guest 配置/FIXES 执行、设备信息。 */
public final class AppEnv {
    public final Context ctx;
    public final NativeBridge nativeBridge;
    public Settings settings;

    public AppEnv(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.nativeBridge = new NativeBridge(ctx);
        this.settings = Settings.load(settingsFile());
    }
    public File baseDir() { return ctx.getFilesDir(); }
    public File settingsFile() { return new File(baseDir(), "settings.txt"); }
    public void saveSettings() {
        try { settings.save(settingsFile()); } catch (IOException ignored) {}
    }
    public String container() { return settings.activeContainer; }
    public File rootfs() { return ContainerOps.rootfsDir(baseDir(), container()); }
    public File containerDir() { return ContainerOps.containerDir(baseDir(), container()); }
    public File downloadDir() { File f = new File(baseDir(), "downloads"); f.mkdirs(); return f; }
    public File tmpDir() {
        File f = new File(baseDir(), "tmp"); f.mkdirs();
        new File(f, "shm").mkdirs(); // /dev/shm bind 源（v1.9）
        return f;
    }
    public File fakeProcDir() { return new File(baseDir(), "fakeproc"); }
    /** X socket 在 rootfs/tmp/.X11-unix（与 X server TMPDIR 同根，见 X11Bridge 说明）。 */
    public File x11SocketDir() { return new File(X11Bridge.hostSocketDirForRootfs(rootfs().getAbsolutePath())); }
    public File xserverTmpDir() { File f = new File(X11Bridge.xserverTmpDir(rootfs().getAbsolutePath())); f.mkdirs(); return f; }
    public File xserverStatusFile() { return new File(baseDir(), "xserver-status.txt"); }
    /**
     * 杀净 guest 桌面进程（v2.4）：扫 /proc 按 X11Bridge 判定 SIGTERM，
     * 等 1.5 秒未退 SIGKILL。只杀同 UID 进程，跳过自身。
     * 返回杀掉的进程数。重启/新起桌面之前调用，防双开叠加。
     */
    /** guest 桌面相关进程 pid 清单（扫 /proc 按命令行判定，跳过自身）。 */
    public List<Integer> guestDesktopPids() {
        List<Integer> pids = new ArrayList<>();
        File[] entries = new File("/proc").listFiles();
        if (entries == null) return pids;
        int self = android.os.Process.myPid();
        for (File e : entries) {
            int pid;
            try { pid = Integer.parseInt(e.getName()); } catch (NumberFormatException ex) { continue; }
            if (pid == self) continue;
            try {
                String cmd = new String(Files.readAllBytes(new File(e, "cmdline").toPath()),
                    StandardCharsets.UTF_8);
                if (X11Bridge.isGuestDesktopCmdline(cmd)) pids.add(pid);
            } catch (Exception ignored) {}
        }
        return pids;
    }
    public int killGuestDesktopProcesses() {
        int killed = 0;
        List<Integer> pids = guestDesktopPids();
        for (int pid : pids) {
            try { android.system.Os.kill(pid, 15); killed++; } catch (Exception ignored) {}
        }
        if (!pids.isEmpty()) {
            try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
            for (int pid : pids) {
                if (new File("/proc/" + pid).exists()) {
                    try { android.system.Os.kill(pid, 9); } catch (Exception ignored) {}
                }
            }
        }
        return killed;
    }
    // ---- v2.5 稳定性：看门狗计数落盘 / 日志轮转 / ICE 预建 / 内存 ----
    public File watchdogFile(String name) { return new File(baseDir(), "watchdog-" + name + ".txt"); }
    public Stability.Watchdog loadWatchdog(String name) {
        try {
            File f = watchdogFile(name);
            if (f.isFile()) return Stability.Watchdog.parse(
                new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
        return new Stability.Watchdog();
    }
    public void saveWatchdog(String name, Stability.Watchdog w) {
        try { Files.write(watchdogFile(name).toPath(), w.serialize().getBytes(StandardCharsets.UTF_8)); }
        catch (Exception ignored) {}
    }
    /** guest 桌面日志轮转（宿主侧，启动桌面之前；脚本内也轮转，双保险）。 */
    public void rotateGuestLogIfNeeded() {
        try {
            File log = new File(tmpDir(), X11Bridge.GUEST_DESKTOP_LOG);
            if (!log.isFile() || !Stability.shouldRotate(log.length())) return;
            File one = new File(tmpDir(), X11Bridge.GUEST_DESKTOP_LOG + ".1");
            File two = new File(tmpDir(), X11Bridge.GUEST_DESKTOP_LOG + ".2");
            if (two.exists()) two.delete();
            if (one.exists()) one.renameTo(two);
            log.renameTo(one);
        } catch (Exception ignored) {}
    }
    /** 预建 guest /tmp/.ICE-unix（宿主 tmp 绑 guest /tmp），1777 权限消属主警告。 */
    public void ensureIceUnixDir() {
        try {
            File ice = new File(tmpDir(), ".ICE-unix");
            ice.mkdirs();
            android.system.Os.chmod(ice.getAbsolutePath(), 01777);
        } catch (Exception ignored) {}
    }
    public long memAvailKb() {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            if (am != null) { am.getMemoryInfo(mi); return mi.availMem / 1024; }
        } catch (Exception ignored) {}
        return -1;
    }
    public boolean systemLowMemory() {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            if (am != null) { am.getMemoryInfo(mi); return mi.lowMemory; }
        } catch (Exception ignored) {}
        return false;
    }
    /**
     * 同步 lorie 偏好（全屏桌面与内嵌视图共用）：方向锁定、分辨率缩放、
     * 横竖屏自动换宽高（adjustResolution）。键栏默认显隐单独同步，
     * 不覆盖用户在全屏里手动收起/展开的状态。
     */
    public void syncLoriePrefs(int effectiveScalePercent) {
        try {
            android.content.SharedPreferences prefs =
                android.preference.PreferenceManager.getDefaultSharedPreferences(ctx);
            prefs.edit()
                .putString("forceOrientation", settings.orientationMode)
                .putBoolean("adjustResolution", true)
                .putString("displayResolutionMode", effectiveScalePercent >= 100 ? "native" : "scaled")
                .putInt("displayScale", Stability.lorieDisplayScale(effectiveScalePercent))
                .putBoolean("showAdditionalKbd", true)
                .apply();
        } catch (Exception ignored) {}
    }
    /** 设置页改键栏默认时同步到 lorie（下次进全屏桌面按默认显隐）。 */
    public void syncExtraKeysDefault() {
        try {
            android.preference.PreferenceManager.getDefaultSharedPreferences(ctx).edit()
                .putBoolean("showAdditionalKbd", true)
                .putBoolean("additionalKbdVisible", settings.extraKeysVisible)
                .apply();
        } catch (Exception ignored) {}
    }
    /** X server 必需的 guest 数据是否齐（xkb 键盘数据 + X11 基础字体）。 */
    public boolean xkbPresent() { return new File(rootfs(), "usr/share/X11/xkb").isDirectory(); }
    public boolean xfontsPresent() { return new File(rootfs(), "usr/share/fonts/X11/misc").isDirectory(); }
    public SetupPipeline pipeline() {
        return SetupPipeline.load(ContainerOps.stateFile(baseDir(), container()), container());
    }
    public void savePipeline(SetupPipeline p) {
        try { p.save(ContainerOps.stateFile(baseDir(), container())); } catch (IOException ignored) {}
    }
    public boolean rootfsReady() {
        if (!ContainerOps.isInstalled(baseDir(), container())) return false;
        // 组装中途 bash 已存在但未配置完不算就绪；手动导入/旧版靠 pipeline READY 认定
        return ContainerOps.isConfigured(baseDir(), container()) || pipeline().isReady();
    }
    /** 首启组装工作目录（索引/最小系统包缓存，装完保留索引、清包缓存由组装器决定）。 */
    public File assemblyDir() { File f = new File(containerDir(), "assembly"); f.mkdirs(); return f; }
    public File assemblyStateFile() { return new File(containerDir(), "assembly.state"); }

    // ---- 图形档位 ----
    public boolean kgslExists() { return new File("/dev/kgsl-3d0").exists(); }
    public int vulkanVersion() {
        // PackageManager 系统特性声明的 Vulkan 版本
        try {
            android.content.pm.FeatureInfo[] feats = ctx.getPackageManager().getSystemAvailableFeatures();
            for (android.content.pm.FeatureInfo f : feats)
                if ("android.hardware.vulkan.version".equals(f.name)) return f.version;
        } catch (Exception ignored) {}
        return 0;
    }
    public GraphicsTier.Tier tier() {
        return GraphicsTier.select(kgslExists(), vulkanVersion(), 3, settings.gpuMode);
    }

    // ---- 图形探针记忆（v2.3）：本机哪档通、默认用哪档，落盘不靠猜 ----
    public File gpuProbeFile() { return new File(baseDir(), "gpu-probe.txt"); }
    public GraphicsProbe.Memory gpuProbeMemory() {
        try {
            if (gpuProbeFile().isFile())
                return GraphicsProbe.parseMemory(new String(
                    Files.readAllBytes(gpuProbeFile().toPath()), StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
        return new GraphicsProbe.Memory();
    }
    public void saveGpuProbeMemory(Map<GraphicsTier.Tier, Boolean> probed, GraphicsTier.Tier chosen) {
        try {
            Files.write(gpuProbeFile().toPath(), GraphicsProbe.serialize(
                probed, chosen, System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }
    /** 设置页改档位时清记忆，下次进桌面从选定档重新探。 */
    public void clearGpuProbeMemory() {
        try { Files.deleteIfExists(gpuProbeFile().toPath()); } catch (Exception ignored) {}
    }
    /**
     * 桌面实际起步档：手动指定优先（用户改回说了算）；自动模式用探针记忆里
     * 能通的档（只降不升，记忆档高于自动选档时以自动选档为准）。
     */
    public GraphicsTier.Tier desktopTier() {
        GraphicsTier.Tier selected = tier();
        if (GraphicsTier.fromId(settings.gpuMode) != null) return selected;
        GraphicsTier.Tier chosen = gpuProbeMemory().chosen;
        if (chosen == null) return selected;
        // 记忆只作降档：chosen 在降档链上位于 selected 之后才采用
        GraphicsTier.Tier t = selected;
        while (t != null) {
            if (t == chosen) return chosen;
            t = GraphicsTier.nextTier(t);
        }
        return selected;
    }
    /** 探针定档后同步 guest 图形配置（终端 GL 与桌面同档），双写同内容。 */
    public void applyProbedTier(GraphicsTier.Tier t) {
        try {
            if (rootfs().isDirectory()) {
                String cfg = GraphicsTier.guestConfigFile(t, "/tmp/.virgl_test");
                writeGuest(rootfs(), "etc/linuxdesk/graphics.env", cfg, false);
                writeGuest(rootfs(), "etc/linuxdesk/graphics.conf", cfg, false);
            }
        } catch (Exception ignored) {}
    }
    /**
     * guest 内跑单档探针（后台线程调用）：该档 env 注入，输出封顶回收，
     * 45 秒超时杀进程。返回中文结论，细节进 reason。
     */
    public GraphicsProbe.Result runGuestProbe(GraphicsTier.Tier t) {
        if (t == GraphicsTier.Tier.VIRGL) startVirglFor(t);
        try {
            java.lang.Process p = nativeBridge.process(
                prootArgvTier(t, ProotCommand.oneShot(GraphicsProbe.probeScript(t)))).start();
            StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(
                        p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        synchronized (out) {
                            out.append(line).append('\n');
                            if (out.length() > 8000) out.delete(0, out.length() - 8000);
                        }
                    }
                } catch (Exception ignored) {}
            }, "gpu-probe-reader");
            reader.setDaemon(true);
            reader.start();
            boolean done = p.waitFor(45, java.util.concurrent.TimeUnit.SECONDS);
            if (!done) p.destroyForcibly();
            reader.join(2000);
            String text;
            synchronized (out) { text = out.toString(); }
            return GraphicsProbe.parse(t, text);
        } catch (Exception e) {
            return new GraphicsProbe.Result(t, t == GraphicsTier.Tier.LLVPIPE,
                GraphicsTier.id(t) + " 探针执行失败：" + e.getMessage());
        }
    }

    public ProotCommand.Config prootConfig() {
        ProotCommand.Config c = new ProotCommand.Config();
        c.prootPath = nativeBridge.execPath(NativeBridge.PROOT);
        c.rootfsPath = rootfs().getAbsolutePath();
        c.fakeProcDir = fakeProcDir().getAbsolutePath();
        c.tmpDir = tmpDir().getAbsolutePath();
        c.mountSdcard = settings.sdcardMount;
        c.sdcardPath = Environment.getExternalStorageDirectory().getAbsolutePath();
        File pub = ContainerOps.publicDir(baseDir()); pub.mkdirs();
        c.publicDir = pub.getAbsolutePath();
        File x11 = x11SocketDir(); x11.mkdirs();
        c.x11SocketDir = x11.getAbsolutePath();
        File virgl = new File(tmpDir(), ".virgl_test");
        if (virgl.exists()) c.virglSocket = virgl.getAbsolutePath();
        c.resolvConf = new File(baseDir(), "resolv.conf").getAbsolutePath();
        c.tier = tier();
        if (kgslExists()) c.extraBinds.add(new String[]{"/dev/kgsl-3d0", "/dev/kgsl-3d0"});
        c.display = X11Bridge.display();
        c.pulseServer = "127.0.0.1:" + AudioSupervisor.PULSE_PORT;
        return c;
    }
    public List<String> prootArgv(List<String> guestCommand) {
        return ProotCommand.build(prootConfig(), guestCommand);
    }
    /** 指定图形档位启动（桌面降档重试用，不改用户设置）。 */
    public List<String> prootArgvTier(GraphicsTier.Tier tier, List<String> guestCommand) {
        ProotCommand.Config c = prootConfig();
        c.tier = tier;
        c.extraEnv.put("LINUXDESK_GPU_TIER", GraphicsTier.id(tier));
        return ProotCommand.build(c, guestCommand);
    }
    /**
     * 补装 X server 必需包（xkb-data/xfonts-base），已齐直接返回 true。
     * 后台线程调用；apt 输出尾部进返回值日志。失败不抛，桌面诊断区可见。
     */
    public String ensureXkbFonts() {
        if (xkbPresent() && xfontsPresent()) return "xkb 与 X11 字体已齐";
        if (!rootfsReady()) return "系统未就绪，跳过补装";
        try {
            java.lang.Process p = nativeBridge.process(prootArgvAsRoot(ProotCommand.oneShot(
                "apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y xkb-data xfonts-base"))).start();
            StringBuilder tail = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    tail.append(line).append('\n');
                    if (tail.length() > 4000) tail.delete(0, tail.length() - 4000);
                }
            }
            boolean done = p.waitFor(10, java.util.concurrent.TimeUnit.MINUTES);
            if (!done) { p.destroyForcibly(); return "补装超时（10 分钟）\n" + tail; }
            return (xkbPresent() && xfontsPresent() ? "补装完成" : "补装后仍缺 xkb/字体，退出码 " + p.exitValue())
                + "\n" + tail;
        } catch (Exception e) {
            return "补装失败：" + e.getMessage();
        }
    }
    /** 组装/维护用假 root 配置（dpkg/apt/useradd 需要）。 */
    public ProotCommand.Config prootConfigAsRoot() {
        ProotCommand.Config c = prootConfig();
        c.asRoot = true;
        return c;
    }
    public List<String> prootArgvAsRoot(List<String> guestCommand) {
        return ProotCommand.build(prootConfigAsRoot(), guestCommand);
    }

    // ---- guest 配置与 FIXES ----
    public void ensureFakeProc() throws IOException {
        Map<String, String> contents = ProotCommand.fakeProcContents(
            Runtime.getRuntime().availableProcessors(), memTotalKb(), SystemClock.elapsedRealtime() / 1000);
        for (Map.Entry<String, String> e : contents.entrySet()) {
            File f = new File(fakeProcDir(), e.getKey());
            f.getParentFile().mkdirs();
            Files.write(f.toPath(), e.getValue().getBytes(StandardCharsets.UTF_8));
        }
        Files.write(new File(baseDir(), "resolv.conf").toPath(),
            GuestScripts.resolvConf().getBytes(StandardCharsets.UTF_8));
    }
    /** 执行待跑 FIXES（写 guest 文件），返回中文日志行。rootfs 未就位时只跑宿主侧项。 */
    public List<String> runFixes() {
        List<String> log = new ArrayList<>();
        SetupPipeline p = pipeline();
        for (SetupPipeline.Fix fix : p.pendingFixes()) {
            try {
                applyFix(fix.id);
                p.markFixApplied(fix.version);
                log.add("修复已应用：" + fix.chineseDesc);
            } catch (Exception e) {
                log.add("修复失败（" + fix.chineseDesc + "）：" + e.getMessage());
                break; // 按序，下次启动重试
            }
        }
        savePipeline(p);
        return log;
    }
    private void applyFix(String id) throws IOException {
        File root = rootfs();
        switch (id) {
            case "resolv-conf":
                ensureFakeProc();
                if (root.isDirectory()) writeGuest(root, "etc/resolv.conf", GuestScripts.resolvConf(), false);
                break;
            case "apt-cn-source":
                if (root.isDirectory()) writeGuest(root, "etc/apt/sources.list",
                    AptSources.sourcesList(settings.aptSource), false);
                break;
            case "graphics-env":
            case "graphics-conf":
                // 两份同内容：.env 供 app 桌面脚本 source，.conf 供 rootfs start-desktop 读
                if (root.isDirectory()) {
                    String cfg = GraphicsTier.guestConfigFile(tier(), "/tmp/.virgl_test");
                    writeGuest(root, "etc/linuxdesk/graphics.env", cfg, false);
                    writeGuest(root, "etc/linuxdesk/graphics.conf", cfg, false);
                }
                break;
            case "desktop-script":
                if (root.isDirectory()) writeGuest(root, "usr/local/bin/linuxdesk-desktop",
                    GuestScripts.desktopScript(), true);
                break;
            case "firefox-nosandbox":
                if (root.isDirectory()) writeGuest(root, "home/user/.mozilla/firefox/linuxdesk.default/user.js",
                    GuestScripts.firefoxPrefs(), false);
                break;
            case "sudo-nopasswd":
                if (root.isDirectory()) writeGuest(root, "etc/sudoers.d/linuxdesk",
                    GuestScripts.sudoers("user"), false);
                break;
            case "clipboard-dir":
                new File(root, "home/user/" + ClipboardBridge.DIR_NAME).mkdirs();
                break;
            case "runtime-dir":
                new File(tmpDir(), "runtime-user").mkdirs();
                break;
            case "desktop-script-v2":
            case "desktop-script-v3":
                if (root.isDirectory()) writeGuest(root, "usr/local/bin/linuxdesk-desktop",
                    GuestScripts.desktopScript(), true);
                break;
            case "stability-v4":
                // v2.5 迁移：已装系统自动应用，系统不重装、图形定档保留
                if (!root.isDirectory()) throw new IOException("系统未就绪，下次启动再应用稳定性加固");
                writeGuest(root, "usr/local/bin/linuxdesk-desktop",
                    GuestScripts.desktopScript(), true);
                File pm = new File(root, "usr/bin/pm-is-supported");
                if (!pm.exists())
                    writeGuest(root, "usr/bin/pm-is-supported", GuestScripts.pmIsSupportedStub(), true);
                ensureIceUnixDir();
                rotateGuestLogIfNeeded();
                break;
            case "xkb-fonts":
                if (!rootfsReady()) throw new IOException("系统未就绪，下次启动再补装 xkb/字体");
                String r = ensureXkbFonts();
                if (!xkbPresent() || !xfontsPresent()) throw new IOException(r);
                break;
            default: break;
        }
    }
    public void writeGuest(File root, String rel, String content, boolean executable) throws IOException {
        File f = new File(root, rel);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), content.getBytes(StandardCharsets.UTF_8));
        if (executable) f.setExecutable(true, false);
    }
    /** 首启 CONFIGURE：全部 FIXES + 容器配置落盘。 */
    public List<String> configureGuest() throws IOException {
        ensureFakeProc();
        ContainerConfig cfg = ContainerConfig.defaultDebian();
        cfg.name = container();
        cfg.rootfs = "containers/" + container() + "/rootfs";
        if (!ContainerOps.configFile(baseDir(), container()).isFile())
            ContainerOps.saveConfig(baseDir(), cfg);
        return runFixes();
    }

    private java.lang.Process virglProcess;
    /** virgl 档时拉起 virgl_test_server（ANGLE 后端，socket 在 tmp/.virgl_test）。 */
    public synchronized void startVirglIfNeeded() { startVirglFor(desktopTier()); }
    /** 指定档拉起 virgl 服务（探针降到 virgl 时桌面起步档还没定，也要先拉）。 */
    public synchronized void startVirglFor(GraphicsTier.Tier t) {
        if (t != GraphicsTier.Tier.VIRGL || !nativeBridge.virglPresent()) return;
        if (virglProcess != null && virglProcess.isAlive()) return;
        try {
            File socket = new File(tmpDir(), ".virgl_test");
            socket.delete();
            virglProcess = nativeBridge.process(Arrays.asList(
                nativeBridge.execPath(NativeBridge.VIRGL),
                "--use-egl-surfaceless", "--use-gles",
                "--socket-path=" + socket.getAbsolutePath())).start();
        } catch (IOException ignored) {}
    }

    // ---- 设备信息 ----
    public long memTotalKb() {
        try {
            String meminfo = new String(Files.readAllBytes(new File("/proc/meminfo").toPath()), StandardCharsets.UTF_8);
            return DeviceProbe.parseMemTotalKb(meminfo);
        } catch (Exception e) {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            if (am != null) { am.getMemoryInfo(mi); return mi.totalMem / 1024; }
            return -1;
        }
    }
    public long freeBytes() {
        StatFs fs = new StatFs(baseDir().getAbsolutePath());
        return fs.getAvailableBytes();
    }
    public String abi() {
        return Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "";
    }
    public int cpuCount() { return Runtime.getRuntime().availableProcessors(); }
    public boolean batteryWhitelisted() {
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
    }
    public boolean sdcardGranted() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return ctx.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
            == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
    /** phantom 实测：并发拉起 sleep 子进程数存活（上限 80，测完全杀）。后台线程调用。 */
    public int[] phantomProbe() {
        int attempted = 80;
        List<java.lang.Process> procs = new ArrayList<>();
        try {
            for (int i = 0; i < attempted; i++) {
                try { procs.add(new ProcessBuilder("/system/bin/sleep", "20").start()); }
                catch (IOException e) { break; }
            }
            Thread.sleep(600);
            int alive = 0;
            for (java.lang.Process p : procs) if (p.isAlive()) alive++;
            return new int[]{alive, attempted};
        } catch (InterruptedException e) {
            return new int[]{-1, attempted};
        } finally {
            for (java.lang.Process p : procs) p.destroyForcibly();
        }
    }
}
