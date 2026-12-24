package com.linuxdesk;

import com.linuxdesk.core.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.util.zip.GZIPInputStream;

/**
 * 首启设备端组装器（清华镜像为主，不托管 rootfs 包）：
 * 探测线路 -> 下载索引（InRelease 哈希校验）-> 下载最小系统包集（sha256 必验）
 * -> 解包引导 dpkg -> proot 内 apt-get update（apt 验签）+ install 全清单
 * -> guest 配置。子阶段幂等落盘，中断续跑；下载断点续传；可暂停。
 */
public final class MirrorAssembler {
    public interface Listener {
        void log(String line);
        void progress(int percent, String text);
    }

    private final AppEnv env;
    private final Listener ui;
    private final Downloader downloader = new Downloader();
    private volatile boolean cancelled = false;
    private volatile Process guestProcess;
    private List<DebianMirror.Line> lineOrder = Arrays.asList(DebianMirror.LINES);
    private List<DebianIndex.Pkg> bootstrapPkgs;
    private long bootstrapBytes = 0;

    public MirrorAssembler(AppEnv env, Listener ui) { this.env = env; this.ui = ui; }

    public void cancel() {
        cancelled = true;
        try { downloader.cancel(); } catch (Throwable ignored) {}
        Process p = guestProcess;
        // 终止整个 guest 进程组：只杀 proot 父进程的话 apt-get/dpkg 成孤儿
        // 继续占 dpkg 锁（v1.7 真机 lock-frontend held by apt-get 31366）
        // 全程 Throwable 防御：暂停按钮在主线程调用，任何 Error 都不许崩
        // （v1.8 真机 Process#pid NoSuchMethodError 点暂停即崩）。
        if (p != null) {
            try { killGuestTree(p); } catch (Throwable ignored) {}
        }
    }

