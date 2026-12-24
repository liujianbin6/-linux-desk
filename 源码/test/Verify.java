import com.linuxdesk.core.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** core 层离线验证：全覆盖断言，任一失败退出码 1。 */
public class Verify {
    static int passed = 0, failed = 0;
    static void ok(boolean cond, String name) {
        if (cond) { passed++; }
        else { failed++; System.out.println("FAIL: " + name); }
    }
    static void eq(Object a, Object b, String name) {
        ok(Objects.equals(a, b), name + " (期望 " + b + "，实际 " + a + ")");
    }

    public static void main(String[] args) throws Exception {
        File tmp = Files.createTempDirectory("linuxdesk-verify").toFile();
        testThemesSettingsNav();
        testShaJsonManifest();
        testDownloadPlan();
        testSafeExtract(tmp);
        testProotGraphics();
        testContainerConfig();
        testSetupPipeline();
        testDeviceProbeDoctor();
        testTerminal();
        testBackupClipboard(tmp);
        testAudioUpdateX11();
        testGuestScriptsDesktopEntry(tmp);
        testMirrorAssembly(tmp);
        testCrashLog();
        testAptLockGate();
        testArchiveStreams(tmp);
        testAndroidApiAudit();
        testWalkDefense(tmp);
        testStability();
        System.out.println("Verify: 通过 " + passed + "，失败 " + failed);
        if (failed > 0) System.exit(1);
    }

    static void testThemesSettingsNav() {
        eq(Themes.ALL.length, 6, "主题 6 套");
        String[] names = {"玻璃蓝紫", "暗夜黑", "浅色清新", "暖橙落日", "墨绿", "樱粉"};
        for (int i = 0; i < 6; i++) eq(Themes.ALL[i].name, names[i], "主题名 " + i);
        eq(Themes.byId("sakura").name, "樱粉", "按 id 取主题");
        eq(Themes.byId("不存在").id, "glass_blue_purple", "未知主题回退");
        Settings s = new Settings();
        s.themeId = "midnight"; s.gpuMode = "virgl"; s.resolutionScale = 75;
        Settings back = Settings.parse(s.serialize());
        eq(back.themeId, "midnight", "设置往返 theme");
        eq(back.gpuMode, "virgl", "设置往返 gpu");
        eq(back.resolutionScale, 75, "设置往返分辨率");
        Settings bad = Settings.parse("gpuMode=hack\nresolutionScale=999\nthemeId=nope\n");
        eq(bad.gpuMode, "auto", "非法 gpu 回退");
        eq(bad.resolutionScale, 100, "分辨率钳制");
        NavStack nav = new NavStack("home");
        nav.push("settings"); nav.push("doctor");
        eq(nav.current(), "doctor", "导航当前页");
        ok(nav.back() && nav.current().equals("settings"), "返回逐级退 1");
        ok(nav.back() && nav.current().equals("home"), "返回逐级退 2");
        ok(!nav.back(), "栈底返回退出");
    }

