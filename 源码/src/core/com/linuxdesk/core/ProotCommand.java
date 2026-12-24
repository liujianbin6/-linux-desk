package com.linuxdesk.core;

import java.util.*;

/**
 * proot 命令拼接（配方：--link2symlink、假 /proc bind、/sdcard bind 到 /android、
 * --change-id 普通用户、env 清单、PULSE_SERVER、DISPLAY）。
 * 纯逻辑：输入路径配置，输出 argv 列表，app 层直接 ProcessBuilder 执行。
 */
public final class ProotCommand {
    private ProotCommand() {}

    public static final class Config {
        public String prootPath;          // nativeLibraryDir/libproot.so（.so 伪装可执行）
        public String rootfsPath;         // 容器 rootfs 宿主路径
        public String fakeProcDir;        // 假 /proc 文件目录（宿主路径）
        public String tmpDir;             // 宿主 tmp（bind 到 /tmp）
        public String sdcardPath = "/sdcard";
        public boolean mountSdcard = true;
        public String publicDir;          // 跨容器共享目录（bind 到 /public），可空
        public String x11SocketDir;       // X11 socket 目录（bind 到 /tmp/.X11-unix），可空
        public String virglSocket;        // virgl socket 宿主路径，可空
        public String resolvConf;         // 宿主 resolv.conf（bind 到 /etc/resolv.conf），可空
        public String user = "user";
        public int uid = 1000, gid = 1000;
        public boolean asRoot = false;    // 维护模式假 root
        public GraphicsTier.Tier tier = GraphicsTier.Tier.LLVPIPE;
        public String display = ":0";
        public String pulseServer = "127.0.0.1:4713";
        public boolean sysvipc = true;    // proot 能力探测后填
        public Map<String, String> extraEnv = new LinkedHashMap<>();
        public List<String[]> extraBinds = new ArrayList<>(); // {host, guest}
    }

    /** 假 /proc 需要 bind 的文件清单（读不到真 /proc 时顶上，克制 bind）。 */
    public static final String[] FAKE_PROC_FILES =
        {"loadavg", "stat", "uptime", "version", "vmstat", "cpuinfo", "meminfo", "sys/kernel/cap_last_cap"};

    public static List<String> build(Config c, List<String> guestCommand) {
        List<String> argv = new ArrayList<>();
        argv.add(c.prootPath);
        argv.add("--link2symlink");
        argv.add("--kill-on-exit");
        // Debian 13 libc6 内核版本检查必需（rootfs 路实查）：无条件报 6.6.0，
        // 绕老内核/版本字符串格式问题；只写版本号不写全串。
        argv.add("--kernel-release=6.6.0");
        if (c.sysvipc) argv.add("--sysvipc");
        argv.add("-r"); argv.add(c.rootfsPath);
        // 基础 bind
        bind(argv, "/dev", "/dev");
        bind(argv, "/sys", "/sys");
        bind(argv, "/proc", "/proc");
        if (c.fakeProcDir != null) {
            for (String f : FAKE_PROC_FILES) bind(argv, c.fakeProcDir + "/" + f, "/proc/" + f);
        }
        if (c.tmpDir != null) {
            bind(argv, c.tmpDir, "/tmp");
            // /dev/shm 在 proot 下建不了（v1.8 真机 mkdir 权限不够）：
            // 绑宿主 tmp/shm 替代，POSIX 共享内存/浏览器等依赖方可用。
            bind(argv, c.tmpDir + "/shm", "/dev/shm");
        }
        if (c.mountSdcard && c.sdcardPath != null) {
            bind(argv, c.sdcardPath, "/android");
            bind(argv, c.sdcardPath, "/home/" + c.user + "/Android");
        }
        if (c.publicDir != null) bind(argv, c.publicDir, "/public");
        if (c.x11SocketDir != null) bind(argv, c.x11SocketDir, "/tmp/.X11-unix");
        if (c.virglSocket != null) bind(argv, c.virglSocket, "/tmp/.virgl_test");
        if (c.resolvConf != null) bind(argv, c.resolvConf, "/etc/resolv.conf");
        for (String[] b : c.extraBinds) bind(argv, b[0], b[1]);
        // asRoot 必须显式 --change-id=0:0 才是假 root；不加则 guest uid = app uid，
        // dpkg --configure -a 直接报 requires superuser privilege（v1.4 真机教训：
        // ca-certificates 没配置出 CA 束 -> apt https 验签全失败 -> 索引为空）。
        if (c.asRoot) { argv.add("--change-id=0:0"); }
        else { argv.add("--change-id=" + c.uid + ":" + c.gid); }
        argv.add("-w"); argv.add(c.asRoot ? "/root" : "/home/" + c.user);
        // env -i 清单（不继承宿主环境）
        argv.add("/usr/bin/env"); argv.add("-i");
        for (Map.Entry<String, String> e : env(c).entrySet()) argv.add(e.getKey() + "=" + e.getValue());
        argv.addAll(guestCommand);
        return argv;
    }

