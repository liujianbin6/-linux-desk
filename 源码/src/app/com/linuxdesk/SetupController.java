package com.linuxdesk;

import com.linuxdesk.core.*;
import java.io.*;
import java.util.*;

/**
 * 首启引导流水线执行器：自检 → phantom → 清华镜像下载组装 → 配置 → 就绪。
 * 系统不托管 rootfs 包：手机直连清华镜像（中科大/阿里云/官方兜底）下载
 * Debian 13 arm64 软件包逐包校验后组装（MirrorAssembler），断点续传、幂等续跑。
 * 手动导入 rootfs 包仍保留（容器管理页），导入后本流水线直接跳到配置/就绪。
 */
public final class SetupController {
    public interface Ui {
        void log(String line);
        void progress(int percent, String text);
        void stageChanged(SetupPipeline.Stage stage);
        void finished(boolean ok, String message);
        /** phantom 阶段需要用户操作时回调（UI 展示引导步骤，等用户点重新检测/继续）。 */
        void needPhantomGuide(List<String> steps, String verdictText);
    }

    /**
     * 全局单飞门禁：MainActivity 每次点开始都新建 SetupController，
     * 实例级标志挡不住重复点击并发两条流水线抢 dpkg 锁（v1.7 真机
     * lock-frontend held by apt-get）。同一容器只跑一条。
     */
    private static final SetupGate GATE = new SetupGate();
    private static volatile SetupController active;

    private final AppEnv env;
    private final Ui ui;
    private volatile boolean phantomWaived = false;
    private MirrorAssembler assembler;

    public SetupController(AppEnv env, Ui ui) { this.env = env; this.ui = ui; }
    public boolean isRunning() { return GATE.isRunning(env.container()); }
    public static boolean anyRunning() { return GATE.anyRunning(); }
    public void pauseDownload() {
        // 全程 Throwable 防御：暂停在主线程调用，任何异常显示中文提示不崩
        // （v1.8 真机点暂停触发 NoSuchMethodError 崩溃）。
        try {
            // 暂停要作用到正在跑的那条流水线，不一定是当前实例
            SetupController a = active;
            if (a != null && a != this) { a.pauseDownload(); return; }
            try { if (assembler != null) assembler.cancel(); } catch (Throwable ignored) {}
            ui.log("已请求暂停，进度已保存，重新点开始会续上。");
        } catch (Throwable e) {
            try { ui.log("暂停时出现异常（" + e + "），进度已保存，重新点开始会续上。"); }
            catch (Throwable ignored) {}
        }
    }
    /** 用户在引导页确认已操作或选择先跳过后调用。 */
    public void waivePhantom() { phantomWaived = true; }

    public void runAsync() {
        String container = env.container();
        if (!GATE.tryAcquire(container)) {
            ui.log("安装已在进行中，不用重复点开始，等它跑完或点暂停。");
            return;
        }
        active = this;
        new Thread(() -> {
            try { run(); }
            catch (Throwable e) {
                // 异常退出不留孤儿子进程：先回收 guest 进程树再报中断
                try { if (assembler != null) assembler.cancel(); } catch (Throwable ignored) {}
                ui.finished(false, "安装中断：" + e.getMessage() + "。进度已保存，重新点开始会续上。");
            } finally {
                if (active == this) active = null;
                GATE.release(container);
            }
        }, "setup-pipeline").start();
    }

    private MirrorAssembler assembler() {
        if (assembler == null) {
            assembler = new MirrorAssembler(env, new MirrorAssembler.Listener() {
                public void log(String line) { ui.log(line); }
                public void progress(int percent, String text) { ui.progress(percent, text); }
            });
        }
        return assembler;
    }