    /**
     * 取子进程 pid（Android 实现）：java.lang.Process#pid 是桌面 Java 9 API，
     * Android 没有此方法（v1.8 真机 NoSuchMethodError）。Android 的
     * ProcessImpl 有 private int pid 字段，反射取；取不到返回 -1，调用方降级。
     */
    static int processPid(Process proc) {
        if (proc == null) return -1;
        try {
            java.lang.reflect.Field f = proc.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            return f.getInt(proc);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private File indexDir() { File f = new File(env.assemblyDir(), "index"); f.mkdirs(); return f; }
    private File debDir() { File f = new File(env.assemblyDir(), "debs"); f.mkdirs(); return f; }

    private AssemblyPlan.State loadState() {
        try {
            File f = env.assemblyStateFile();
            if (f.isFile())
                return AssemblyPlan.State.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (IOException ignored) {}
        return new AssemblyPlan.State();
    }
    private void saveState(AssemblyPlan.State st) {
        try {
            File f = env.assemblyStateFile();
            f.getParentFile().mkdirs();
            Files.write(f.toPath(), st.serialize().getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {}
    }

    /** 同步执行全部子阶段（调用方放后台线程）。 */
    public void run() throws Exception { runUntil(null); }

    /** 执行到指定子阶段（含）为止；until=null 全部。已完成子阶段跳过（幂等续跑）。 */
    public void runUntil(AssemblyPlan.SubStage until) throws Exception {
        AssemblyPlan.State state = loadState();
        while (true) {
            if (cancelled) throw new IOException("已暂停安装，下次打开会从断点继续");
            AssemblyPlan.SubStage next = state.next();
            if (next == null) return;
            // 续跑一致性：状态说索引更新过、磁盘上 lists 却是空的（v1.4 假成功），
            // 退回 APT_UPDATE 重跑，不带着空索引进 install。
            if (next == AssemblyPlan.SubStage.APT_INSTALL && !aptListsPresent()) {
                ui.log("检测到软件包索引为空，重新更新软件源…");
                state.resetFrom(AssemblyPlan.SubStage.APT_UPDATE);
                saveState(state);
                continue;
            }
            ui.log("正在" + next.chinese + "…");
            switch (next) {
                case INDEX: stageIndex(); break;
                case BOOTSTRAP_DOWNLOAD: stageBootstrapDownload(); break;
                case BOOTSTRAP_EXTRACT: stageBootstrapExtract(); break;
                case BOOTSTRAP_CONFIGURE: stageBootstrapConfigure(); break;
                case APT_UPDATE: stageAptUpdate(); break;
                case APT_INSTALL: stageAptInstall(); break;
                case GUEST_CONFIGURE: stageGuestConfigure(); break;
            }
            state.markDone(next);
            saveState(state);
            ui.progress(next.progressEnd, next.chinese + "完成");
            if (next == until) return;
        }
    }

    // ---------- 线路探测 ----------
    private void probeLines() {
        ui.log("正在测试镜像线路（清华为主）…");
        Map<DebianMirror.Line, Long> results = new ConcurrentHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(DebianMirror.LINES.length);
        List<Future<?>> futures = new ArrayList<>();
        for (DebianMirror.Line line : DebianMirror.LINES) {
            futures.add(pool.submit(() -> {
                long start = System.currentTimeMillis();
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL(line.inReleaseUrl("trixie")).openConnection();
                    c.setConnectTimeout(6000); c.setReadTimeout(6000);
                    c.setRequestProperty("Range", "bytes=0-1023");
                    c.setRequestProperty("User-Agent", "LinuxDesk/2.5 (Android)");
                    int code = c.getResponseCode();
                    results.put(line, (code == 200 || code == 206)
                        ? System.currentTimeMillis() - start : -1L);
                } catch (Exception e) {
                    results.put(line, -1L);
                } finally { if (c != null) c.disconnect(); }
            }));
        }
        for (Future<?> f : futures) {
            try { f.get(8, TimeUnit.SECONDS); } catch (Exception ignored) {}
        }
        pool.shutdownNow();
        lineOrder = DebianMirror.orderByProbe(results);
        for (DebianMirror.Line l : lineOrder) {
            Long ms = results.get(l);
            ui.log("线路 " + l.name + "：" + (ms != null && ms >= 0 ? ms + " ms" : "未响应（兜底）"));
        }
        ui.log("主线路：" + lineOrder.get(0).name);
    }

    // ---------- 下载工具 ----------
    private void downloadFile(String suite, String relativePath, File dest, long size,
                              long aggregateDone, long aggregateTotal, String label) throws IOException {
        List<DownloadPlan.Mirror> mirrors = DebianMirror.mirrorsFor(lineOrder, suite, relativePath);
        final String[] err = {""};
        final boolean[] ok = {false};
        downloader.downloadOrdered(mirrors, dest, size, new Downloader.Callback() {
            public void onLog(String line) { /* 多文件时不刷屏 */ }
            public void onProgress(long done, long total, long bps, String mirror) {
                long aggDone = aggregateDone + Math.min(done, size > 0 ? size : done);
                DownloadPlan.Progress pr = new DownloadPlan.Progress(aggDone, aggregateTotal);
                ui.progress(pr.percent(), label + "（" + mirror + "）" + pr.describe(bps));
            }
            public void onDone(File f) { ok[0] = true; }
            public void onError(String reason) { err[0] = reason; }
        });
        if (!ok[0]) throw new IOException(label + "下载失败：" + err[0]);
    }

    // ---------- INDEX ----------
    private void stageIndex() throws Exception {
        probeLines();
        // 先下各 suite 的 InRelease（哈希链第一环），再下 Packages.gz 并逐项验哈希
        Map<String, Map<String, String[]>> inReleaseSha = new HashMap<>();
        for (String suite : DebianMirror.SUITES) {
            File dest = new File(indexDir(), suite + ".InRelease");
            downloadFile(suite, "dists/" + suite + "/InRelease", dest, -1, 0, 0, "下载索引签名");
            try (BufferedReader in = Files.newBufferedReader(dest.toPath(), StandardCharsets.UTF_8)) {
                inReleaseSha.put(suite, DebianIndex.parseInReleaseSha256(in));
            }
        }
        Map<String, DebianIndex.Pkg> indexByName = new HashMap<>();
        int indexStanzas = 0;
        int totalFiles = DebianMirror.SUITES.length * DebianMirror.COMPONENTS.length;
        int doneFiles = 0;
        for (String suite : DebianMirror.SUITES) {
            for (String component : DebianMirror.COMPONENTS) {
                String rel = "dists/" + suite + "/" + component + "/binary-arm64/Packages.gz";
                String indexRel = component + "/binary-arm64/Packages.gz";
                String[] rec = inReleaseSha.get(suite).get(indexRel);
                File dest = new File(indexDir(), suite + "-" + component + "-Packages.gz");
                if (rec == null) {
                    ui.log("索引 " + suite + "/" + component + " 无登记，跳过");
                    doneFiles++;
                    continue;
                }
                long size = Long.parseLong(rec[1]);
                downloadFile(suite, rel, dest, size, doneFiles, totalFiles, "下载软件包索引");
                String actualSha = Sha256.ofFile(dest);
                if (!DebianIndex.verifyIndexHash(inReleaseSha.get(suite), indexRel, actualSha, dest.length())) {
                    dest.delete();
                    throw new IOException("索引校验失败（" + suite + "/" + component
                        + "），文件已删除，重新开始会换线路重下");
                }
                // 流式解析：56MB 级索引禁止整文件入内存（v1.2 真机 OOM 教训）
                try (BufferedReader in = new BufferedReader(new InputStreamReader(
                        new GZIPInputStream(new BufferedInputStream(new FileInputStream(dest))),
                        StandardCharsets.UTF_8), 1 << 16)) {
                    indexStanzas += DebianIndex.parsePackages(in, suite, component, indexByName);
                }
                doneFiles++;
                ui.progress(AssemblyPlan.SubStage.INDEX.progressEnd * doneFiles / totalFiles,
                    "下载软件包索引 " + doneFiles + "/" + totalFiles);
            }
        }
        ui.log("索引就绪，共 " + indexStanzas + " 个软件包条目（去重后 " + indexByName.size() + "），哈希校验全过");
        DebianIndex.Closure closure = DebianIndex.resolveClosure(new ArrayList<>(indexByName.values()),
            Arrays.asList(AssemblyPlan.BOOTSTRAP_SEEDS));
        if (!closure.missing.isEmpty())
            throw new IOException("最小系统依赖缺失：" + String.join("、", closure.missing));
        bootstrapPkgs = closure.ordered;
        bootstrapBytes = closure.totalDownloadBytes;
        // 落盘组装计划，续跑时免重解析索引
        StringBuilder plan = new StringBuilder();
        for (DebianIndex.Pkg p : bootstrapPkgs) {
            plan.append(p.name).append('\t').append(p.version).append('\t').append(p.suite)
                .append('\t').append(p.filename).append('\t').append(p.size)
                .append('\t').append(p.sha256).append('\n');
        }
        Files.write(new File(env.assemblyDir(), "bootstrap-plan.txt").toPath(),
            plan.toString().getBytes(StandardCharsets.UTF_8));
        ui.log("最小系统 " + bootstrapPkgs.size() + " 个包，约 "
            + DownloadPlan.Progress.humanBytes(bootstrapBytes));
    }

    private void ensurePlan() throws IOException {
        if (bootstrapPkgs != null) return;
        File plan = new File(env.assemblyDir(), "bootstrap-plan.txt");
        if (!plan.isFile()) throw new IOException("组装计划丢失，请重新开始安装");
        bootstrapPkgs = new ArrayList<>();
        bootstrapBytes = 0;
        try (BufferedReader br = Files.newBufferedReader(plan.toPath(), StandardCharsets.UTF_8)) {
          String line;
          while ((line = br.readLine()) != null) {
            if (line.trim().isEmpty()) continue;
            String[] f = line.split("\t");
            DebianIndex.Pkg p = new DebianIndex.Pkg();
            p.name = f[0]; p.version = f[1]; p.suite = f[2]; p.filename = f[3];
            p.size = Long.parseLong(f[4]); p.sha256 = f[5];
            bootstrapPkgs.add(p);
            bootstrapBytes += p.size;
          }
        }
        probeLines();
    }

    // ---------- BOOTSTRAP_DOWNLOAD ----------
    private void stageBootstrapDownload() throws Exception {
        ensurePlan();
        long done = 0;
        int i = 0;
        for (DebianIndex.Pkg p : bootstrapPkgs) {
            if (cancelled) throw new IOException("已暂停安装，下次打开会从断点继续");
            i++;
            File dest = new File(debDir(), new File(p.filename).getName());
            if (dest.isFile() && dest.length() == p.size && Sha256.verifyFile(dest, p.sha256)) {
                done += p.size;
                continue;
            }
            downloadFile(p.suite, p.filename, dest, p.size, done, bootstrapBytes,
                "下载最小系统 " + i + "/" + bootstrapPkgs.size() + " " + p.name);
            if (!Sha256.verifyFile(dest, p.sha256)) {
                dest.delete();
                throw new IOException("软件包校验失败（" + p.name + "），已删除，重新开始会换线路重下");
            }
            done += p.size;
        }
        ui.log("最小系统下载完成，逐包 sha256 校验全过");
    }

    // ---------- BOOTSTRAP_EXTRACT ----------
    private void stageBootstrapExtract() throws Exception {
        ensurePlan();
        File rootfs = env.rootfs();
        rootfs.mkdirs();
        // 标准目录先行（base-files 配置需要）
        for (String d : new String[]{"proc", "sys", "dev/pts", "dev/shm", "run", "tmp", "etc",
                "var/lib/dpkg/info", "var/lib/dpkg/updates", "var/cache/apt/archives/partial",
                "var/lib/apt/lists/partial", "root", "home", "usr/local/bin", "usr/local/lib",
                "usr/local/share", "var/local", "srv", "opt", "media", "mnt", "android", "public"})
            new File(rootfs, d).mkdirs();
        new File(rootfs, "tmp").setExecutable(true, false);

        List<String> stanzas = new ArrayList<>();
        int i = 0;
        for (DebianIndex.Pkg p : bootstrapPkgs) {
            if (cancelled) throw new IOException("已暂停安装，下次打开会从断点继续");
            i++;
            File deb = new File(debDir(), new File(p.filename).getName());
            Map<String, byte[]> controlFiles = null;
            // 解析失败先怀疑缓存包损坏/下载截断：删包换线路重下（sha 必验）再试一次，
            // 还失败才报错，并带成员清单与已找到的 control 文件名，方便定位。
            for (int attempt = 0; attempt < 2 && controlFiles == null; attempt++) {
                try {
                    controlFiles = extractOnePackage(p, deb, rootfs, stanzas);
                } catch (IOException e) {
                    if (attempt == 1) throw e;
                    ui.log(p.name + " 解包异常（" + e.getMessage() + "），删除缓存包换线路重下重试…");
                    deb.delete();
                    downloadFile(p.suite, p.filename, deb, p.size, 0, bootstrapBytes,
                        "重下最小系统 " + p.name);
                    if (!Sha256.verifyFile(deb, p.sha256)) {
                        deb.delete();
                        throw new IOException("软件包校验失败（" + p.name + "），已删除，重新开始会换线路重下");
                    }
                }
            }
            ui.progress(AssemblyPlan.SubStage.BOOTSTRAP_DOWNLOAD.progressEnd
                    + (AssemblyPlan.SubStage.BOOTSTRAP_EXTRACT.progressEnd
                    - AssemblyPlan.SubStage.BOOTSTRAP_DOWNLOAD.progressEnd) * i / bootstrapPkgs.size(),
                "解包最小系统 " + i + "/" + bootstrapPkgs.size() + " " + p.name);
        }
        // dpkg 状态库
        File dpkgDir = new File(rootfs, "var/lib/dpkg");
        Files.write(new File(dpkgDir, "status").toPath(),
            (String.join("\n\n", stanzas) + "\n").getBytes(StandardCharsets.UTF_8));
        new File(dpkgDir, "status-old").createNewFile();
        new File(dpkgDir, "available").createNewFile();
        seedSystemFiles(rootfs);
        if (!new File(rootfs, "usr/bin/dpkg").exists() && !new File(rootfs, "bin/dpkg").exists())
            throw new IOException("最小系统解包后没找到 dpkg，组装中断");
        ui.log("最小系统解包完成");
    }

    /** 解单个 deb：control 落 dpkg info + status stanza，data 安全解包进 rootfs。 */
    private Map<String, byte[]> extractOnePackage(DebianIndex.Pkg p, File deb, File rootfs,
                                                  List<String> stanzas) throws IOException {
        List<DebPackage.Member> members = DebPackage.listMembers(deb);
        DebPackage.Member data = DebPackage.findMember(members, "data.tar");
        DebPackage.Member control = DebPackage.findMember(members, "control.tar");
        if (data == null || control == null) {
            StringBuilder names = new StringBuilder();
            for (DebPackage.Member m : members) names.append(m.name).append(' ');
            throw new IOException("软件包结构损坏：" + p.name + "（成员：" + names.toString().trim() + "）");
        }
        Map<String, byte[]> controlFiles;
        try (InputStream tar = decompress(deb, control)) {
            controlFiles = DebPackage.readControlTar(tar);
        }
        byte[] controlText = controlFiles.get("control");
        if (controlText == null)
            throw new IOException("软件包缺 control：" + p.name + "（" + control.name
                + "，已找到：" + String.join("、", controlFiles.keySet()) + "）");
        File infoDir = new File(rootfs, "var/lib/dpkg/info");
        for (String infoName : DebPackage.INFO_FILES) {
            byte[] content = controlFiles.get(infoName);
            if (content == null) continue;
            File dest = new File(infoDir, p.name + "." + infoName);
            Files.write(dest.toPath(), content);
            if (DebPackage.isMaintainerScript(infoName)) dest.setExecutable(true, false);
        }
        new File(infoDir, p.name + ".list").createNewFile();
        stanzas.add(DebPackage.statusStanza(new String(controlText, StandardCharsets.UTF_8)));
        try (InputStream tar = decompress(deb, data)) {
            SafeExtract.extractTar(tar, rootfs, data.size, null);
        }
        return controlFiles;
    }

    /** dpkg 配置前必须就位的系统文件（debootstrap 第一阶段同款动作）。 */
    private void seedSystemFiles(File rootfs) throws IOException {
        // /etc/passwd 与 /etc/group：从 base-passwd 的 master 文件种（否则 base-files 配置 chown 失败）
        seedFromMaster(rootfs, "usr/share/base-passwd/passwd.master", "etc/passwd");
        seedFromMaster(rootfs, "usr/share/base-passwd/group.master", "etc/group");
        File shadow = new File(rootfs, "etc/shadow");
        if (!shadow.isFile()) { shadow.createNewFile(); shadow.setReadable(false, false); }
        File gshadow = new File(rootfs, "etc/gshadow");
        if (!gshadow.isFile()) gshadow.createNewFile();
        env.writeGuest(rootfs, "etc/resolv.conf", GuestScripts.resolvConf(), false);
        env.writeGuest(rootfs, "usr/sbin/policy-rc.d", "#!/bin/sh\nexit 101\n", true);
        writeAptConf(rootfs);
        // dpkg 架构文件：解包引导不生成，写死 arm64 让 apt 架构判定无歧义
        env.writeGuest(rootfs, "var/lib/dpkg/arch", "arm64\n", false);
        env.writeGuest(rootfs, "etc/dpkg/dpkg.cfg.d/99linuxdesk-excludes",
            "path-exclude=/usr/share/locale/*\n"
            + "path-include=/usr/share/locale/zh_CN/*\n"
            + "path-include=/usr/share/locale/en/*\n"
            + "path-include=/usr/share/locale/locale.alias\n", false);
        writeSourcesList(rootfs, lineOrder.get(0));
        seedCaBundle(rootfs);
        File machineId = new File(rootfs, "etc/machine-id");
        if (!machineId.isFile()) machineId.createNewFile();
    }
    private void seedFromMaster(File rootfs, String masterRel, String destRel) throws IOException {
        File master = new File(rootfs, masterRel);
        File dest = new File(rootfs, destRel);
        if (master.isFile() && !dest.isFile()) {
            dest.getParentFile().mkdirs();
            Files.copy(master.toPath(), dest.toPath());
        }
    }
    /** apt 配置（覆盖写，续跑时修正已装 guest 里的旧配置）。 */
    private void writeAptConf(File rootfs) throws IOException {
        env.writeGuest(rootfs, "etc/apt/apt.conf.d/99linuxdesk",
            "// proot 假 root 下 apt 沙箱 setuid 不可靠，固定用 root 跑下载子进程\n"
            + "APT::Sandbox::User \"root\";\n"
            + "Acquire::Languages \"zh_CN en\";\n"
            + "Acquire::Retries \"3\";\n"
            // apt https 显式指定 CA 束路径，不依赖 openssl 默认路径/符号链接
            // （v1.5 真机 https 全线 certificate verify failed）
            + "Acquire::https::CaInfo \"/etc/ssl/certs/ca-certificates.crt\";\n"
            // 任一索引拉取失败即报错退出，禁止把空索引当更新成功（v1.4 教训）
            + "APT::Update::Error-Mode \"any\";\n"
            // 撞 dpkg 锁等释放（残留清理在宿主侧先行；等不到也不许秒中断）
            + "DPkg::Lock::Timeout \"" + AptLock.LOCK_TIMEOUT_SECONDS + "\";\n", false);
    }
    /** 宿主侧 lists 统计：*_Packages 文件数与总字节（门禁大小达标判定）。 */
    private long[] aptListsStats() {
        File lists = new File(env.rootfs(), "var/lib/apt/lists");
        File[] files = lists.listFiles();
        long count = 0, bytes = 0;
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && f.getName().endsWith("_Packages")) {
                    count++;
                    bytes += f.length();
                }
            }
        }
        return new long[]{count, bytes};
    }
    private boolean aptListsPresent() {
        long[] st = aptListsStats();
        return AssemblyPlan.aptListsUsable((int) st[0], st[1]);
    }
    private String aptListsText() {
        long[] st = aptListsStats();
        return "lists " + st[0] + " 个 Packages 文件、共 "
            + DownloadPlan.Progress.humanBytes(st[1]);
    }
    /**
     * 宿主侧补 awk 链接：mawk 在最小系统种子清单，但真机 /usr/bin/awk
     * 替代链接未生效（v1.6 门禁 awk: command not found）。mawk 本体在就
     * 直接种相对链接；本体不在返回 false，待索引有效后 apt 补装 mawk。
     */
    private boolean ensureAwkLink() {
        File bin = new File(env.rootfs(), "usr/bin");
        File awk = new File(bin, "awk");
        if (awk.exists()) return true;
        File mawk = new File(bin, "mawk");
        if (!mawk.exists()) return false;
        try {
            if (Files.isSymbolicLink(awk.toPath())) Files.delete(awk.toPath());
            Files.createSymbolicLink(awk.toPath(), Paths.get("mawk"));
            ui.log("已补 /usr/bin/awk -> mawk 链接");
            return true;
        } catch (Exception e) {
            ui.log("补 awk 链接失败（" + e.getMessage() + "），门禁已改宿主解析不依赖 awk");
            return false;
        }
    }
    private void writeSourcesList(File rootfs, DebianMirror.Line line) throws IOException {
        writeSourcesList(rootfs, line, true);
    }
    private void writeSourcesList(File rootfs, DebianMirror.Line line, boolean https)
            throws IOException {
        // 组装期源轮换以线路表为准（清华→中科大→阿里云→官方，每条先 https 后 http）；
        // 设置里的官方源偏好在组装完成后由 FIXES/设置页生效，不挡组装兜底轮换。
        env.writeGuest(rootfs, "etc/apt/sources.list",
            DebianMirror.sourcesList(line, https), false);
        new File(rootfs, "etc/apt/sources.list.d/debian.sources").delete();
    }

    /**
     * 种内置 Mozilla CA 束进 guest（v1.6 双保险之一，宿主侧直接写，不依赖
     * guest 内 update-ca-certificates）：覆盖写 ca-certificates.crt + 本地证书
     * 副本（ca-certificates 重跑时会并入，防覆盖坏）+ openssl 默认路径符号链接。
     * 续跑兼容：已装 guest 每次进 apt 阶段都重种，覆盖修正坏束，不清数据。
     * 种失败只记日志不中断——http 兜底源还能走（仓库 GPG 签名保完整性）。
     */
    private void seedCaBundle(File rootfs) {
        try {
            byte[] pem;
            try (InputStream in = env.ctx.getAssets().open(CaBundle.ASSET_NAME)) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int r;
                while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
                pem = bos.toByteArray();
            }
            int certs = CaBundle.countCerts(pem);
            String sha = Sha256.ofBytes(pem);
            if (!CaBundle.isUsable(pem) || !CaBundle.EXPECTED_SHA256.equals(sha)) {
                ui.log("内置 CA 证书束校验异常（" + certs + " 张，sha256 "
                    + sha.substring(0, 12) + "…），https 可能验签失败，http 兜底源待命");
                if (!CaBundle.isUsable(pem)) return;
            }
            File bundle = new File(rootfs, CaBundle.GUEST_BUNDLE_PATH);
            bundle.getParentFile().mkdirs();
            if (Files.isSymbolicLink(bundle.toPath())) Files.delete(bundle.toPath());
            Files.write(bundle.toPath(), pem);
            File local = new File(rootfs, CaBundle.GUEST_LOCAL_CERT_PATH);
            local.getParentFile().mkdirs();
            Files.write(local.toPath(), pem);
            // openssl 默认路径：/usr/lib/ssl/cert.pem 与 certs 目录链接（缺失/断链才补）
            File sslDir = new File(rootfs, "usr/lib/ssl");
            sslDir.mkdirs();
            ensureGuestSymlink(new File(sslDir, "cert.pem"),
                "/etc/ssl/certs/ca-certificates.crt");
            ensureGuestSymlink(new File(sslDir, "certs"), "/etc/ssl/certs");
            ui.log("CA 证书束已种入（Mozilla 根证书 " + certs + " 张）");
        } catch (Exception e) {
            ui.log("CA 证书束种入失败（" + e.getMessage() + "），https 可能验签失败，http 兜底源待命");
        }
    }
    private void ensureGuestSymlink(File link, String target) {
        try {
            if (Files.isSymbolicLink(link.toPath())) {
                if (target.equals(Files.readSymbolicLink(link.toPath()).toString())) return;
                Files.delete(link.toPath());
            } else if (link.exists()) {
                return; // 已有真实文件/目录，不动
            }
            Files.createSymbolicLink(link.toPath(), Paths.get(target));
        } catch (Exception ignored) {}
    }