    static void testShaJsonManifest() throws Exception {
        eq(Sha256.ofString("abc"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", "sha256 已知向量");
        Object v = Json.parse("{\"a\":[1,2.5,\"三\",true,null],\"b\":{\"c\":\"x\\n y\"}}");
        ok(v instanceof Map, "json 对象");
        Map<String, Object> m = Json.parseObject("{\"name\":\"debian\",\"size\":123}");
        eq(Json.str(m, "name", ""), "debian", "json str");
        eq(Json.lng(m, "size", 0), 123L, "json lng");
        boolean threw = false;
        try { Json.parse("{bad"); } catch (Exception e) { threw = true; }
        ok(threw, "json 非法抛错");
        String sha = Sha256.ofString("rootfs");
        RootfsManifest mf = RootfsManifest.parse(
            "{\"name\":\"debian13-xfce\",\"version\":\"1.2.0\",\"file\":\"rootfs.tar.xz\",\"size\":524288000,"
            + "\"sha256\":\"" + sha + "\",\"urls\":[\"https://cdn.jsdelivr.net/gh/a/b@1/rootfs.tar.xz\","
            + "\"https://github.com/a/b/releases/download/1/rootfs.tar.xz\"],"
            + "\"components\":[{\"name\":\"proot\",\"version\":\"5.3\",\"sha256\":\"" + sha + "\"}]}");
        ok(mf.usable(), "清单可用");
        eq(mf.components.size(), 1, "清单组件");
        ok(mf.mirrors().size() >= 2, "清单线路");
        ok(!RootfsManifest.builtinPlaceholder().usable(), "占位清单不可用（不假装）");
        ok(RootfsManifest.parse("{\"file\":\"../evil\",\"urls\":[\"x\"],\"sha256\":\"" + sha + "\",\"size\":1}")
            .problems().size() > 0, "清单文件名穿越拦截");
    }

    static void testDownloadPlan() {
        List<DownloadPlan.Mirror> ms = DownloadPlan.mirrorsFor(
            "https://github.com/linuxdesk/linuxdesk/releases/download/v1/rootfs.tar.xz");
        eq(ms.size(), 6, "竞速线路 6 条");
        ok(ms.get(0).url.contains("cdn.jsdelivr.net"), "jsDelivr 主节点第一");
        ok(ms.get(1).url.contains("fastly.jsdelivr.net"), "jsDelivr 快速节点");
        ok(ms.get(2).url.contains("testingcf.jsdelivr.net"), "jsDelivr 备用节点");
        ok(ms.get(3).url.contains("gh-proxy"), "gh-proxy 线路");
        ok(ms.get(5).url.startsWith("https://github.com/"), "直连兜底最后");
        DownloadPlan.Race race = new DownloadPlan.Race(6);
        ok(!race.report(0, false), "竞速失败不胜出");
        ok(race.report(2, true), "竞速首个成功胜出");
        ok(!race.report(1, true), "竞速已有胜者");
        eq(race.winner(), 2, "竞速胜者");
        eq(DownloadPlan.decideResume(0, 100, 200, -1), DownloadPlan.Resume.FRESH, "续传全新");
        eq(DownloadPlan.decideResume(50, 100, 206, 50), DownloadPlan.Resume.APPEND, "续传追加");
        eq(DownloadPlan.decideResume(50, 100, 200, -1), DownloadPlan.Resume.RESTART, "续传不支持重下");
        eq(DownloadPlan.decideResume(100, 100, 416, -1), DownloadPlan.Resume.ALREADY_COMPLETE, "续传已完成");
        long[] cr = DownloadPlan.parseContentRange("bytes 50-99/100");
        ok(cr != null && cr[0] == 50 && cr[2] == 100, "Content-Range 解析");
        eq(new DownloadPlan.Progress(50, 200).percent(), 25, "进度百分比");
        ok(DownloadPlan.Progress.humanBytes(1536).contains("KB"), "字节人话");
        ok(new DownloadPlan.Progress(1 << 20, 2 << 20).describe(1 << 20).contains("50%"), "进度文案");
        DownloadPlan.SpeedMeter meter = new DownloadPlan.SpeedMeter();
        meter.sample(0, 0);
        ok(meter.sample(1000, 1 << 20) > 0, "速度估算");
    }

    static void writeTarEntry(OutputStream out, String name, byte[] data, char type, String link) throws IOException {
        byte[] h = new byte[512];
        put(h, 0, name); put(h, 100, "0000644\0"); put(h, 124, String.format("%011o\0", data.length));
        put(h, 136, "00000000000\0"); Arrays.fill(h, 148, 156, (byte) ' ');
        h[156] = (byte) type;
        if (link != null) put(h, 157, link);
        put(h, 257, "ustar\0");
        long sum = 0; for (byte b : h) sum += b & 0xFF;
        put(h, 148, String.format("%06o\0 ", sum));
        out.write(h); out.write(data);
        int pad = (512 - data.length % 512) % 512;
        out.write(new byte[pad]);
    }
    static void put(byte[] h, int off, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(b, 0, h, off, Math.min(b.length, 512 - off));
    }

    static void testSafeExtract(File tmp) throws Exception {
        eq(SafeExtract.safeRelative("a/b/c"), "a/b/c", "安全路径");
        eq(SafeExtract.safeRelative("../evil"), null, "穿越拒绝");
        eq(SafeExtract.safeRelative("/etc/passwd"), null, "绝对路径拒绝");
        eq(SafeExtract.safeRelative("a/../b"), "b", "内部 .. 规范化");
        eq(SafeExtract.safeSymlinkTarget("usr/bin/x", "../../../etc/passwd"), null, "链接穿越拒绝");
        ok(SafeExtract.safeSymlinkTarget("usr/bin/x", "/bin/bash").startsWith("../"), "绝对链接改相对");
        eq(SafeExtract.safeSymlinkTarget("a/b", "../c"), "../c", "相对链接保留");

        File archive = new File(tmp, "test.tar.gz");
        try (OutputStream out = new GZIPOutputStream(new FileOutputStream(archive))) {
            writeTarEntry(out, "bin/", new byte[0], '5', null);
            writeTarEntry(out, "bin/bash", "ELF-fake".getBytes(StandardCharsets.UTF_8), '0', null);
            writeTarEntry(out, "bin/sh", new byte[0], '2', "bash");
            writeTarEntry(out, "bin/hard", new byte[0], '1', "bin/bash");
            writeTarEntry(out, "../evil.txt", "evil".getBytes(StandardCharsets.UTF_8), '0', null);
            writeTarEntry(out, "etc/passwd-link", new byte[0], '2', "/etc/passwd");
            writeTarEntry(out, "dev/null", new byte[0], '3', null);
            out.write(new byte[1024]);
        }
        File dest = new File(tmp, "rootfs");
        SafeExtract.Report rep = SafeExtract.extractTarGz(archive, dest, null);
        ok(new File(dest, "bin/bash").isFile(), "解包普通文件");
        ok(Files.isSymbolicLink(new File(dest, "bin/sh").toPath()), "解包符号链接");
        eq(new String(Files.readAllBytes(new File(dest, "bin/hard").toPath()), StandardCharsets.UTF_8),
            "ELF-fake", "硬链接转复制");
        ok(!new File(tmp, "evil.txt").exists(), "穿越条目未落盘");
        eq(rep.rejected.size(), 1, "拒绝计数");
        eq(rep.skipped, 1, "特殊文件跳过计数");
        ok(rep.describe().contains("解出文件"), "解包报告中文");
    }

    static void testProotGraphics() {
        ProotCommand.Config c = new ProotCommand.Config();
        c.prootPath = "/data/app/lib/arm64/libproot.so";
        c.rootfsPath = "/data/files/containers/debian/rootfs";
        c.fakeProcDir = "/data/files/fakeproc";
        c.tmpDir = "/data/files/tmp";
        c.publicDir = "/data/files/public";
        c.x11SocketDir = "/data/files/x11/.X11-unix";
        c.tier = GraphicsTier.Tier.TURNIP;
        List<String> argv = ProotCommand.build(c, ProotCommand.shellCommand());
        String joined = String.join(" ", argv);
        ok(joined.contains("--link2symlink"), "proot link2symlink");
        ok(joined.contains("--kernel-release=6.6.0"), "proot kernel-release（Debian13 libc6 检查）");
        ok(joined.contains("--change-id=1000:1000"), "proot 普通用户");
        // asRoot 必须真假 root（v1.4 教训：不加 change-id 则 guest uid=app uid，dpkg 拒绝配置）
        ProotCommand.Config rc = new ProotCommand.Config();
        rc.prootPath = c.prootPath; rc.rootfsPath = c.rootfsPath; rc.asRoot = true;
        String rootJoined = String.join(" ",
            ProotCommand.build(rc, ProotCommand.oneShot("id")));
        ok(rootJoined.contains("--change-id=0:0"), "proot asRoot 假 root 0:0");
        ok(!rootJoined.contains("--change-id=1000"), "proot asRoot 不带普通用户 id");
        ok(rootJoined.contains("USER=root") && rootJoined.contains("-w /root"),
            "proot asRoot 环境与工作目录");
        ok(joined.contains("/sdcard:/android"), "proot sdcard bind");
        ok(joined.contains("fakeproc/loadavg:/proc/loadavg"), "proot 假 proc");
        ok(joined.contains("DISPLAY=:0"), "proot DISPLAY");
        ok(joined.contains("PULSE_SERVER=127.0.0.1:4713"), "proot PULSE_SERVER");
        ok(joined.contains("LANG=zh_CN.UTF-8"), "proot 中文 locale");
        ok(joined.contains("GALLIUM_DRIVER=zink"), "turnip 环境");
        ok(argv.get(argv.size() - 1).equals("-l"), "proot shell 命令");
        ok(ProotCommand.quote(Arrays.asList("a b", "c")).contains("'a b'"), "命令引用");
        Map<String, String> fake = ProotCommand.fakeProcContents(8, 12L * 1024 * 1024, 3600);
        ok(fake.get("cpuinfo").contains("processor"), "假 cpuinfo");
        ok(fake.get("meminfo").contains("MemTotal"), "假 meminfo");

        int vk13 = (1 << 22) | (3 << 12);
        eq(GraphicsTier.select(true, vk13, 3, "auto"), GraphicsTier.Tier.TURNIP, "Adreno 选 turnip");
        eq(GraphicsTier.select(false, vk13, 3, "auto"), GraphicsTier.Tier.VIRGL, "非 Adreno 选 virgl");
        eq(GraphicsTier.select(false, 0, 0, "auto"), GraphicsTier.Tier.LLVPIPE, "无 GPU 选 llvmpipe");
        eq(GraphicsTier.select(true, vk13, 3, "llvmpipe"), GraphicsTier.Tier.LLVPIPE, "手动切档优先");
        eq(GraphicsTier.vulkanVersionText(vk13), "1.3.0", "Vulkan 版本文案");
        ok(joined.contains("VK_ICD_FILENAMES=/usr/share/vulkan/icd.d/freedreno_icd.json"),
            "turnip freedreno ICD（无 .aarch64 后缀，与 rootfs 一致）");
        String virglCfg = GraphicsTier.guestConfigFile(GraphicsTier.Tier.VIRGL, "/tmp/.virgl_test");
        ok(virglCfg.contains("GRAPHICS=virgl"), "graphics.conf GRAPHICS= 供 rootfs start-desktop");
        ok(virglCfg.contains("export GALLIUM_DRIVER=virtio_gpu"), "virgl 驱动名 virtio_gpu（非 virpipe）");
        ok(virglCfg.contains("export VIRGL_SOCKET_PATH=/tmp/.virgl_test"), "virgl VIRGL_SOCKET_PATH");
        ok(virglCfg.contains("export LIBGL_DRI3_DISABLE=1"), "virgl 关 DRI3");
        String llvCfg = GraphicsTier.guestConfigFile(GraphicsTier.Tier.LLVPIPE, "/tmp/.virgl_test");
        ok(llvCfg.contains("GRAPHICS=llvmpipe") && llvCfg.contains("export GALLIUM_DRIVER=swrast")
            && llvCfg.contains("lvp_icd.json"), "llvmpipe swrast 配方");
        ok(GraphicsTier.guestConfigFile(GraphicsTier.Tier.TURNIP, "/tmp/.virgl_test")
            .contains("GRAPHICS=turnip"), "turnip GRAPHICS=");
        ok(java.util.Arrays.stream(SetupPipeline.FIXES).anyMatch(f -> f.id.equals("graphics-conf")),
            "FIXES 含 graphics-conf 双写迁移");
        RootfsManifest builtin = RootfsManifest.builtinPlaceholder();
        ok(builtin.file.equals("linuxdesk-debian13-arm64.tar.zst") && builtin.size == 635676670L
            && builtin.sha256.length() == 64 && !builtin.usable(),
            "内置清单实测值且托管未定不可自动下载");
    }

    static void testContainerConfig() {
        ContainerConfig c = ContainerConfig.defaultDebian();
        c.name = "debian"; c.title = "Debian 桌面";
        String yaml = c.serialize();
        ContainerConfig back = ContainerConfig.parse(yaml);
        eq(back.name, "debian", "容器配置往返 name");
        eq(back.title, "Debian 桌面", "容器配置往返 title");
        ok(back.hasFeature("desktop"), "容器配置 features");
        eq(back.options.get("gpu"), "auto", "容器配置 options");
        ok(back.quickCommands.size() >= 5, "一键装软件库");
        ok(back.problems().isEmpty(), "默认配置合法");
        ContainerConfig bad = ContainerConfig.parse("name: Bad Name!\nboot: relative\n");
        ok(bad.problems().size() >= 2, "非法配置检出");
        ok(QuickCommands.TERMINAL.length >= 10, "常用操作按钮数");
        boolean hasSsh = false;
        for (String[] q : QuickCommands.TERMINAL) if (q[2].contains("ssh")) hasSsh = true;
        ok(hasSsh, "常用操作含 ssh");
        ok(AptSources.sourcesList("cn").contains("mirrors.tuna.tsinghua.edu.cn"), "apt 境内源");
        ok(AptSources.sourcesList("official").contains("deb.debian.org"), "apt 官方源");
        ok(AptSources.sourcesList("cn").contains("trixie"), "apt trixie");
    }

    static void testSetupPipeline() {
        SetupPipeline p = new SetupPipeline();
        eq(p.next(), SetupPipeline.Stage.SELF_CHECK, "流水线起点");
        ok(!p.markDone(SetupPipeline.Stage.DOWNLOAD), "流水线不许跳步");
        ok(p.markDone(SetupPipeline.Stage.SELF_CHECK), "流水线自检完成");
        ok(p.markDone(SetupPipeline.Stage.SELF_CHECK), "流水线幂等");
        p.markDone(SetupPipeline.Stage.PHANTOM_GUIDE);
        p.markDone(SetupPipeline.Stage.DOWNLOAD);
        p.resetFrom(SetupPipeline.Stage.DOWNLOAD);
        eq(p.next(), SetupPipeline.Stage.DOWNLOAD, "流水线重置重下");
        SetupPipeline back = SetupPipeline.parse(p.serialize(), "debian");
        eq(back.next(), SetupPipeline.Stage.DOWNLOAD, "流水线持久化往返");
        SetupPipeline corrupt = SetupPipeline.parse("done.READY=1\n", "debian");
        eq(corrupt.next(), SetupPipeline.Stage.SELF_CHECK, "损坏状态截断修复");
        ok(p.pendingFixes().size() == SetupPipeline.FIXES.length, "FIXES 待跑全量");
        p.markFixApplied(3);
        ok(p.pendingFixes().stream().allMatch(f -> f.version > 3), "FIXES 只跑未应用");
        ok(SetupPipeline.Stage.DOWNLOAD.chinese.contains("下载"), "阶段中文名");
    }

    static void testDeviceProbeDoctor() {
        eq(DeviceProbe.parseMemTotalKb("MemTotal:       12288000 kB\nMemFree: 1 kB"), 12288000L, "meminfo 解析");
        eq(DeviceProbe.countCpus("processor : 0\nprocessor : 1\n"), 2, "cpu 计数");
        ok(DeviceProbe.isArm64("arm64-v8a"), "arm64 判定");
        eq(DeviceProbe.phantomVerdict(80, 80), DeviceProbe.PhantomVerdict.OK, "phantom 已解除");
        eq(DeviceProbe.phantomVerdict(32, 80), DeviceProbe.PhantomVerdict.LIMITED, "phantom 被限制");
        ok(DeviceProbe.phantomGuideSteps(35).toString().contains("开发者选项"), "phantom 引导 14+");
        ok(DeviceProbe.phantomGuideSteps(32).toString().contains("adb"), "phantom 引导 12-13");
        ok(DeviceProbe.storageEnough(20L << 30, 500L << 20), "存储够用判定");
        ok(!DeviceProbe.storageEnough(1L << 30, 500L << 20), "存储不够判定");
        Doctor.Inputs in = new Doctor.Inputs();
        in.abi = "arm64-v8a"; in.memTotalKb = 12L * 1024 * 1024; in.freeBytes = 100L << 30;
        in.aliveChildren = 80; in.attemptedChildren = 80;
        in.prootPresent = true; in.rootfsReady = true; in.rootfsVersion = "1.0.0";
        in.batteryWhitelisted = true; in.sdcardGranted = true;
        in.tier = GraphicsTier.Tier.TURNIP; in.kgsl = true;
        String report = Doctor.report(Doctor.run(in));
        ok(report.contains("诊断报告") && report.contains("汇总"), "doctor 报告");
        ok(report.contains("turnip"), "doctor 图形档位");
    }

    static void testTerminal() {
        TerminalScreen s = new TerminalScreen(20, 5);
        s.feed("hello\r\nworld");
        ok(s.dumpText().contains("hello") && s.dumpText().contains("world"), "终端基本输出");
        s.feed("\u001B[2J\u001B[H清屏后");
        ok(s.dumpText().contains("清屏后") && !s.dumpText().contains("hello"), "终端清屏");
        TerminalScreen s2 = new TerminalScreen(10, 3);
        s2.feed("\u001B[31m红\u001B[0m白");
        eq(s2.cellAt(0, 0).fg, 1, "SGR 红色");
        eq(s2.cellAt(2, 0).fg, -1, "SGR 复位");
        TerminalScreen s3 = new TerminalScreen(10, 3);
        s3.feed("\u001B[38;5;196mX\u001B[48;2;10;20;30mY");
        eq(s3.cellAt(0, 0).fg, 196, "SGR 256 色");
        eq(s3.cellAt(1, 0).bg, 0x1000000 | (10 << 16) | (20 << 8) | 30, "SGR 真彩");
        TerminalScreen s4 = new TerminalScreen(10, 3);
        s4.feed("line1\r\nline2\r\nline3\r\nline4");
        ok(s4.scrollbackSize() >= 1, "终端回滚");
        ok(s4.dumpText().contains("line4"), "终端滚动后内容");
        TerminalScreen s5 = new TerminalScreen(10, 3);
        s5.feed("主屏");
        s5.feed("\u001B[?1049h备用屏");
        ok(s5.altActive() && s5.dumpText().contains("备用屏"), "备用屏幕");
        s5.feed("\u001B[?1049l");
        ok(!s5.altActive() && s5.dumpText().contains("主屏"), "退出备用屏幕");
        TerminalScreen s6 = new TerminalScreen(20, 3);
        final String[] clip = {null};
        s6.clipboardSink = t -> clip[0] = t;
        s6.feed("\u001B]52;c;" + Base64.getEncoder().encodeToString("复制我".getBytes(StandardCharsets.UTF_8)) + "\u0007");
        eq(clip[0], "复制我", "OSC52 剪贴板");
        TerminalScreen s7 = new TerminalScreen(10, 2);
        s7.feed("中文abc");
        ok(s7.cellAt(0, 0).ch == '中' && s7.cellAt(1, 0).wideTail, "宽字符占两格");
        eq(s7.extractText(0, 0, 6, 0).trim(), "中文abc", "文本选择提取");
        TerminalScreen s8 = new TerminalScreen(10, 3);
        s8.feed("abc\u001B[2DXY");
        ok(s8.dumpText().startsWith("aXY"), "光标移动覆盖");
        eq(KeyEncoder.encode("ESC")[0], (byte) 0x1B, "键编码 ESC");
        eq(KeyEncoder.encode("↑").length, 3, "键编码上箭头");
        eq(KeyEncoder.withCtrl("c")[0], (byte) 3, "Ctrl+C");
        eq(KeyEncoder.withAlt(new byte[]{'a'})[0], (byte) 0x1B, "Alt 前缀");
        eq(KeyEncoder.EXTRA_KEYS.length, 2, "扩展键栏两行");
    }

    static void testBackupClipboard(File tmp) throws Exception {
        File root = new File(tmp, "bk-rootfs");
        new File(root, "home/user").mkdirs();
        Files.write(new File(root, "home/user/hello.txt").toPath(), "你好".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(root, "bin-bash").toPath(), "x".getBytes(StandardCharsets.UTF_8));
        File archive = new File(tmp, "backup.tar.gz");
        Backup.Result r = Backup.create(root, archive, "debian", "1.0.0", null);
        ok(r.sha256.length() == 64, "备份 sha256");
        ok(new File(archive.getPath() + ".sha256").isFile(), "备份旁车文件");
        File restored = new File(tmp, "bk-restored");
        SafeExtract.Report rep = Backup.restore(archive, null, restored, null);
        eq(new String(Files.readAllBytes(new File(restored, "home/user/hello.txt").toPath()),
            StandardCharsets.UTF_8), "你好", "备份恢复往返一致");
        boolean threw = false;
        try { Backup.restore(archive, Sha256.ofString("wrong"), new File(tmp, "bk-bad"), null); }
        catch (IOException e) { threw = true; }
        ok(threw, "备份校验失败拦截");
        ok(Backup.resetPlan("debian").toString().contains("不可撤销"), "重置计划中文");

        File home = new File(tmp, "clip-home"); home.mkdirs();
        ClipboardBridge bridge = new ClipboardBridge(home);
        ok(bridge.writeText("手机复制的", "android"), "剪贴板写文本");
        ok(!bridge.writeText("手机复制的", "android"), "剪贴板去重");
        ClipboardBridge guestSide = new ClipboardBridge(home);
        eq(guestSide.readTextIfChanged(), "手机复制的", "剪贴板读文本");
        eq(guestSide.readTextIfChanged(), null, "剪贴板无变化不回读");
        ok(!bridge.writeText("-----BEGIN OPENSSH PRIVATE KEY-----\nabc", "android"), "敏感内容拦截");
        ok(ClipboardBridge.withinLimit(ClipboardBridge.MAX_BYTES), "剪贴板上限内");
        ok(!ClipboardBridge.withinLimit(ClipboardBridge.MAX_BYTES + 1), "剪贴板超限");
        ok(ClipboardBridge.guestSyncScript().contains("xclip"), "guest 剪贴板脚本");
    }

    static void testAudioUpdateX11() {
        eq(AudioSupervisor.backoffMs(0), 1000L, "音频退避 1s");
        eq(AudioSupervisor.backoffMs(3), 8000L, "音频退避 8s");
        eq(AudioSupervisor.backoffMs(20), 60000L, "音频退避封顶");
        AudioSupervisor sup = new AudioSupervisor();
        sup.onStarted(0);
        sup.onExited(1000);
        eq(sup.failures(), 1, "音频失败计数");
        sup.onStarted(2000);
        sup.onExited(2000 + 61_000);
        eq(sup.failures(), 1, "音频稳定后退避清零再计");
        ok(AudioSupervisor.defaultPa().contains("auth-ip-acl=127.0.0.1"), "PulseAudio 仅本机");
        ok(AudioSupervisor.pulseArgs("/lib/libexec_pulseaudio.so", "/farm/modules", "/data/default.pa")
            .toString().contains("--dl-search-path=/farm/modules"), "PulseAudio 模块路径");
        byte[] header = AudioSupervisor.MicBridge.frameHeader(4096);
        eq(AudioSupervisor.MicBridge.parseFrameHeader(header), 4096, "麦克风帧头往返");
        eq(AudioSupervisor.MicBridge.parseFrameHeader(new byte[8]), -1, "麦克风坏帧头");

        eq(UpdatePolicy.periodMs("daily"), 24L * 3600 * 1000, "更新每天周期");
        eq(UpdatePolicy.periodMs("off"), -1L, "更新关闭");
        ok(UpdatePolicy.due("daily", 0, 1000), "更新到期");
        ok(!UpdatePolicy.due("off", 0, Long.MAX_VALUE / 2), "关闭不查");
        ok(UpdatePolicy.compareVersion("1.2.0", "1.10.0") < 0, "版本比较数字段");
        ok(UpdatePolicy.hasUpdate("1.0.0", "1.0.1"), "有新版判定");

        eq(X11Bridge.display(), ":0", "DISPLAY");
        ok(X11Bridge.guestSocketPath().endsWith("/X0"), "X socket 路径");
        ok(Arrays.toString(X11Bridge.serverArgs(1920, 1080, 160)).contains("-nolock"), "lorie 启动参数");
        int[] res = X11Bridge.scaledResolution(2640, 1200, 75);
        eq(res[0], 1980, "分辨率缩放宽");
        eq(res[1], 900, "分辨率缩放高");
        X11Bridge.PointerMath pm = new X11Bridge.PointerMath(100, 100, 1000, 500);
        int[] p = pm.trackpad(10, -5, 2f);
        eq(p[0], 120, "触控板增量 X");
        eq(p[1], 90, "触控板增量 Y");
        int[] d = pm.direct(500, 250, 1000, 500);
        eq(d[0], 500, "直触落点");
        ok(X11Bridge.integrationChecklist(false, false, false, false, false)
            .toString().contains("未就位"), "集成缺口如实标注");
        // v2.2：X server TMPDIR 落 rootfs/tmp，lorie 按 parent 推导字体/xkb 才命中 guest
        eq(X11Bridge.xserverTmpDir("/r/rootfs"), "/r/rootfs/tmp", "X server TMPDIR 在 rootfs");
        eq(X11Bridge.hostSocketDirForRootfs("/r/rootfs"), "/r/rootfs/tmp/.X11-unix", "X socket 与 TMPDIR 同根");
        eq(GraphicsTier.nextTier(GraphicsTier.Tier.TURNIP), GraphicsTier.Tier.VIRGL, "降档 turnip→virgl");
        eq(GraphicsTier.nextTier(GraphicsTier.Tier.VIRGL), GraphicsTier.Tier.LLVPIPE, "降档 virgl→llvmpipe");
        ok(GraphicsTier.nextTier(GraphicsTier.Tier.LLVPIPE) == null, "llvmpipe 降档终点");
        ok(Arrays.asList(AssemblyPlan.FULL_PACKAGES).contains("xkb-data"), "全清单含 xkb-data");
        ok(Arrays.asList(AssemblyPlan.FULL_PACKAGES).contains("xfonts-base"), "全清单含 xfonts-base");
        ok(Arrays.asList(AssemblyPlan.FULL_PACKAGES).contains("vulkan-tools"), "全清单含 vulkan-tools（探针用）");
        // v2.3：图形探针（真机样本：Adreno 810 turnip Vulkan 初始化失败）
        String turnipFail = "kEnumeratePhysicalDevices failed (VK_ERROR_INITIALIZATION_FAILED)\n"
            + "MESA: error: ZINK: failed to choose pdev\n"
            + "glx: failed to create drisw screen\nfailed to load driver: zink\nLINUXDESK_PROBE_FAIL\n";
        ok(!GraphicsProbe.parse(GraphicsTier.Tier.TURNIP, turnipFail).ok, "探针判 turnip 不通（真机样本）");
        ok(GraphicsProbe.parse(GraphicsTier.Tier.TURNIP, turnipFail).reason.contains("Vulkan 初始化失败"),
            "探针失败中文原因");
        ok(GraphicsProbe.parse(GraphicsTier.Tier.TURNIP,
            "deviceName = Adreno (TM) 810\nLINUXDESK_PROBE_OK\n").ok, "探针判 turnip 通");
        ok(GraphicsProbe.parse(GraphicsTier.Tier.LLVPIPE, "LINUXDESK_PROBE_FAIL\n").ok,
            "llvmpipe 终点档不通也放行");
        ok(GraphicsProbe.probeScript(GraphicsTier.Tier.TURNIP).contains("vulkaninfo"), "turnip 探针跑 vulkaninfo");
        ok(GraphicsProbe.probeScript(GraphicsTier.Tier.TURNIP).contains("timeout 20"), "探针带超时防挂死");
        ok(GraphicsProbe.probeScript(GraphicsTier.Tier.VIRGL).contains("glxinfo"), "virgl 探针跑 glxinfo");
        Map<GraphicsTier.Tier, Boolean> probed = new EnumMap<>(GraphicsTier.Tier.class);
        ok(GraphicsProbe.decide(GraphicsTier.Tier.TURNIP, probed) == null, "未探先探不猜档");
        eq(GraphicsProbe.nextToProbe(GraphicsTier.Tier.TURNIP, probed), GraphicsTier.Tier.TURNIP, "先探 turnip");
        probed.put(GraphicsTier.Tier.TURNIP, false);
        eq(GraphicsProbe.nextToProbe(GraphicsTier.Tier.TURNIP, probed), GraphicsTier.Tier.VIRGL, "turnip 不通探 virgl");
        probed.put(GraphicsTier.Tier.VIRGL, false);
        eq(GraphicsProbe.decide(GraphicsTier.Tier.TURNIP, probed), GraphicsTier.Tier.LLVPIPE, "双不通降 llvmpipe");
        probed.put(GraphicsTier.Tier.VIRGL, true);
        eq(GraphicsProbe.decide(GraphicsTier.Tier.TURNIP, probed), GraphicsTier.Tier.VIRGL, "virgl 通用 virgl");
        GraphicsProbe.Memory mem = GraphicsProbe.parseMemory(
            GraphicsProbe.serialize(probed, GraphicsTier.Tier.VIRGL, 123456789L));
        eq(mem.chosen, GraphicsTier.Tier.VIRGL, "探针记忆 chosen 落盘往返");
        ok(Boolean.FALSE.equals(mem.probed.get(GraphicsTier.Tier.TURNIP)), "探针记忆 turnip=fail 往返");
        ok(mem.chineseLine().contains("turnip 不通") && mem.chineseLine().contains("本机默认 virgl"),
            "探针记忆诊断中文行");
        ok(GraphicsProbe.logShowsGlFailure(turnipFail), "看门狗认 GL 失败日志（真机样本）");
        ok(!GraphicsProbe.logShowsGlFailure("[linuxdesk] X socket 就绪，启动 XFCE\n"), "正常日志不误判 GL 失败");
        ok(GraphicsTier.env(GraphicsTier.Tier.LLVPIPE, "/tmp/.virgl_test")
            .containsKey("LIBGL_ALWAYS_SOFTWARE"), "llvmpipe 强制软件 GL");
        ok(GuestScripts.desktopScript().contains("use_compositing"), "llvmpipe 关 XFCE 合成器");
        ok(Arrays.stream(SetupPipeline.FIXES).anyMatch(f -> f.id.equals("desktop-script-v3")),
            "FIXES 含 desktop-script-v3 迁移");
        // v2.4：guest 桌面进程判定（防重启双开叠加，真机日志 Another desktop manager）
        ok(X11Bridge.isGuestDesktopCmdline("/usr/bin/xfce4-session"), "判定 xfce4-session");
        ok(X11Bridge.isGuestDesktopCmdline("xfwm4 --display :0"), "判定 xfwm4");
        ok(X11Bridge.isGuestDesktopCmdline("/bin/sh /usr/local/bin/linuxdesk-desktop"), "判定桌面脚本");
        ok(X11Bridge.isGuestDesktopCmdline("xfdesktop"), "判定 xfdesktop");
        ok(!X11Bridge.isGuestDesktopCmdline("/usr/bin/firefox-esr"), "不误杀浏览器");
        ok(!X11Bridge.isGuestDesktopCmdline("bash"), "不误杀终端 shell");
        ok(!X11Bridge.isGuestDesktopCmdline(null), "空命令行不判定");
    }

    static void testGuestScriptsDesktopEntry(File tmp) throws Exception {
        ok(GuestScripts.desktopScript().contains("startxfce4"), "桌面脚本 XFCE");
        ok(GuestScripts.desktopScript().contains("dbus-launch"), "桌面脚本 dbus");
        ok(GuestScripts.desktopScript().contains("/tmp/.X11-unix/X0"), "桌面脚本等 X socket");
        ok(GuestScripts.desktopScript().contains("linuxdesk-desktop.log"), "桌面脚本日志落盘");
        ok(GuestScripts.desktopScript().contains("LINUXDESK_GPU_TIER"), "桌面脚本降档 env 不被覆盖");
        ok(GuestScripts.resolvConf().contains("223.5.5.5"), "DNS 配置");
        ok(GuestScripts.sudoers("user").contains("NOPASSWD"), "sudo 免密");
        DesktopEntry e = DesktopEntry.parse(
            "[Desktop Entry]\nName=Firefox\nName[zh_CN]=火狐浏览器\nExec=firefox %u\nIcon=firefox\nCategories=Network;\n");
        eq(e.name, "火狐浏览器", ".desktop 中文名");
        eq(e.exec, "firefox", ".desktop Exec 去字段码");
        ok(e.usable(), ".desktop 可用");
        ok(e.launchCommand().contains("DISPLAY=:0"), ".desktop 启动命令");

        File base = new File(tmp, "containers-base");
        ContainerConfig c = ContainerConfig.defaultDebian();
        ContainerOps.saveConfig(base, c);
        eq(ContainerOps.list(base).size(), 1, "容器列表扫描");
        ok(ContainerOps.validateNewName(base, "debian") != null, "容器重名拦截");
        eq(ContainerOps.validateNewName(base, "ubuntu"), null, "容器新名合法");
        ok(ContainerOps.publicDir(base).getPath().endsWith("public"), "public 共享目录");
        ContainerConfig imported = ContainerOps.importConfig(base,
            "name: arch\ntitle: Arch\nboot: /usr/bin/startxfce4\n");
        eq(imported.name, "arch", "容器配置导入");
        eq(ContainerOps.list(base).size(), 2, "导入后列表");
    }

    // ---------- v1.1 清华镜像组装 ----------
    static void testMirrorAssembly(File tmp) throws Exception {
        // 镜像线路与 URL 拼接
        eq(DebianMirror.LINES.length, 4, "镜像线路 4 条");
        eq(DebianMirror.LINES[0].name, "清华镜像", "主线路清华");
        ok(DebianMirror.LINES[0].debianBase.contains("mirrors.tuna.tsinghua.edu.cn/debian"), "清华 debian 地址");
        ok(DebianMirror.LINES[0].inReleaseUrl("trixie").endsWith("/debian/dists/trixie/InRelease"), "InRelease URL");
        ok(DebianMirror.LINES[0].inReleaseUrl("trixie-security").contains("debian-security/dists/trixie-security/"), "security 走 debian-security");
        ok(DebianMirror.LINES[0].packagesUrl("trixie", "main").endsWith("/dists/trixie/main/binary-arm64/Packages.gz"), "Packages URL");
        ok(DebianMirror.LINES[3].debianBase.contains("deb.debian.org"), "官方兜底线路");
        String src = DebianMirror.sourcesList(DebianMirror.LINES[0]);
        ok(src.contains("mirrors.tuna.tsinghua.edu.cn") && src.contains("trixie-security")
            && src.contains("non-free-firmware"), "sources.list 清华全组件");
        // 竞速排序：清华可达恒第一；清华挂了按速度；全挂保原序
        Map<DebianMirror.Line, Long> probe = new HashMap<>();
        probe.put(DebianMirror.LINES[0], 900L); probe.put(DebianMirror.LINES[1], 100L);
        probe.put(DebianMirror.LINES[2], -1L); probe.put(DebianMirror.LINES[3], 300L);
        List<DebianMirror.Line> order = DebianMirror.orderByProbe(probe);
        eq(order.get(0).name, "清华镜像", "清华可达恒主线路");
        eq(order.get(1).name, "中科大镜像", "兜底按速度排序");
        eq(order.get(3).name, "阿里云镜像", "未响应排最后");
        probe.put(DebianMirror.LINES[0], -1L);
        eq(DebianMirror.orderByProbe(probe).get(0).name, "中科大镜像", "清华挂了最快者顶上");
        List<DownloadPlan.Mirror> mirrors = DebianMirror.mirrorsFor(order, "trixie", "pool/main/b/bash/bash.deb");
        eq(mirrors.size(), 4, "下载镜像列表 4 条");
        ok(mirrors.get(0).url.endsWith("pool/main/b/bash/bash.deb"), "包 URL 拼接");

        // Packages 索引解析 + InRelease 哈希链
        String packages = "Package: bash\nVersion: 5.2.37-2+b10\nArchitecture: arm64\n"
            + "Depends: base-files (>= 2.1.12), debianutils (>= 2.15), libc6 (>= 2.38)\n"
            + "Filename: pool/main/b/bash/bash_5.2.37-2+b10_arm64.deb\nSize: 1456340\n"
            + "SHA256: 9e2d2b3646b250f53be79b6128d9cff5e99cc5ff4a8c84e58efab59ad9bb0ddc\n\n"
            + "Package: libc6\nVersion: 2.41-12\nArchitecture: arm64\nDepends: libgcc-s1\n"
            + "Filename: pool/main/g/glibc/libc6.deb\nSize: 2480848\nSHA256: aaaa\n\n"
            + "Package: libgcc-s1\nVersion: 14.2.0-19\nArchitecture: arm64\n"
            + "Provides: libgcc1\nFilename: pool/main/g/gcc/libgcc.deb\nSize: 54104\nSHA256: bbbb\n";
        List<DebianIndex.Pkg> index = DebianIndex.parsePackages(packages, "trixie", "main");
        eq(index.size(), 3, "Packages 解析 3 包");
        eq(index.get(0).name, "bash", "包名解析");
        eq(index.get(0).size, 1456340L, "包大小解析");
        String inRelease = "Origin: Debian\nDate: Wed, 23 Dec 2026 19:16:46 UTC\nSHA256:\n"
            + " abc123 12345 main/binary-arm64/Packages.gz\n"
            + " def456 678 contrib/binary-arm64/Packages.gz\nMD5Sum:\n xxx 1 main/binary-arm64/Packages.gz\n";
        Map<String, String[]> sha = DebianIndex.parseInReleaseSha256(inRelease);
        ok(DebianIndex.verifyIndexHash(sha, "main/binary-arm64/Packages.gz", "ABC123", 12345), "索引哈希校验过");
        ok(!DebianIndex.verifyIndexHash(sha, "main/binary-arm64/Packages.gz", "abc123", 999), "索引大小不对拒绝");
        ok(!DebianIndex.verifyIndexHash(sha, "main/binary-arm64/Packages", "abc123", 12345), "未登记索引拒绝");
        eq(DebianIndex.parseInReleaseDate(inRelease), "Wed, 23 Dec 2026 19:16:46 UTC", "InRelease Date 解析");

        // 版本比较与依赖表达式
        ok(DebianIndex.compareVersions("1:2.0", "2.0") > 0, "epoch 优先");
        ok(DebianIndex.compareVersions("5.2.37-2+b10", "5.2.37-2") > 0, "修订号比较");
        ok(DebianIndex.compareVersions("1.0~rc1", "1.0") < 0, "波浪号预发布更小");
        ok(DebianIndex.compareVersions("2.41-12+deb13u6", "2.41-12") > 0, "deb13u 修订比较");
        List<List<DebianIndex.Dep>> deps = DebianIndex.parseDepends(
            "base-files (>= 2.1.12), awk | mawk, libc6:arm64, foo [arm64]");
        eq(deps.size(), 4, "依赖组数");
        eq(deps.get(1).size(), 2, "替代依赖两选一");
        ok(deps.get(0).get(0).satisfiedBy("13.8"), "版本约束满足");
        ok(!deps.get(0).get(0).satisfiedBy("2.0"), "版本约束不满足");

        // 依赖闭包：顺序、Provides、缺失、总量
        DebianIndex.Closure closure = DebianIndex.resolveClosure(index, Arrays.asList("bash"));
        ok(String.join(";", closure.missing).contains("base-files")
            && String.join(";", closure.missing).contains("debianutils"), "缺失依赖如实报告");
        List<String> names = new ArrayList<>();
        for (DebianIndex.Pkg p : closure.ordered) names.add(p.name);
        ok(names.indexOf("libgcc-s1") < names.indexOf("libc6")
            && names.indexOf("libc6") < names.indexOf("bash"), "依赖在前拓扑序");
        eq(closure.totalDownloadBytes, 1456340L + 2480848L + 54104L, "闭包下载总量实算");
        DebianIndex.Closure virt = DebianIndex.resolveClosure(index, Arrays.asList("libgcc1"));
        eq(virt.ordered.size(), 1, "Provides 虚拟包解析");
        eq(virt.ordered.get(0).name, "libgcc-s1", "虚拟包落到提供者");
        // 流式解析（v1.3 OOM 修复）：大字段丢弃、同名高版本、折行依赖、流式 InRelease
        StringBuilder big = new StringBuilder();
        big.append("Package: demo\nVersion: 1.0\nArchitecture: arm64\n")
           .append("Depends: libc6,\n libgcc-s1\n")
           .append("Filename: pool/main/d/demo.deb\nSize: 10\nSHA256: aa\nDescription: ");
        for (int i = 0; i < 20000; i++) big.append("很长的描述文本不驻留内存 ");
        big.append("\n 更多描述续行\n\n")
           .append("Package: demo\nVersion: 2.0\nArchitecture: arm64\n")
           .append("Filename: pool/main/d/demo2.deb\nSize: 20\nSHA256: bb\n\n")
           .append("Package: onlyamd\nVersion: 1.0\nArchitecture: amd64\n")
           .append("Filename: pool/main/o/o.deb\nSize: 1\nSHA256: cc\n");
        Map<String, DebianIndex.Pkg> streamed = new HashMap<>();
        int stanzaCount = DebianIndex.parsePackages(
            new BufferedReader(new StringReader(big.toString())), "trixie", "main", streamed);
        eq(stanzaCount, 3, "流式解析 stanza 计数");
        eq(streamed.size(), 1, "流式同名去重且滤除异架构");
        eq(streamed.get("demo").version, "2.0", "流式同名留最高版本");
        Map<String, String[]> shaStream = DebianIndex.parseInReleaseSha256(
            new BufferedReader(new StringReader(inRelease)));
        eq(shaStream.size(), 2, "流式 InRelease SHA256 段");

        // .deb 结构：ar 成员、control、status 合成
        File deb = new File(tmp, "demo_1.0_arm64.deb");
        writeDemoDeb(deb);
        List<DebPackage.Member> members = DebPackage.listMembers(deb);
        eq(members.size(), 3, "deb 成员 3 个");
        ok(DebPackage.findMember(members, "data.tar") != null, "找到 data.tar");
        eq(DebPackage.compressionOf("data.tar.xz"), "xz", "xz 识别");
        eq(DebPackage.compressionOf("data.tar.zst"), "zst", "zstd 识别");
        eq(DebPackage.compressionOf("control.tar.gz"), "gz", "gz 识别");
        Map<String, byte[]> control;
        try (InputStream tar = DebPackage.memberStream(deb, DebPackage.findMember(members, "control.tar"))) {
            control = DebPackage.readControlTar(tar);
        }
        ok(control.containsKey("control") && control.containsKey("postinst"), "control 文件齐全");
        String stanza = DebPackage.statusStanza(new String(control.get("control"), StandardCharsets.UTF_8));
        ok(stanza.contains("Status: install ok unpacked"), "status 合成 unpacked");
        ok(!stanza.contains("Filename:") && !stanza.contains("SHA256:"), "status 去下载字段");
        ok(DebPackage.isMaintainerScript("postinst") && !DebPackage.isMaintainerScript("control"), "维护脚本识别");

        // 组装计划：清单、子阶段幂等与中断恢复、apt 命令与进度
        eq(AssemblyPlan.BOOTSTRAP_SEEDS.length, 81, "最小系统种子 81 包");
        List<String> seeds = Arrays.asList(AssemblyPlan.BOOTSTRAP_SEEDS);
        ok(seeds.containsAll(Arrays.asList("apt", "dpkg", "bash", "ca-certificates",
            "debian-archive-keyring", "base-files", "base-passwd")), "种子含 apt/dpkg/钥匙环");
        List<String> full = Arrays.asList(AssemblyPlan.FULL_PACKAGES);
        ok(full.containsAll(Arrays.asList("xfce4", "firefox-esr", "git", "python3",
            "nodejs", "golang", "fonts-noto-cjk", "mesa-vulkan-drivers", "sudo")), "全清单含桌面浏览器工具链");
        String install = AssemblyPlan.aptInstallCommand();
        ok(install.contains("install -y") && install.contains("xfce4")
            && install.contains("xorg-") && install.contains("DEBIAN_FRONTEND=noninteractive"), "apt 安装命令含排除项");
        ok(AssemblyPlan.aptUpdateCommand().contains("apt-get")
            && AssemblyPlan.aptUpdateCommand().contains(" update"), "apt 更新命令");
        // apt 索引门禁（v1.4 教训：update 全失败也退出 0，空索引被当成功）
        ok(AssemblyPlan.aptUpdateCommand().contains("APT::Update::Error-Mode=any"),
            "apt update 失败即报错（Error-Mode=any）");
        String gate = AssemblyPlan.aptGateCommand();
        ok(gate.contains("apt-cache policy git") && gate.contains("firefox-esr")
            && gate.contains("xfce4-terminal") && gate.contains("dbus-x11")
            && !gate.contains("| awk") && !gate.contains("|"),
            "apt 索引门禁探针只跑 apt-cache、宿主解析（无 awk/管道）");
        String precheck = AssemblyPlan.aptPrecheckCommand();
        boolean precheckAll = precheck.contains("apt-cache policy");
        for (String p : AssemblyPlan.FULL_PACKAGES) precheckAll &= precheck.contains(p);
        ok(precheckAll && !precheck.contains("| awk") && !precheck.contains("|"),
            "apt 预检覆盖全清单、宿主解析缺包名（无 awk/管道）");
        // v1.6 真机教训：guest awk 缺失误判门禁。宿主解析 Candidate + lists 大小门槛
        List<String> policyOk = Arrays.asList(
            "git:", "  Installed: (none)", "  Candidate: 1:2.47.3-0+deb13u1",
            "firefox-esr:", "  Installed: (none)", "  Candidate: 153.9.0esr-1~deb13u1",
            "xfce4-terminal:", "  Candidate: 1.1.4-1",
            "dbus-x11:", "  Candidate: 1.16.6-0+deb13u1");
        ok(AssemblyPlan.missingCandidates(policyOk, AssemblyPlan.APT_GATE_PACKAGES).isEmpty(),
            "宿主解析 apt-cache policy 候选齐全");
        List<String> policyBad = Arrays.asList(
            "git:", "  Candidate: (none)", "firefox-esr:", "  Candidate: 153.9.0esr");
        eq(AssemblyPlan.missingCandidates(policyBad, AssemblyPlan.APT_GATE_PACKAGES).toString(),
            "[git, xfce4-terminal, dbus-x11]", "宿主解析缺候选报包名");
        ok(AssemblyPlan.missingCandidates(null, AssemblyPlan.APT_GATE_PACKAGES).size() == 4,
            "宿主解析空输出全缺");
        ok(AssemblyPlan.aptListsUsable(12, 50L * 1024 * 1024)
            && !AssemblyPlan.aptListsUsable(0, 50L * 1024 * 1024)
            && !AssemblyPlan.aptListsUsable(3, 1024),
            "lists 门禁文件数+总字节双达标");
        ok(seeds.contains("mawk") && full.contains("mawk"),
            "mawk 在最小系统种子与全清单双保险");
        ok(AssemblyPlan.ensureBaseToolsCommand().contains("install -y")
            && AssemblyPlan.ensureBaseToolsCommand().contains("mawk")
            && AssemblyPlan.ensureBaseToolsCommand().contains("ln -sf mawk /usr/bin/awk"),
            "已装 guest 续跑补装 mawk 并补 awk 链接");
        // guest 脚本依赖审计：全清单装完前的脚本只许 bash 内置+闭包工具
        // （apt/dpkg/grep/coreutils/openssl/ca-certificates），禁止 awk 等闭包外解析工具
        String[] preFullScripts = {
            AssemblyPlan.aptUpdateCommand(), gate, precheck,
            AssemblyPlan.bootstrapConfigureCommand(), CaBundle.guestCheckCommand(),
            AssemblyPlan.aptInstallCommand(), AssemblyPlan.ensureBaseToolsCommand()};
        boolean noAwk = true;
        for (String script : preFullScripts)
            noAwk &= !script.contains("| awk") && !script.contains(" awk ")
                && !script.startsWith("awk");
        ok(noAwk, "组装期 guest 脚本无 awk 依赖（依赖审计）");
        ok(!AssemblyPlan.guestConfigureScript().contains("| awk"),
            "guest 配置脚本无 awk 依赖");
        ok(CaBundle.hashLinkCommand().contains("while IFS= read -r")
            && CaBundle.hashLinkCommand().contains("openssl rehash"),
            "CA 束拆分改 shell 内置逐行读（无 awk）");
        String configure = AssemblyPlan.bootstrapConfigureCommand();
        ok(configure.contains("dpkg --configure -a")
            && configure.contains("/etc/ssl/certs/ca-certificates.crt")
            && configure.contains("update-ca-certificates")
            && configure.contains("install ok installed")
            && !configure.trim().endsWith("| head -1"),
            "最小系统配置门禁 CA 束且退出码不掩盖");
        // CA 证书束双保险（v1.5 教训：只有注释头的坏束非空过门禁，https 全线验签失败）
        ok(configure.contains("grep -c 'BEGIN CERTIFICATE'")
            && configure.contains("update-ca-certificates --fresh")
            && configure.contains("openssl rehash")
            && configure.contains("linuxdesk-ca-")
            && !configure.contains("|| echo 0"),
            "CA 门禁按证书张数查并重建哈希链接（grep -c 零匹配双 0 绕门禁已防）");
        byte[] fakeBundle = ("## Bundle of CA Root Certificates\n"
            + "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n")
            .getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        eq(CaBundle.countCerts(fakeBundle), 1, "CA 束计数只数证书不数注释头");
        eq(CaBundle.countCerts("## 只有注释头\n".getBytes(
            java.nio.charset.StandardCharsets.US_ASCII)), 0, "坏束零证书识别");
        ok(!CaBundle.isUsable(fakeBundle), "张数不足束不可用");
        ok(CaBundle.EXPECTED_CERTS >= CaBundle.MIN_CERTS
            && CaBundle.EXPECTED_SHA256.length() == 64
            && CaBundle.guestCheckCommand().contains("ca-bundle-ok"),
            "内置 CA 束元数据与 guest 门禁脚本");
        // http 兜底源（仓库 GPG 签名保完整性，https 验签全失败不中断）
        String httpSrc = DebianMirror.sourcesList(DebianMirror.LINES[0], false);
        ok(httpSrc.contains("deb http://mirrors.tuna.tsinghua.edu.cn/debian trixie ")
            && httpSrc.contains("deb http://mirrors.tuna.tsinghua.edu.cn/debian-security trixie-security")
            && !httpSrc.contains("https://"), "http 兜底源清华三 suite");
        ok(DebianMirror.sourcesList(DebianMirror.LINES[3], false)
            .contains("deb http://deb.debian.org/debian trixie "), "http 兜底源官方");
        eq(DebianMirror.toHttp("https://deb.debian.org/debian"),
            "http://deb.debian.org/debian", "https 转 http");
        eq(DebianMirror.toHttp("http://deb.debian.org/debian"),
            "http://deb.debian.org/debian", "http 原样");
        // 源配置：清华三 suite 全组件（与构建机 apt 实测同文）
        String tsinghuaSrc = DebianMirror.sourcesList(DebianMirror.LINES[0]);
        ok(tsinghuaSrc.contains("deb https://mirrors.tuna.tsinghua.edu.cn/debian trixie main contrib non-free non-free-firmware")
            && tsinghuaSrc.contains("trixie-updates")
            && tsinghuaSrc.contains("deb https://mirrors.tuna.tsinghua.edu.cn/debian-security trixie-security"),
            "sources.list 清华 trixie/updates/security 全组件");
        AssemblyPlan.State st = new AssemblyPlan.State();
        eq(st.next(), AssemblyPlan.SubStage.INDEX, "子阶段从索引开始");
        ok(!st.markDone(AssemblyPlan.SubStage.APT_INSTALL), "跳步标记拒绝");
        st.markDone(AssemblyPlan.SubStage.INDEX);
        st.markDone(AssemblyPlan.SubStage.BOOTSTRAP_DOWNLOAD);
        AssemblyPlan.State restored = AssemblyPlan.State.parse(st.serialize());
        eq(restored.next(), AssemblyPlan.SubStage.BOOTSTRAP_EXTRACT, "中断恢复续跑点");
        AssemblyPlan.State jumped = AssemblyPlan.State.parse("done.INDEX=1\ndone.APT_INSTALL=1\n");
        eq(jumped.next(), AssemblyPlan.SubStage.BOOTSTRAP_DOWNLOAD, "跳步状态截断修复");
        restored.resetFrom(AssemblyPlan.SubStage.BOOTSTRAP_DOWNLOAD);
        eq(restored.next(), AssemblyPlan.SubStage.BOOTSTRAP_DOWNLOAD, "校验不过退回补下");
        AssemblyPlan.AptProgress ap = new AssemblyPlan.AptProgress();
        ap.feedLine("Need to get 560 MB of archives.");
        ap.feedLine("Get:1 https://mirrors.tuna.tsinghua.edu.cn/debian trixie/main arm64 xfce4 all 4.20 [12.3 kB]");
        ok(ap.needBytes() > 0 && ap.fetchedFiles() == 1, "apt 进度解析");
        String guest = AssemblyPlan.guestConfigureScript();
        ok(guest.contains("zh_CN.UTF-8") && guest.contains("NOPASSWD")
            && guest.contains("start-desktop") && guest.contains("mozilla.cfg")
            && guest.contains("/etc/linuxdesk-configured")
            && guest.contains("if [ ! -f /etc/linuxdesk-configured ]"), "guest 配置脚本齐全且密码幂等");
        ok(AssemblyPlan.DOWNLOAD_HINT.contains("600 MB") && AssemblyPlan.DOWNLOAD_HINT.contains("Wi-Fi"),
            "下载量与 Wi-Fi 文案");
        ok(AssemblyPlan.EXPECTED_DOWNLOAD_BYTES > 550L * 1024 * 1024
            && AssemblyPlan.EXPECTED_DOWNLOAD_BYTES < 700L * 1024 * 1024, "预计下载量区间");
        ok(Arrays.asList(AssemblyPlan.REQUIRED_GUEST_FILES).contains("usr/bin/startxfce4"), "完成自检清单");

        // 断点续传状态机
        eq(DownloadPlan.decideResume(0, 1000, 200, -1), DownloadPlan.Resume.FRESH, "续传：全新下载");
        eq(DownloadPlan.decideResume(400, 1000, 206, 400), DownloadPlan.Resume.APPEND, "续传：206 追加");
        eq(DownloadPlan.decideResume(400, 1000, 200, -1), DownloadPlan.Resume.RESTART, "续传：服务器不支持 Range 重下");
        eq(DownloadPlan.decideResume(1000, 1000, 200, -1), DownloadPlan.Resume.ALREADY_COMPLETE, "续传：已完整跳过");
    }

    // ---------- v1.2 启动防御 / 崩溃日志 ----------
    static void testCrashLog() {
        String log = CrashLog.format("主界面启动", "com.linuxdesk", "1.2", 3, 36,
            "MTN-AN80", Thread.currentThread(),
            new UnsatisfiedLinkError("dlopen failed: libXlorie.so"), 1_700_000_000_000L);
        ok(log.contains("Linux桌面崩溃日志"), "崩溃日志标题");
        ok(log.contains("版本：1.2 (3)"), "崩溃日志版本");
        ok(log.contains("阶段：主界面启动"), "崩溃日志阶段");
        ok(log.contains("UnsatisfiedLinkError"), "崩溃日志异常类");
        ok(log.contains("libXlorie.so"), "崩溃日志库名");
        eq(CrashLog.FILE_NAME, "crash.log", "崩溃日志文件名");
        eq(CrashLog.DOWNLOAD_DIR_NAME, "Linux桌面", "崩溃日志下载目录");
        ok(CrashLog.chineseSummary(new UnsatisfiedLinkError("x")).contains("原生组件加载失败"),
            "native 失败中文摘要");
        ok(CrashLog.chineseSummary(new NoClassDefFoundError("com/foo/Bar")).contains("组件类缺失"),
            "类缺失中文摘要");
        ok(CrashLog.shouldLaunchErrorPage("com.linuxdesk", 0, 100_000), "主进程崩溃拉错误页");
        ok(!CrashLog.shouldLaunchErrorPage("com.linuxdesk:crash", 0, 100_000),
            "错误页进程不再拉防循环");
        ok(!CrashLog.shouldLaunchErrorPage("com.linuxdesk", 95_000, 100_000),
            "短时重复崩溃不重复拉");
        ok(CrashLog.shouldLaunchErrorPage("com.linuxdesk", 80_000, 100_000),
            "间隔够久可再拉错误页");
        String big = "x".repeat(CrashLog.MAX_CHARS + 5000);
        ok(CrashLog.truncate(big).length() < big.length()
            && CrashLog.truncate(big).contains("已截断"), "崩溃日志截断");
        eq(CrashLog.truncate(null), "", "崩溃日志空安全");
    }

    /** 纯 Java 解压：合成 xz/zst deb 解析 control（v1.3 busybox 子进程真机失败教训）；
     *  -Dlinuxdesk.debs.dir 指向真实包目录时逐包实测 control 提取。 */
    static void testArchiveStreams(File tmp) throws Exception {
        for (String comp : new String[]{"xz", "zst", "gz"}) {
            File deb = new File(tmp, "demo-" + comp + ".deb");
            writeCompressedDemoDeb(deb, comp);
            List<DebPackage.Member> members = DebPackage.listMembers(deb);
            DebPackage.Member control = DebPackage.findMember(members, "control.tar");
            ok(control != null && control.name.equals("control.tar." + comp),
                comp + " control 成员识别");
            Map<String, byte[]> files;
            try (InputStream tar = ArchiveStreams.open(DebPackage.memberStream(deb, control),
                    DebPackage.compressionOf(control.name))) {
                files = DebPackage.readControlTar(tar);
            }
            ok(files.containsKey("control")
                && new String(files.get("control"), StandardCharsets.UTF_8).contains("Package: debconf"),
                comp + " 纯 Java 解压提取 control");
            DebPackage.Member data = DebPackage.findMember(members, "data.tar");
            long total = 0;
            try (InputStream tar = ArchiveStreams.open(DebPackage.memberStream(deb, data),
                    DebPackage.compressionOf(data.name))) {
                byte[] buf = new byte[8192]; int n;
                while ((n = tar.read(buf)) > 0) total += n;
            }
            ok(total > 1024, comp + " data 全流解压");
        }
        boolean threw = false;
        try { ArchiveStreams.open(new ByteArrayInputStream(new byte[0]), "bz2"); }
        catch (IOException e) { threw = e.getMessage().contains("bz2"); }
        ok(threw, "不支持格式明确报错");
        String dir = System.getProperty("linuxdesk.debs.dir");
        if (dir != null) {
            File[] debs = new File(dir).listFiles((d, n) -> n.endsWith(".deb"));
            ok(debs != null && debs.length > 0, "真实包目录非空");
            int good = 0;
            if (debs != null) for (File deb : debs) {
                List<DebPackage.Member> members = DebPackage.listMembers(deb);
                DebPackage.Member control = DebPackage.findMember(members, "control.tar");
                Map<String, byte[]> files;
                try (InputStream tar = ArchiveStreams.open(DebPackage.memberStream(deb, control),
                        DebPackage.compressionOf(control.name))) {
                    files = DebPackage.readControlTar(tar);
                }
                if (files.containsKey("control")) good++;
            }
            eq(good, debs == null ? -1 : debs.length, "真实包 control 提取全过 " + good + " 包");
        }
    }

    static void writeCompressedDemoDeb(File deb, String comp) throws Exception {
        ByteArrayOutputStream controlTar = new ByteArrayOutputStream();
        writeTarEntry(controlTar, "./control",
            "Package: debconf\nVersion: 1.5.91\nArchitecture: all\n".getBytes(StandardCharsets.UTF_8), 0644);
        writeTarEntry(controlTar, "./templates", new byte[4096], 0644);
        controlTar.write(new byte[1024]);
        ByteArrayOutputStream dataTar = new ByteArrayOutputStream();
        writeTarEntry(dataTar, "./usr/bin/demo", new byte[2048], 0755);
        dataTar.write(new byte[1024]);
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(deb))) {
            out.write("!<arch>\n".getBytes(StandardCharsets.UTF_8));
            writeArMember(out, "debian-binary", "2.0\n".getBytes(StandardCharsets.UTF_8));
            writeArMember(out, "control.tar." + comp, compress(controlTar.toByteArray(), comp));
            writeArMember(out, "data.tar." + comp, compress(dataTar.toByteArray(), comp));
        }
    }