    private static void bind(List<String> argv, String host, String guest) {
        argv.add("-b"); argv.add(host + ":" + guest);
    }

    public static Map<String, String> env(Config c) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("HOME", c.asRoot ? "/root" : "/home/" + c.user);
        m.put("USER", c.asRoot ? "root" : c.user);
        m.put("LOGNAME", m.get("USER"));
        m.put("SHELL", "/bin/bash");
        m.put("TERM", "xterm-256color");
        m.put("LANG", "zh_CN.UTF-8");
        m.put("LANGUAGE", "zh_CN:zh");
        m.put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
        m.put("TMPDIR", "/tmp");
        m.put("DISPLAY", c.display);
        m.put("PULSE_SERVER", c.pulseServer);
        m.put("XDG_RUNTIME_DIR", "/tmp/runtime-" + m.get("USER"));
        m.put("MOZ_DISABLE_CONTENT_SANDBOX", "1"); // Firefox 关沙盒（proot 无 namespace）
        m.putAll(GraphicsTier.env(c.tier, "/tmp/.virgl_test"));
        m.putAll(c.extraEnv);
        return m;
    }

    public static List<String> shellCommand() { return Arrays.asList("/bin/bash", "-l"); }
    /** 桌面启动：dbus + XFCE（脚本由首启配置写入 guest /usr/local/bin/linuxdesk-desktop）。 */
    public static List<String> desktopCommand() { return Arrays.asList("/usr/local/bin/linuxdesk-desktop"); }
    public static List<String> oneShot(String shellLine) { return Arrays.asList("/bin/bash", "-lc", shellLine); }

    /** 展示用引用（日志/doctor 页），执行不用它。 */
    public static String quote(List<String> argv) {
        StringBuilder sb = new StringBuilder();
        for (String a : argv) {
            if (sb.length() > 0) sb.append(' ');
            if (a.matches("[A-Za-z0-9_@%+=:,./-]+")) sb.append(a);
            else sb.append('\'').append(a.replace("'", "'\\''")).append('\'');
        }
        return sb.toString();
    }

    /** 假 /proc 文件内容生成（数值给合理量级，防 guest 程序因读不到崩溃）。 */
    public static Map<String, String> fakeProcContents(int cpuCount, long memTotalKb, long uptimeSec) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("loadavg", "0.42 0.35 0.28 1/234 5678\n");
        StringBuilder stat = new StringBuilder();
        stat.append("cpu  1000 0 1000 100000 100 0 100 0 0 0\n");
        for (int i = 0; i < Math.max(1, cpuCount); i++)
            stat.append("cpu").append(i).append(" 125 0 125 12500 12 0 12 0 0 0\n");
        stat.append("intr 0\nctxt 100000\nbtime 1700000000\nprocesses 10000\nprocs_running 1\nprocs_blocked 0\n");
        m.put("stat", stat.toString());
        m.put("uptime", uptimeSec + ".00 " + (uptimeSec * Math.max(1, cpuCount)) + ".00\n");
        m.put("version", "Linux version 6.6.0-linuxdesk (proot) #1 SMP PREEMPT\n");
        m.put("vmstat", "nr_free_pages 100000\nnr_inactive_anon 50000\nnr_active_anon 50000\npgfault 1000000\npgmajfault 100\n");
        StringBuilder cpu = new StringBuilder();
        for (int i = 0; i < Math.max(1, cpuCount); i++)
            cpu.append("processor\t: ").append(i).append("\nmodel name\t: ARMv8 Processor\nBogoMIPS\t: 38.40\nFeatures\t: fp asimd evtstrm aes pmull sha1 sha2 crc32\nCPU implementer\t: 0x41\nCPU architecture: 8\n\n");
        m.put("cpuinfo", cpu.toString());
        long total = memTotalKb > 0 ? memTotalKb : 12L * 1024 * 1024;
        m.put("meminfo", "MemTotal:       " + total + " kB\nMemFree:        " + (total / 4)
            + " kB\nMemAvailable:   " + (total / 2) + " kB\nBuffers:          100000 kB\nCached:          1000000 kB\nSwapTotal:             0 kB\nSwapFree:              0 kB\n");
        m.put("sys/kernel/cap_last_cap", "40\n");
        return m;
    }
}