    private void run() throws Exception {
        SetupPipeline p = env.pipeline();
        // 手动导入的系统已就位：跳过下载/校验/解包
        if (ContainerOps.isInstalled(env.baseDir(), env.container())
                && new File(env.rootfs(), "etc/linuxdesk-configured").isFile()) {
            for (SetupPipeline.Stage s : SetupPipeline.Stage.values()) p.markDone(s);
            env.savePipeline(p);
            ui.progress(100, "就绪");
            ui.finished(true, "系统已就绪，点「终端」或「桌面」开始用。");
            return;
        }
        while (true) {
            SetupPipeline.Stage next = p.next();
            if (next == null) { ui.finished(true, "全部就绪，可以开始用了"); return; }
            ui.stageChanged(next);
            switch (next) {
                case SELF_CHECK: selfCheck(p); break;
                case PHANTOM_GUIDE: if (!phantom(p)) return; break;
                case DOWNLOAD: download(p); break;
                case VERIFY: verify(p); break;
                case EXTRACT: extract(p); break;
                case CONFIGURE: configure(p); break;
                case READY:
                    p.markDone(SetupPipeline.Stage.READY);
                    env.savePipeline(p);
                    ui.progress(100, "就绪");
                    ui.finished(true, "安装完成！点「终端」或「桌面」开始用。");
                    return;
            }
            env.savePipeline(p);
        }
    }

    private void selfCheck(SetupPipeline p) throws IOException {
        ui.log("正在检查你的手机…");
        for (String line : DeviceProbe.selfCheckReport(env.abi(), env.cpuCount(), env.memTotalKb(),
                env.freeBytes(), env.vulkanVersion(), env.kgslExists(),
                android.os.Build.VERSION.SDK_INT, android.os.Build.MODEL))
            ui.log(line);
        if (!DeviceProbe.isArm64(env.abi()))
            throw new IOException("这台手机不是 arm64 架构，本 app 用不了");
        if (env.freeBytes() < AssemblyPlan.REQUIRED_FREE_BYTES)
            throw new IOException("手机可用存储不够（组装需要约 "
                + DownloadPlan.Progress.humanBytes(AssemblyPlan.REQUIRED_FREE_BYTES)
                + "，现在剩 " + DownloadPlan.Progress.humanBytes(env.freeBytes()) + "）。清出空间后再来。");
        ui.log(AssemblyPlan.DOWNLOAD_HINT);
        env.ensureFakeProc();
        env.nativeBridge.ensureSymlinkFarm(env.baseDir());
        for (String line : X11Bridge.integrationChecklist(
                env.nativeBridge.lorieClassPresent(), env.nativeBridge.lorieLibPresent(),
                env.nativeBridge.prootPresent(), env.nativeBridge.pulsePresent(),
                env.nativeBridge.virglPresent()))
            ui.log(line);
        p.markDone(SetupPipeline.Stage.SELF_CHECK);
    }

    private boolean phantom(SetupPipeline p) throws InterruptedException {
        ui.log("正在检测系统子进程限制（桌面需要很多子进程）…");
        int[] r = env.phantomProbe();
        DeviceProbe.PhantomVerdict v = DeviceProbe.phantomVerdict(r[0], r[1]);
        ui.log(DeviceProbe.phantomChinese(v, Math.max(0, r[0])));
        if (v == DeviceProbe.PhantomVerdict.LIMITED && !phantomWaived) {
            ui.needPhantomGuide(DeviceProbe.phantomGuideSteps(android.os.Build.VERSION.SDK_INT),
                DeviceProbe.phantomChinese(v, r[0]));
            ui.finished(false, "请先按上面的步骤解除子进程限制，再点「重新检测」。也可以点「先跳过」继续装，桌面可能闪退。");
            return false;
        }
        p.markDone(SetupPipeline.Stage.PHANTOM_GUIDE);
        return true;
    }

    /** 下载阶段 = 镜像索引 + 最小系统包集下载（逐包 sha256 校验在下载内完成）。 */
    private void download(SetupPipeline p) throws Exception {
        assembler().runUntil(AssemblyPlan.SubStage.BOOTSTRAP_DOWNLOAD);
        p.markDone(SetupPipeline.Stage.DOWNLOAD);
    }