    /**
     * deb 成员解压流：纯 Java（gz/xz/zst），禁止走 busybox 子进程。
     * v1.3 真机教训：busybox xz 子进程没产出 tar 流，首个包 debconf 即报缺 control。
     */
    private InputStream decompress(File deb, DebPackage.Member member) throws IOException {
        return ArchiveStreams.open(DebPackage.memberStream(deb, member),
            DebPackage.compressionOf(member.name));
    }

    // ---------- guest 执行 ----------
    /** 最近一次 guest 执行的尾部输出（失败时拼进错误信息给用户看）。 */
    private final List<String> guestTail = Collections.synchronizedList(new ArrayList<>());
    private String guestTailText() {
        synchronized (guestTail) {
            List<String> tail = guestTail.size() > 6
                ? guestTail.subList(guestTail.size() - 6, guestTail.size()) : guestTail;
            return String.join("\n", new ArrayList<>(tail));
        }
    }
    /** 最近一次捕获型 guest 执行的完整输出行（apt-cache policy 宿主解析用）。 */
    private final List<String> guestCapture = Collections.synchronizedList(new ArrayList<>());
    private int runGuest(String shellScript, String label) throws Exception {
        return runGuest(shellScript, label, false);
    }
    /** guest 执行空闲超时：无任何输出超过此时长判定卡死，终止进程树报中文错误可续跑，
     *  不许无限挂起占单飞门禁（v1.8 真机配置阶段停在 /dev/shm 后长时间不完成）。 */
    static final long GUEST_IDLE_TIMEOUT_MS = 10 * 60 * 1000L;
    /** guest 执行心跳日志间隔。 */
    static final long GUEST_HEARTBEAT_MS = 60 * 1000L;