    static byte[] compress(byte[] raw, String comp) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OutputStream zip;
        switch (comp) {
            case "xz":
                zip = new org.tukaani.xz.XZOutputStream(out,
                    new org.tukaani.xz.LZMA2Options());
                break;
            case "zst":
                zip = new io.airlift.compress.zstd.ZstdOutputStream(out);
                break;
            default:
                zip = new GZIPOutputStream(out);
        }
        zip.write(raw);
        zip.close();
        return out.toByteArray();
    }

    static void writeDemoDeb(File deb) throws Exception {
        ByteArrayOutputStream controlTar = new ByteArrayOutputStream();
        writeTarEntry(controlTar, "./control",
            ("Package: demo\nVersion: 1.0\nArchitecture: arm64\n"
            + "Filename: pool/main/d/demo/demo_1.0_arm64.deb\nSize: 123\nSHA256: deadbeef\n"
            + "Description: demo\n").getBytes(StandardCharsets.UTF_8), 0644);
        writeTarEntry(controlTar, "./postinst", "#!/bin/sh\nexit 0\n".getBytes(StandardCharsets.UTF_8), 0755);
        controlTar.write(new byte[1024]);
        ByteArrayOutputStream dataTar = new ByteArrayOutputStream();
        writeTarEntry(dataTar, "./usr/bin/demo", "#!/bin/sh\n".getBytes(StandardCharsets.UTF_8), 0755);
        dataTar.write(new byte[1024]);
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(deb))) {
            out.write("!<arch>\n".getBytes(StandardCharsets.UTF_8));
            writeArMember(out, "debian-binary", "2.0\n".getBytes(StandardCharsets.UTF_8));
            writeArMember(out, "control.tar", controlTar.toByteArray());
            writeArMember(out, "data.tar", dataTar.toByteArray());
        }
    }
    static void writeArMember(OutputStream out, String name, byte[] data) throws Exception {
        String header = String.format("%-16s%-12d%-6d%-6d%-8o%-10d`\n",
            name + "/", 0, 0, 0, 0100644, data.length);
        out.write(header.getBytes(StandardCharsets.UTF_8));
        out.write(data);
        if (data.length % 2 == 1) out.write('\n');
    }
    static void writeTarEntry(ByteArrayOutputStream out, String name, byte[] data, int mode) throws Exception {
        byte[] header = new byte[512];
        putTar(header, 0, 100, name);
        putTar(header, 100, 8, String.format("%07o\0", mode));
        putTar(header, 108, 8, "0000000\0");
        putTar(header, 116, 8, "0000000\0");
        putTar(header, 124, 12, String.format("%011o\0", data.length));
        putTar(header, 136, 12, "00000000000\0");
        header[156] = '0';
        putTar(header, 257, 6, "ustar\0");
        putTar(header, 263, 2, "00");
        for (int i = 148; i < 156; i++) header[i] = ' ';
        int sum = 0;
        for (byte b : header) sum += b & 0xff;
        putTar(header, 148, 8, String.format("%06o\0 ", sum));
        out.write(header);
        out.write(data);
        int pad = (512 - data.length % 512) % 512;
        out.write(new byte[pad]);
    }
    static void putTar(byte[] header, int off, int len, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(bytes, 0, header, off, Math.min(len, bytes.length));
    }
    // v1.8：dpkg 锁残留清理判定 + 流水线单飞（v1.7 真机 lock-frontend 占锁）
    static void testAptLockGate() {
        String rootfs = "/data/data/com.linuxdesk/files/containers/debian/rootfs";
        // 场景1：v1.7 残留树 app(100) -> proot(200,含rootfs+脚本) -> bash(201)
        //   -> apt-get install 全清单(31366) -> dpkg --unpack(31370)
        List<AptLock.Proc> procs = Arrays.asList(
            new AptLock.Proc(100, 1, "com.linuxdesk"),
            new AptLock.Proc(200, 100, "libexec_proot.so -r " + rootfs
                + " /bin/bash -lc apt-get install -y xfce4 xfce4-terminal"),
            new AptLock.Proc(201, 200, "/bin/bash -lc apt-get install -y xfce4 xfce4-terminal"),
            new AptLock.Proc(31366, 201, "apt-get install -y xfce4 xfce4-terminal dbus-x11"),
            new AptLock.Proc(31370, 31366, "dpkg --status-fd 46 --unpack /var/cache/apt/archives/x.deb"),
            // 用户终端手动 apt（无组装器标记）不许误杀
            new AptLock.Proc(300, 100, "libexec_proot.so -r " + rootfs + " /bin/bash -l"),
            new AptLock.Proc(301, 300, "/bin/bash -l"),
            new AptLock.Proc(302, 301, "apt-get install -y htop"));
        List<Integer> kill = AptLock.findStaleKillList(procs, rootfs,
            Collections.emptySet(), new HashSet<>(Arrays.asList(100)));
        ok(kill.containsAll(Arrays.asList(200, 201, 31366, 31370)),
            "残留 apt 整树识别（proot/bash/apt/dpkg）: " + kill);
        ok(!kill.contains(100) && !kill.contains(300) && !kill.contains(301)
            && !kill.contains(302), "不误杀 app 与用户终端 apt: " + kill);
        ok(kill.indexOf(31370) < kill.indexOf(31366)
            && kill.indexOf(31366) < kill.indexOf(200), "终止顺序深层子孙在前: " + kill);
        // 场景2：当前流水线自己的 guest 树排除（同标记也不杀）
        List<Integer> kill2 = AptLock.findStaleKillList(procs, rootfs,
            new HashSet<>(Arrays.asList(200)), new HashSet<>(Arrays.asList(100)));
        ok(kill2.isEmpty(), "当前流水线进程树排除不杀: " + kill2);
        // 场景3：update 残留（Error-Mode 标记）+ eatmydata 包装
        List<AptLock.Proc> procs3 = Arrays.asList(
            new AptLock.Proc(100, 1, "com.linuxdesk"),
            new AptLock.Proc(400, 1, "apt-get -o APT::Update::Error-Mode=any update"),
            new AptLock.Proc(401, 1, "eatmydata apt-get -o DPkg::Lock::Timeout=120 install -y xfce4"),
            new AptLock.Proc(402, 1, "dpkg --configure -a"));
        List<Integer> kill3 = AptLock.findStaleKillList(procs3, rootfs,
            Collections.emptySet(), new HashSet<>(Arrays.asList(100)));
        ok(kill3.containsAll(Arrays.asList(400, 401)) && !kill3.contains(402),
            "update/eatmydata 残留识别、无标记 dpkg 不误杀: " + kill3);
        // /proc 解析
        eq(AptLock.parseCmdline("apt-get\0install\0-y\0".getBytes(StandardCharsets.UTF_8)),
            "apt-get install -y", "cmdline NUL 解析");
        eq(AptLock.parsePpid("31366 (apt-get) S 201 31366 0"), 201, "stat ppid 解析");
        eq(AptLock.parsePpid("5 (weird (name) proc) R 42 5 0"), 42, "stat comm 含括号解析");
        ok(AptLock.isAptOrDpkg("/usr/bin/apt-get update") && AptLock.isAptOrDpkg("dpkg -i x")
            && !AptLock.isAptOrDpkg("/bin/bash -lc apt-get update"), "apt/dpkg 进程名判定");
        // apt 命令全部带锁等待
        String lockOpt = "DPkg::Lock::Timeout=120";
        ok(AssemblyPlan.aptInstallCommand().contains(lockOpt)
            && AssemblyPlan.aptUpdateCommand().contains(lockOpt)
            && AssemblyPlan.ensureBaseToolsCommand().contains(lockOpt)
            && AssemblyPlan.aptRepairCommand().contains(lockOpt)
            && AssemblyPlan.aptRepairCommand().contains("dpkg --configure -a")
            && AssemblyPlan.guestConfigureScript().contains(lockOpt),
            "apt 命令全部带 DPkg::Lock::Timeout=120 等锁");
        ok(Arrays.asList(AptLock.LOCK_FILES).contains("var/lib/dpkg/lock-frontend"),
            "锁文件清单含 lock-frontend");
        // 单飞门禁
        SetupGate gate = new SetupGate();
        ok(gate.tryAcquire("debian"), "单飞首次抢占成功");
        ok(!gate.tryAcquire("debian"), "单飞重复点开始拒绝并发");
        ok(gate.tryAcquire("other"), "单飞不同容器互不挡");
        gate.release("debian");
        ok(gate.tryAcquire("debian") && gate.isRunning("debian"), "单飞释放后可再跑（续跑）");
        gate.release("debian"); gate.release("other");
        ok(!gate.anyRunning(), "单飞全部释放");
    }


    // v1.9：桌面 Java 独有 / 高版本门槛 API 黑名单审计 + 配置防卡死断言。
    // 真机教训：Process#pid 桌面 Java 9 API 在 Android 不存在，点暂停即崩。
    static void testAndroidApiAudit() throws Exception {
        String[] blacklist = {".pid()", "ProcessHandle", "List.of(", "Set.of(", "Map.of(",
            "Path.of(", "Files.readString(", "Files.writeString(", ".isBlank()", ".strip()",
            "String.repeat(", "transferTo(", "readNBytes("};
        List<String> hits = new ArrayList<>();
        java.nio.file.Path srcRoot = java.nio.file.Paths.get("src");
        if (Files.isDirectory(srcRoot)) {
            Files.walk(srcRoot).filter(f -> f.toString().endsWith(".java")).forEach(f -> {
                try {
                    String text = new String(Files.readAllBytes(f), StandardCharsets.UTF_8);
                    // 去掉行注释与块注释，避免注释里提及黑名单词误报
                    text = text.replaceAll("(?s)/\\*.*?\\*/", " ");
                    text = text.replaceAll("(?m)//.*$", " ");
                    for (String bad : blacklist)
                        if (text.contains(bad)) hits.add(f + " 含 " + bad);
                } catch (IOException ignored) {}
            });
        }
        ok(hits.isEmpty(), "源码无桌面独有/高门槛 API（黑名单审计）: " + hits);
        // 配置脚本防卡死：/dev/shm 降级、步骤心跳、单步 timeout
        String cfg = AssemblyPlan.guestConfigureScript();
        ok(cfg.contains("mkdir -p /dev/shm 2>/dev/null || echo")
            && cfg.contains("运行时用 tmp 目录替代"),
            "配置脚本 /dev/shm 失败降级警告不中断");
        ok(cfg.contains("timeout 240 apt-get") && cfg.contains("timeout 300 locale-gen")
            && cfg.contains("配置步骤："),
            "配置脚本单步 timeout + 步骤心跳日志");
        ok(cfg.contains("/etc/linuxdesk-configured") && cfg.contains("guest-configure-ok"),
            "配置完成标记落盘（主页状态判定一致）");
        // proot /dev/shm bind 替代
        ProotCommand.Config c = new ProotCommand.Config();
        c.prootPath = "/data/app/libproot.so"; c.rootfsPath = "/data/rootfs";
        c.tmpDir = "/data/tmp"; c.user = "user"; c.uid = 10000; c.gid = 10000;
        List<String> argv = ProotCommand.build(c, Arrays.asList("/bin/bash", "-lc", "true"));
        ok(argv.contains("/data/tmp/shm:/dev/shm"), "proot 绑 tmp/shm 到 /dev/shm 替代");
    }

    // v2.0：主页状态固定路径 + rootfs 遍历防御。
    // 真机教训：home/user/Android AccessDenied 经 Files.walk 迭代抛
    // UncheckedIOException，主页渲染崩。模拟共享存储链接、断链、无权限目录。
    static void testWalkDefense(File tmp) throws Exception {
        File base = new File(tmp, "walk-base");
        File rootfs = ContainerOps.rootfsDir(base, "debian");
        File bash = new File(rootfs, "usr/bin/bash");
        bash.getParentFile().mkdirs();
        Files.write(bash.toPath(), new byte[11]);
        File marker = new File(rootfs, "etc/linuxdesk-configured");
        marker.getParentFile().mkdirs();
        Files.write(marker.toPath(), new byte[3]);
        File home = new File(rootfs, "home/user");
        home.mkdirs();
        File own = new File(home, "own.txt");
        Files.write(own.toPath(), new byte[7]);

        File external = new File(tmp, "walk-external");
        external.mkdirs();
        File externalFile = new File(external, "shared.bin");
        Files.write(externalFile.toPath(), new byte[1000]);
        Files.createSymbolicLink(new File(home, "Android").toPath(), external.toPath());
        Files.createSymbolicLink(new File(home, "broken").toPath(),
            new File(tmp, "walk-missing-target").toPath());
        File locked = new File(home, "locked");
        locked.mkdirs();
        Files.write(new File(locked, "secret.txt").toPath(), new byte[13]);
        locked.setReadable(false, false);
        locked.setExecutable(false, false);
        try {
            ok(ContainerOps.isInstalled(base, "debian"), "已安装判定只查固定 bash 路径");
            ok(ContainerOps.isConfigured(base, "debian"), "已配置判定只查固定标记文件");
            long size = -1;
            boolean threw = false;
            try { size = ContainerOps.dirSize(rootfs); }
            catch (Throwable t) { threw = true; }
            ok(!threw, "dirSize 遇共享存储链接/断链/无权限目录不抛 UncheckedIOException");
            ok(size == 21 || size == 34, "dirSize 不跟随 Android 链接计外部文件: " + size);

            File archive = new File(tmp, "walk-backup.tar.gz");
            Backup.Result backup = null;
            threw = false;
            try { backup = Backup.create(rootfs, archive, "debian", "2.0", null); }
            catch (Throwable t) { threw = true; }
            ok(!threw && backup != null && backup.files >= 3,
                "Backup 遍历遇链接/无权限目录不抛 UncheckedIOException");
            ok(externalFile.isFile() && externalFile.length() == 1000,
                "Backup 不跟随 Android 链接打包外部目标");

            threw = false;
            try { ContainerOps.deleteRecursively(rootfs); }
            catch (Throwable t) { threw = true; }
            ok(!threw, "deleteRecursively 遇链接/无权限目录不抛 UncheckedIOException");
            ok(externalFile.isFile() && externalFile.length() == 1000,
                "deleteRecursively 只删链接本体不删外部目标");
        } finally {
            locked.setReadable(true, false);
            locked.setExecutable(true, false);
        }

        java.nio.file.Path srcRoot = java.nio.file.Paths.get("src");
        List<String> hits = new ArrayList<>();
        String mainText = "";
        if (Files.isDirectory(srcRoot)) {
            List<Path> javaFiles = new ArrayList<>();
            Files.walkFileTree(srcRoot, new SimpleFileVisitor<Path>() {
                @Override public FileVisitResult visitFile(Path f, BasicFileAttributes attrs) {
                    if (f.toString().endsWith(".java")) javaFiles.add(f);
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFileFailed(Path f, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
            for (Path f : javaFiles) {
                String text = new String(Files.readAllBytes(f), StandardCharsets.UTF_8);
                text = text.replaceAll("(?s)/\\*.*?\\*/", " ");
                text = text.replaceAll("(?m)//.*$", " ");
                for (String bad : new String[]{"Files.walk(", "Files.find(", "Files.list("})
                    if (text.contains(bad)) hits.add(f + " 含 " + bad);
                if (f.toString().endsWith("com/linuxdesk/MainActivity.java")) mainText = text;
            }
        }
        ok(hits.isEmpty(), "生产源码无 Files.walk/find/list 迭代遍历: " + hits);
        int homeStart = mainText.indexOf("private void renderHome()");
        int homeEnd = mainText.indexOf("private String homeStatusText()", homeStart);
        String homeBlock = homeStart >= 0 && homeEnd > homeStart
            ? mainText.substring(homeStart, homeEnd) : "";
        ok(!homeBlock.contains("ContainerOps.dirSize(")
            && homeBlock.contains("updateDirSizeAsync") && mainText.contains("ContainerOps.dirSize(dir)")
            && homeBlock.contains("后台统计中"),
            "主页渲染不同步遍历 rootfs，占用后台统计");
        String ops = new String(Files.readAllBytes(
            Paths.get("src/core/com/linuxdesk/core/ContainerOps.java")), StandardCharsets.UTF_8);
        ok(ops.contains("walkFileTree") && ops.contains("visitFileFailed")
            && ops.contains("isConfigured"),
            "ContainerOps walkFileTree+visitFileFailed 防御在位");
    }

    // ---------- v2.5 稳定性加固 + 横屏 + 键栏 ----------
    static void testStability() {
        // 看门狗：退避、限频停手、稳定运行清零、落盘往返
        eq(Stability.Watchdog.backoffMs(0), 1000L, "看门狗退避 1s");
        eq(Stability.Watchdog.backoffMs(4), 16000L, "看门狗退避 16s");
        eq(Stability.Watchdog.backoffMs(9), 30000L, "看门狗退避封顶 30s");
        Stability.Watchdog w = new Stability.Watchdog();
        for (int i = 0; i < 5; i++)
            eq(w.onDeath(1000L * i, 5000, "XFCE 退出"), Stability.Decision.RESTART,
                "看门狗短命死自愈重启 " + i);
        eq(w.onDeath(9000, 5000, "XFCE 退出"), Stability.Decision.GIVE_UP,
            "看门狗连续短命死停手防死循环");
        eq(w.totalRestarts(), 5, "看门狗自愈计数");
        ok(w.chineseLine("guest 桌面").contains("自愈重启 5 次")
            && w.chineseLine("guest 桌面").contains("停手"), "看门狗中文行含次数与停手");
        w.resetConsecutive();
        eq(w.onDeath(20000, 5000, "又退"), Stability.Decision.RESTART, "手动重启清计数后可再自愈");
        Stability.Watchdog w2 = new Stability.Watchdog();
        w2.onDeath(0, 1000, "a"); w2.onDeath(1000, 1000, "b");
        eq(w2.consecutiveFailures(), 2, "看门狗连续计数");
        w2.onDeath(200000, 180000, "偶发崩溃");
        eq(w2.consecutiveFailures(), 1, "稳定运行满 2 分钟连续计数清零重计");
        Stability.Watchdog back = Stability.Watchdog.parse(w.serialize());
        eq(back.totalRestarts(), w.totalRestarts(), "看门狗落盘往返次数");
        ok(back.lastReason().contains("又退"), "看门狗落盘往返最近原因");
        // 单实例锁判定
        eq(Stability.lockDecision(false, false), Stability.LockDecision.ACQUIRE, "无锁可启动");
        eq(Stability.lockDecision(true, true), Stability.LockDecision.ALREADY_RUNNING,
            "锁主活着防双开");
        eq(Stability.lockDecision(true, false), Stability.LockDecision.STALE_TAKEOVER,
            "残留锁接管");
        // 日志轮转
        ok(!Stability.shouldRotate(1024), "小日志不轮转");
        ok(Stability.shouldRotate(Stability.MAX_LOG_BYTES + 1), "超 2MB 日志轮转");
        eq(Stability.tail("abcdef", 3), "def", "日志尾部截取");
        // 内存压力
        eq(Stability.memoryPressure(4L*1024*1024, 12L*1024*1024, false),
            Stability.Pressure.OK, "内存充足判定");
        eq(Stability.memoryPressure(1024L*1024, 12L*1024*1024, false),
            Stability.Pressure.WARN, "内存偏紧判定");
        eq(Stability.memoryPressure(200L*1024, 12L*1024*1024, false),
            Stability.Pressure.CRITICAL, "内存紧张判定");
        eq(Stability.memoryPressure(4L*1024*1024, 12L*1024*1024, true),
            Stability.Pressure.CRITICAL, "系统低内存信号判定");
        ok(Stability.memoryChinese(Stability.Pressure.CRITICAL, 200L*1024).contains("关掉其他 app"),
            "内存紧张中文提示");
        // 分辨率自动平衡：llvmpipe 高分屏降档，手动档说了算，硬件档全分辨率
        eq(Stability.effectiveScalePercent(GraphicsTier.Tier.LLVPIPE, 0, 2640, 1200), 75,
            "llvmpipe 自动平衡 2640x1200 降 75%");
        eq(Stability.effectiveScalePercent(GraphicsTier.Tier.LLVPIPE, 100, 2640, 1200), 100,
            "手动全分辨率说了算");
        eq(Stability.effectiveScalePercent(GraphicsTier.Tier.TURNIP, 0, 2640, 1200), 100,
            "硬件档自动全分辨率");
        eq(Stability.effectiveScalePercent(GraphicsTier.Tier.LLVPIPE, 0, 1280, 720), 100,
            "llvmpipe 低分屏不降");
        int[] land = X11Bridge.scaledResolution(2640, 1200,
            Stability.effectiveScalePercent(GraphicsTier.Tier.LLVPIPE, 0, 2640, 1200));
        eq(land[0], 1980, "横屏平衡分辨率宽");
        eq(land[1], 900, "横屏平衡分辨率高");
        eq(Stability.lorieDisplayScale(75), 133, "lorie displayScale 换算 75%");
        eq(Stability.lorieDisplayScale(100), 100, "lorie displayScale 换算 100%");
        // 设置往返：方向锁定/键栏默认/自动分辨率
        Settings st = new Settings();
        eq(st.resolutionScale, 0, "默认分辨率自动平衡");
        eq(st.orientationMode, "auto", "默认方向自动旋转");
        ok(st.extraKeysVisible, "默认附加键栏显示");
        st.orientationMode = "landscape"; st.extraKeysVisible = false;
        Settings stb = Settings.parse(st.serialize());
        eq(stb.orientationMode, "landscape", "方向锁定设置往返（横屏）");
        ok(!stb.extraKeysVisible, "键栏默认隐藏设置往返");
        eq(Settings.parse("orientationMode=hack\n").orientationMode, "auto", "非法方向回退自动");
        eq(Settings.parse("resolutionScale=75\n").resolutionScale, 75, "旧版手动分辨率档保留");
        // 崩溃必留痕：死亡记录格式/历史保留/退出原因中文
        String ev = CrashLog.formatEvent("guest 桌面进程退出", "com.linuxdesk", "2.5", 16, 36,
            "MTN-AN80", "XFCE 退出，被 SIGSEGV 杀死", "log line1\nlog line2", 1_700_000_000_000L);
        ok(ev.contains("阶段：guest 桌面进程退出") && ev.contains("进程：com.linuxdesk")
            && ev.contains("原因：") && ev.contains("SIGSEGV") && ev.contains("日志尾部"),
            "死亡记录含时间阶段进程原因日志尾部");
        String hist = "";
        for (int i = 0; i < 12; i++) hist = CrashLog.appendHistory(hist, "记录" + i);
        eq(CrashLog.historyCount(hist), CrashLog.MAX_HISTORY_RECORDS, "崩溃历史只保留最近 10 条");
        ok(hist.contains("记录11") && !hist.contains("记录1\n"), "崩溃历史保留最新");
        ok(CrashLog.exitReasonChinese(5).contains("native"), "native 崩溃退出原因中文");
        ok(CrashLog.exitReasonChinese(3).contains("内存"), "低内存退出原因中文");
        ok(CrashLog.isAbnormalExit(5) && CrashLog.isAbnormalExit(2)
            && !CrashLog.isAbnormalExit(1) && !CrashLog.isAbnormalExit(10),
            "异常退出判定（自行退出不记）");
        ok(CrashLog.exitCodeChinese(139).contains("SIGSEGV"), "退出码 139 判 SIGSEGV");
        ok(CrashLog.exitCodeChinese(137).contains("SIGKILL"), "退出码 137 判 SIGKILL");
        eq(CrashLog.exitCodeChinese(0), "正常退出（码 0）", "退出码 0 正常");
        // guest 脚本 v4：单实例/杀净/轮转/ICE/pm 桩/假 system bus/drisw/退出标记
        String script = GuestScripts.desktopScript();
        ok(script.contains("flock -n 9"), "桌面脚本单实例 flock 锁");
        ok(script.contains("已有桌面在跑"), "桌面脚本双开中文拒绝");
        ok(script.contains("pkill -f 'xfce4-session"), "桌面脚本启动前杀净孤儿");
        ok(script.contains("linuxdesk-desktop.log.1"), "桌面脚本日志轮转");
        ok(script.contains("mkdir -p /tmp/.ICE-unix") && script.contains("chmod 1777 /tmp/.ICE-unix"),
            "桌面脚本 ICE-unix 预建 1777");
        ok(script.contains("pm-is-supported"), "桌面脚本 pm-is-supported 桩自愈");
        ok(GuestScripts.pmIsSupportedStub().contains("exit 1"), "pm 桩报不支持休眠");
        ok(script.contains("DBUS_SYSTEM_BUS_ADDRESS") && script.contains("linuxdesk-system-bus"),
            "桌面脚本假 system bus 承接 systemd 警告");
        ok(script.contains("LIBGL_DRIVERS_PATH") && script.contains("drisw 警告无害"),
            "llvmpipe glx drisw 无害化");
        ok(script.contains("linuxdesk-desktop.exit"), "桌面脚本退出标记落盘");
        ok(script.contains("wait $child"), "桌面脚本父进程留守记退出码");
        ok(Arrays.stream(SetupPipeline.FIXES).anyMatch(f -> f.id.equals("stability-v4")),
            "FIXES 含 stability-v4 迁移（已装系统自动应用）");
        ok(GuestScripts.fixAction("stability-v4").contains("单实例锁"), "FIXES 13 动作说明");
        // 已知警告分类
        String warnLog = "/tmp/.ICE-unix should be owned by root\n"
            + "pm-is-supported: not found\nFailed to connect to bus: systemd\n"
            + "glx: failed to create drisw screen\nAnother desktop manager is already running\n";
        eq(Stability.classifyGuestWarnings(warnLog).size(), 5, "五类已知警告全分类");
        ok(Stability.classifyGuestWarnings(warnLog).toString().contains("无害"),
            "已知警告明示无害/已处理");
        eq(Stability.classifyGuestWarnings("正常日志").size(), 0, "正常日志不误报警告");
        // 音频自愈冷却
        AudioSupervisor sup2 = new AudioSupervisor();
        for (int i = 0; i < 8; i++) { sup2.onStarted(i * 1000L); sup2.onExited(i * 1000L + 500); }
        ok(sup2.giveUp(), "音频连续失败停手");
        ok(sup2.restartAnomaly(), "音频重启计数异常判定");
        eq(sup2.totalRestarts(), 8, "音频累计自愈计数");
        ok(!sup2.cooldownExpired(60_000), "音频冷却未满不重试");
        ok(sup2.cooldownExpired(8_000 + AudioSupervisor.COOLDOWN_MS), "音频冷却满自动再试");
        sup2.resetAfterCooldown();
        ok(!sup2.giveUp(), "音频冷却后清零自愈");
        // 稳定性自检报告
        Stability.Inputs in = new Stability.Inputs();
        in.xSocketReady = true; in.xHeartbeatAgeSec = 3;
        in.guestAlive = true; in.guestProcessCount = 6;
        in.viewConnected = true; in.audioRunning = true; in.audioRestarts = 2;
        in.memAvailKb = 4L*1024*1024; in.memTotalKb = 12L*1024*1024;
        in.freeBytes = 20L << 30; in.batteryWhitelisted = true;
        in.guestWatchdogLine = w.chineseLine("guest 桌面");
        String rep = Stability.stabilityReport(in);
        ok(rep.contains("稳定性自检") && rep.contains("X server") && rep.contains("结论：全部正常"),
            "稳定性自检全正常结论");
        in.xSocketReady = false; in.crashRecordCount = 3;
        String rep2 = Stability.stabilityReport(in);
        ok(rep2.contains("有 1 项异常") && rep2.contains("崩溃/死亡记录"),
            "稳定性自检异常结论+崩溃记录提示");
        // X server stalled 分级自愈判定
        eq(Stability.stallDecision(true, 1000), Stability.Stall.OK, "心跳正常不判卡死");
        eq(Stability.stallDecision(false, 60000), Stability.Stall.OK, "未连接不判卡死");
        eq(Stability.stallDecision(true, 5000), Stability.Stall.SOFT_RECOVER, "心跳超时 5 秒软恢复");
        eq(Stability.stallDecision(true, 15000), Stability.Stall.HARD_RECONNECT, "心跳超时 15 秒硬重连");
        ok(Stability.stallChinese(Stability.Stall.SOFT_RECOVER).contains("自动恢复"),
            "stalled 中文提示替代英文 toast");
        ok(Stability.magicOsGuide().contains("MagicOS") && Stability.magicOsGuide().contains("后台活动"),
            "MagicOS 保活引导齐全");
    }
}