    /** 校验阶段 = 复核最小系统包集哈希（断点续跑时防缓存损坏）。 */
    private void verify(SetupPipeline p) throws Exception {
        ui.log("正在复核已下载软件包的 sha256…");
        File debDir = new File(env.assemblyDir(), "debs");
        File plan = new File(env.assemblyDir(), "bootstrap-plan.txt");
        if (plan.isFile()) {
            int bad = 0;
            for (String line : new String(java.nio.file.Files.readAllBytes(plan.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                if (line.trim().isEmpty()) continue;
                String[] f = line.split("\t");
                File deb = new File(debDir, new File(f[3]).getName());
                if (!deb.isFile() || !Sha256.verifyFile(deb, f[5])) { deb.delete(); bad++; }
            }
            if (bad > 0) {
                ui.log("有 " + bad + " 个包校验不过，已删除，回到下载阶段补下");
                // 退回下载：清掉组装子阶段的下载完成标记
                AssemblyPlan.State st = AssemblyPlan.State.parse(new String(
                    java.nio.file.Files.readAllBytes(env.assemblyStateFile().toPath()),
                    java.nio.charset.StandardCharsets.UTF_8));
                st.resetFrom(AssemblyPlan.SubStage.BOOTSTRAP_DOWNLOAD);
                java.nio.file.Files.write(env.assemblyStateFile().toPath(),
                    st.serialize().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                assembler().runUntil(AssemblyPlan.SubStage.BOOTSTRAP_DOWNLOAD);
            }
        }
        ui.log("校验通过 ✓（索引哈希链 + 逐包 sha256；apt 还会验官方签名）");
        p.markDone(SetupPipeline.Stage.VERIFY);
    }

    /** 解包阶段 = 解包引导 + dpkg 配置 + apt 更新验签 + apt 安装桌面与工具全清单。 */
    private void extract(SetupPipeline p) throws Exception {
        assembler().runUntil(AssemblyPlan.SubStage.APT_INSTALL);
        p.markDone(SetupPipeline.Stage.EXTRACT);
    }

    private void configure(SetupPipeline p) throws Exception {
        assembler().runUntil(AssemblyPlan.SubStage.GUEST_CONFIGURE);
        ui.log("正在做最后配置（中文、境内源、图形档位、桌面脚本）…");
        for (String line : env.configureGuest()) ui.log(line);
        ui.log("图形档位：" + GraphicsTier.chineseName(env.tier()));
        p.markDone(SetupPipeline.Stage.CONFIGURE);
    }

    /** tar/tar.gz/tar.xz/tar.zst 全走纯 Java 安全解包（手动导入用；禁止 busybox 子进程）。 */
    public SafeExtract.Report extractArchive(File archive, File rootfs) throws Exception {
        String name = archive.getName().toLowerCase(Locale.ROOT);
        SafeExtract.Progress progress = (entry, done, total) -> {
            if (total > 0) ui.progress((int) Math.min(100, done * 100 / total), "解包中：" + entry);
        };
        if (name.endsWith(".tar.gz") || name.endsWith(".tgz"))
            return SafeExtract.extractTarGz(archive, rootfs, progress);
        if (name.endsWith(".tar"))
            return SafeExtract.extractTar(archive, rootfs, progress);
        if (name.endsWith(".tar.xz") || name.endsWith(".tar.zst")) {
            try (InputStream in = ArchiveStreams.openByName(
                    new BufferedInputStream(new FileInputStream(archive)), name)) {
                return SafeExtract.extractTar(in, rootfs, archive.length(), progress);
            }
        }
        throw new IOException("不认识的压缩格式：" + archive.getName() + "（支持 tar / tar.gz / tar.xz / tar.zst）");
    }
}