    private int runGuest(String shellScript, String label, boolean capture) throws Exception {
        ui.log(label);
        guestTail.clear();
        guestCapture.clear();
        List<String> argv = env.prootArgvAsRoot(ProotCommand.oneShot(shellScript));
        Process proc = env.nativeBridge.process(argv).start();
        guestProcess = proc;
        AssemblyPlan.AptProgress aptProgress = new AssemblyPlan.AptProgress();
        final long[] lastOutputAt = {System.currentTimeMillis()};
        final boolean[] readerDone = {false};
        final Exception[] readerError = {null};
        Thread reader = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                long lastLog = 0;
                while ((line = br.readLine()) != null) {
                    lastOutputAt[0] = System.currentTimeMillis();
                    if (capture && guestCapture.size() < 20000) guestCapture.add(line);
                    aptProgress.feedLine(line);
                    if (!line.trim().isEmpty()) {
                        guestTail.add(line.length() > 200 ? line.substring(0, 200) : line);
                        if (guestTail.size() > 40) guestTail.remove(0);
                    }
                    long now = System.currentTimeMillis();
                    if (line.startsWith("Get:") || line.startsWith("Unpacking")
                            || line.startsWith("Setting up") || line.startsWith("Need to get")) {
                        if (now - lastLog >= 1000) {
                            lastLog = now;
                            ui.log(line.length() > 120 ? line.substring(0, 120) : line);
                        }
                    } else if (!capture && !line.trim().isEmpty()) {
                        ui.log(line.length() > 200 ? line.substring(0, 200) : line);
                    }
                    if (cancelled) break;
                }
            } catch (Exception e) {
                readerError[0] = e;
            } finally {
                readerDone[0] = true;
            }
        }, "guest-reader");
        reader.setDaemon(true);
        reader.start();
        long startedAt = System.currentTimeMillis();
        long lastHeartbeat = startedAt;
        boolean idleTimeout = false;
        try {
            while (true) {
                if (proc.waitFor(1000, TimeUnit.MILLISECONDS)) break;
                long now = System.currentTimeMillis();
                if (cancelled) break;
                if (now - lastHeartbeat >= GUEST_HEARTBEAT_MS) {
                    lastHeartbeat = now;
                    ui.log("仍在执行：" + label + "（已 "
                        + ((now - startedAt) / 60000) + " 分钟）");
                }
                if (now - lastOutputAt[0] >= GUEST_IDLE_TIMEOUT_MS) {
                    idleTimeout = true;
                    break;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            killGuestTree(proc);
            throw new IOException("执行被中断：" + label + "，重新点开始会续跑");
        } finally {
            if (idleTimeout || cancelled) killGuestTree(proc);
            if (guestProcess == proc) guestProcess = null;
        }
        try { reader.join(3000); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (cancelled) throw new IOException("已暂停安装，下次打开会从断点继续");
        if (idleTimeout)
            throw new IOException("执行超时无输出（" + (GUEST_IDLE_TIMEOUT_MS / 60000)
                + " 分钟）：" + label + "，已终止卡死进程，重新点开始会续跑。尾部日志：\n"
                + guestTailText());
        if (readerError[0] != null && !proc.isAlive()) {
            // 输出流异常但进程已退出：以退出码为准，不掩盖真实结果
        }
        return proc.exitValue();
    }

    // ---------- 残留 apt 进程/锁清理（v1.8） ----------
    /** 宿主侧扫 /proc 进程快照（同 uid 进程可见；读不到的跳过）。 */
    private List<AptLock.Proc> scanProc() {
        List<AptLock.Proc> out = new ArrayList<>();
        File[] dirs = new File("/proc").listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            String name = d.getName();
            if (name.isEmpty() || !Character.isDigit(name.charAt(0))) continue;
            int pid;
            try { pid = Integer.parseInt(name); } catch (NumberFormatException e) { continue; }
            try {
                byte[] cmd = Files.readAllBytes(new File(d, "cmdline").toPath());
                String stat = new String(Files.readAllBytes(new File(d, "stat").toPath()),
                    StandardCharsets.UTF_8);
                out.add(new AptLock.Proc(pid, AptLock.parsePpid(stat),
                    AptLock.parseCmdline(cmd)));
            } catch (Exception ignored) {}
        }
        return out;
    }

    private static boolean pidAlive(int pid) {
        return new File("/proc/" + pid).exists();
    }

    /** 按序终止 pid 列表：SIGTERM 等退出，超时 SIGKILL。 */
    private void killPids(List<Integer> pids) {
        if (pids == null || pids.isEmpty()) return;
        for (int pid : pids) {
            try { android.system.Os.kill(pid, android.system.OsConstants.SIGTERM); }
            catch (Exception ignored) {}
        }
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            boolean anyAlive = false;
            for (int pid : pids) if (pidAlive(pid)) { anyAlive = true; break; }
            if (!anyAlive) return;
            try { Thread.sleep(200); } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); break;
            }
        }
        for (int pid : pids) {
            if (!pidAlive(pid)) continue;
            try { android.system.Os.kill(pid, android.system.OsConstants.SIGKILL); }
            catch (Exception ignored) {}
        }
        deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            boolean anyAlive = false;
            for (int pid : pids) if (pidAlive(pid)) { anyAlive = true; break; }
            if (!anyAlive) return;
            try { Thread.sleep(200); } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); break;
            }
        }
    }

    /** 终止 guest 进程树（子孙深层在前，最后 proot 本体）。 */
    private void killGuestTree(Process proc) {
        try {
            int rootPid = processPid(proc);
            if (rootPid > 0) {
                List<AptLock.Proc> procs = scanProc();
                List<Integer> order = new ArrayList<>(AptLock.descendants(procs, rootPid));
                // 深层在前：由 killPids 的 SIGTERM 全发+等待兜底，顺序不严格也可
                order.add(rootPid);
                killPids(order);
            }
        } catch (Throwable ignored) {}
        try { proc.destroyForcibly(); } catch (Throwable ignored) {}
    }

    /**
     * 锁文件是否无活进程持有：宿主 tryLock 成功才算空闲（随即释放）。
     * 文件不存在视为空闲。判定失败（异常）保守返回 false，不误删。
     */
    private boolean lockFileFree(File f) {
        if (!f.isFile()) return true;
        try (RandomAccessFile raf = new RandomAccessFile(f, "rw");
             FileChannel ch = raf.getChannel()) {
            FileLock lock = ch.tryLock();
            if (lock == null) return false;
            lock.release();
            return true;
        } catch (OverlappingFileLockException e) {
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean allLocksFree() {
        for (String rel : AptLock.LOCK_FILES)
            if (!lockFileFree(new File(env.rootfs(), rel))) return false;
        return true;
    }

    /**
     * 进 apt update/install/configure 前清理组装器残留：
     * 扫 /proc 找带组装器标记的 apt/dpkg 残留进程树终止，等 dpkg 锁释放；
     * 锁文件只在无活进程持有时清。当前流水线自己的 guest 进程树排除。
     * 清不掉也不中断——apt 命令带 DPkg::Lock::Timeout=120 等锁兜底。
     */
    private void cleanStaleApt(String phase) {
        try {
            Set<Integer> excludeExact = new HashSet<>();
            excludeExact.add(android.os.Process.myPid());
            Set<Integer> excludeTrees = new HashSet<>();
            Process cur = guestProcess;
            int curPid = processPid(cur);
            if (curPid > 0) excludeTrees.add(curPid);
            for (int round = 0; round < 2; round++) {
                List<AptLock.Proc> procs = scanProc();
                List<Integer> stale = AptLock.findStaleKillList(
                    procs, env.rootfs().getAbsolutePath(), excludeTrees, excludeExact);
                if (stale.isEmpty()) break;
                ui.log("清理残留 apt 进程（" + phase + "，pid " + stale
                    + "，上次中断遗留占锁）…");
                killPids(stale);
            }
            long deadline = System.currentTimeMillis() + 15000;
            while (!allLocksFree() && System.currentTimeMillis() < deadline) {
                if (cancelled) return;
                Thread.sleep(500);
                // 等锁期间再扫一轮，防残留进程树漏网
                List<Integer> stale = AptLock.findStaleKillList(
                    scanProc(), env.rootfs().getAbsolutePath(), excludeTrees, excludeExact);
                if (!stale.isEmpty()) {
                    ui.log("清理残留 apt 进程（等锁，pid " + stale + "）…");
                    killPids(stale);
                }
            }
            if (allLocksFree()) {
                int cleared = 0;
                for (String rel : AptLock.LOCK_FILES) {
                    File f = new File(env.rootfs(), rel);
                    if (f.isFile() && lockFileFree(f) && f.delete()) cleared++;
                }
                if (cleared > 0) ui.log("dpkg 锁已释放，清理残留锁文件 " + cleared + " 个");
            } else {
                ui.log("dpkg 锁仍被占用，apt 将等锁最多 "
                    + AptLock.LOCK_TIMEOUT_SECONDS + " 秒");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable e) {
            ui.log("残留 apt 清理异常（" + e.getMessage() + "），apt 等锁兜底继续");
        }
    }

    private void stageBootstrapConfigure() throws Exception {
        cleanStaleApt("配置最小系统前");
        seedCaBundle(env.rootfs());
        ensureAwkLink();
        int code = runGuest(AssemblyPlan.bootstrapConfigureCommand(),
            "正在配置最小系统（dpkg）…");
        if (code != 0)
            throw new IOException("最小系统配置失败（退出码 " + code + "）：\n" + guestTailText()
                + "\n重新点开始会续跑");
        // ca-certificates 配置可能重写证书束，配置后重种一遍，不许覆盖坏
        seedCaBundle(env.rootfs());
        ensureAwkLink();
        ui.log("最小系统就绪，apt 可用");
    }

    /**
     * 索引门禁（宿主判定）：lists 文件数/总字节达标 + apt-cache policy
     * 输出宿主解析探针候选齐全。guest 只跑 apt-cache，不做文本解析，
     * 不依赖 awk（v1.6 真机 awk 缺失把四条线路全误判失败）。
     * 返回 null=通过；否则返回未过原因。
     */
    private String aptGateFailure() throws Exception {
        long[] st = aptListsStats();
        if (!AssemblyPlan.aptListsUsable((int) st[0], st[1]))
            return "索引文件未达标（" + aptListsText() + "，需至少 "
                + AssemblyPlan.MIN_APT_LISTS_FILES + " 个文件、"
                + DownloadPlan.Progress.humanBytes(AssemblyPlan.MIN_APT_LISTS_BYTES) + "）";
        int code = runGuest(AssemblyPlan.aptGateCommand(), "校验软件包索引（宿主解析候选）…", true);
        List<String> missing = AssemblyPlan.missingCandidates(
            guestCapture, AssemblyPlan.APT_GATE_PACKAGES);
        if (!missing.isEmpty())
            return "探针包缺候选：" + String.join(" ", missing)
                + "（" + aptListsText() + "）";
        if (code != 0)
            return "apt-cache policy 退出码 " + code + "：" + guestTailText();
        return null;
    }

    private void stageAptUpdate() throws Exception {
        // apt update 同时验证 InRelease 签名（debian-archive-keyring）；失败换下一条线路源重试。
        // update 退出 0 不算成功，必须过宿主索引门禁才算。
        // v1.6 双保险：进阶段先重种 CA 束；每条线路先 https 后 http。
        // v1.7：门禁宿主解析（不依赖 guest awk）；已有索引有效直接复用；
        // 每条线路 https/http 结果单独一行日志，失败尾部可见，不被门禁误判掩盖。
        seedCaBundle(env.rootfs());
        ensureAwkLink();
        String reuseFail = aptGateFailure();
        if (reuseFail == null) {
            ui.log("线路结果：已有软件包索引有效，直接复用（" + aptListsText()
                + "，探针候选齐全），跳过重新更新");
            return;
        }
        ui.log("已有索引不可复用（" + reuseFail + "），开始更新软件源");
        cleanStaleApt("更新软件源前");
        Exception last = null;
        for (DebianMirror.Line line : lineOrder) {
            for (boolean https : new boolean[]{true, false}) {
                if (cancelled) throw new IOException("已暂停安装，下次打开会从断点继续");
                String scheme = https ? "https" : "http 兜底";
                writeSourcesList(env.rootfs(), line, https);
                writeAptConf(env.rootfs());
                env.writeGuest(env.rootfs(), "etc/resolv.conf", GuestScripts.resolvConf(), false);
                int code = runGuest(AssemblyPlan.aptUpdateCommand(),
                    "正在更新软件源（" + line.name + " " + scheme + "，apt 验签）…");
                if (code == 0) {
                    String gateFail = aptGateFailure();
                    if (gateFail == null) {
                        ui.log("线路结果：" + line.name + " " + scheme
                            + " 成功（update 退出码 0，索引门禁通过，" + aptListsText() + "）");
                        ui.log("软件源更新完成，签名与索引校验通过（" + line.name
                            + " " + scheme + "）");
                        return;
                    }
                    last = new IOException(line.name + " " + scheme
                        + " update 成功但索引门禁未过：" + gateFail);
                    ui.log("线路结果：" + last.getMessage());
                } else {
                    last = new IOException(line.name + " " + scheme + " 更新失败（退出码 "
                        + code + "）：\n" + guestTailText());
                    ui.log("线路结果：" + line.name + " " + scheme + " 失败（update 退出码 "
                        + code + "），失败尾部：\n" + guestTailText());
                }
                ui.log(https ? "切 http 兜底源重试" : "换下一条线路");
            }
        }
        throw last == null ? new IOException("软件源更新失败") : last;
    }

    /**
     * install 前修复+预检（续跑兼容 v1.4 坏状态：dpkg 没配置、CA 束缺失、索引为空）：
     * 重跑最小系统配置（幂等）-> 全清单候选预检 -> 缺包则重跑 update 门禁 -> 再预检。
     */
    private void ensureAptReadyForInstall() throws Exception {
        cleanStaleApt("安装桌面与工具前");
        seedCaBundle(env.rootfs());
        ensureAwkLink();
        int code = runGuest(AssemblyPlan.bootstrapConfigureCommand(),
            "检查最小系统配置（dpkg/证书）…");
        if (code != 0)
            throw new IOException("最小系统配置修复失败（退出码 " + code + "）：\n" + guestTailText());
        seedCaBundle(env.rootfs());
        ensureAwkLink();
        List<String> missing = precheckMissing();
        if (!missing.isEmpty()) {
            ui.log("预检缺包（" + String.join(" ", missing) + "），重新更新软件源…");
            if (lineOrder == null || lineOrder.isEmpty()) probeLines();
            stageAptUpdate();
            missing = precheckMissing();
            if (!missing.isEmpty())
                throw new IOException("软件包预检仍缺包：" + String.join(" ", missing)
                    + "\n检查网络后重新点开始会续装");
        }
        ui.log("包候选预检通过");
        ensureBaseTools();
    }

    /** 全清单候选预检（宿主解析 apt-cache policy 输出，不依赖 guest awk）。 */
    private List<String> precheckMissing() throws Exception {
        runGuest(AssemblyPlan.aptPrecheckCommand(), "预检桌面与工具包候选（宿主解析）…", true);
        return AssemblyPlan.missingCandidates(guestCapture, AssemblyPlan.FULL_PACKAGES);
    }

    /**
     * 补基础工具：已装 guest 续跑时 mawk/awk 缺失，索引有效后 apt 补装 mawk
     * 并补 /usr/bin/awk 链接，保证后续 guest/维护脚本有 awk 可用。
     */
    private void ensureBaseTools() throws Exception {
        if (ensureAwkLink()) return;
        ui.log("guest 缺 mawk/awk，补装基础工具 mawk…");
        int code = runGuest(AssemblyPlan.ensureBaseToolsCommand(), "补装 mawk…");
        ensureAwkLink();
        if (code != 0 || !new File(env.rootfs(), "usr/bin/awk").exists())
            throw new IOException("补装 mawk 失败（退出码 " + code + "）：\n" + guestTailText()
                + "\n重新点开始会续装");
        ui.log("基础工具就绪（mawk/awk 可用）");
    }

    private void stageAptInstall() throws Exception {
        ensureAptReadyForInstall();
        ui.log("正在下载并安装桌面与工具（约 560 MB，时间较长，别关 app）…");
        int code = runGuest(AssemblyPlan.aptInstallCommand(), "apt 安装全清单…");
        if (code != 0) {
            ui.log("安装中断，尝试修复依赖后重试…");
            cleanStaleApt("修复依赖前");
            runGuest(AssemblyPlan.aptRepairCommand(), "修复依赖…");
            code = runGuest(AssemblyPlan.aptInstallCommand(), "apt 安装全清单（重试）…");
        }
        if (code != 0)
            throw new IOException("桌面与工具安装失败（退出码 " + code + "）：\n" + guestTailText()
                + "\n重新点开始会续装");
        ui.log("桌面与工具安装完成");
    }

    private void stageGuestConfigure() throws Exception {
        cleanStaleApt("系统配置前");
        int code = runGuest(AssemblyPlan.guestConfigureScript(), "正在配置中文、用户与桌面…");
        if (code != 0)
            throw new IOException("系统配置失败（退出码 " + code + "），看上面日志");
        List<String> missing = new ArrayList<>();
        for (String rel : AssemblyPlan.REQUIRED_GUEST_FILES) {
            File f = new File(env.rootfs(), rel);
            if (!f.exists()) missing.add(rel);
        }
        if (!missing.isEmpty())
            throw new IOException("组装完成但缺关键文件：" + String.join("、", missing));
        ui.log("系统组装完成，关键文件齐全");
    }

}
