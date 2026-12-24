package com.linuxdesk.core;

import java.util.*;

/**
 * 首启设备端组装计划（清华镜像下载组装，不托管 rootfs 包）：
 * 路线 = 下载索引与最小系统包集（debootstrap minbase 口径，约 32 MiB）
 *   -> 解包引导 dpkg -> proot 内 apt-get update + install 全清单（约 560 MiB）
 *   -> guest 配置（与 v1.0 rootfs 同清单同配置）。
 * 本类给纯逻辑：包清单、子阶段状态机、apt 命令、guest 配置脚本、进度估算。
 */
public final class AssemblyPlan {
    private AssemblyPlan() {}

    /** 预计总下载量（构建机实算：索引约 15 MB + 最小系统 31.6 MiB + 全清单约 560.7 MiB）。 */
    public static final long EXPECTED_DOWNLOAD_BYTES = 610L * 1024 * 1024;
    /** 需要的可用存储（下载缓存 + 解包约 2.5 GB + 余量）。 */
    public static final long REQUIRED_FREE_BYTES = 4L * 1024 * 1024 * 1024;
    public static final String DOWNLOAD_HINT =
        "首次安装从清华镜像下载 Debian 软件包在手机上组装，约 600 MB，建议连 Wi-Fi；"
        + "装好占约 2.5 GB。中断了下次打开会续上，不用重头来。";

    /**
     * 最小系统种子（debootstrap --variant=minbase 实测包集 81 个，含 apt 与证书/钥匙环）：
     * 依赖闭包由 DebianIndex 求解，镜像更新新增依赖自动带入。
     */
    public static final String[] BOOTSTRAP_SEEDS = {
        "apt", "base-files", "base-passwd", "bash", "bsdutils", "ca-certificates",
        "coreutils", "dash", "debconf", "debian-archive-keyring", "debianutils",
        "diffutils", "dpkg", "findutils", "gcc-14-base", "grep", "gzip", "hostname",
        "init-system-helpers", "libacl1", "libapt-pkg7.0", "libattr1", "libaudit-common",
        "libaudit1", "libblkid1", "libbsd0", "libbz2-1.0", "libc-bin", "libc6",
        "libcap-ng0", "libcap2", "libcrypt1", "libdb5.3t64", "libdebconfclient0",
        "libgcc-s1", "libgmp10", "libhogweed6t64", "liblastlog2-2", "liblz4-1",
        "liblzma5", "libmd0", "libmount1", "libnettle8t64", "libpam-modules",
        "libpam-modules-bin", "libpam-runtime", "libpam0g", "libpcre2-8-0",
        "libseccomp2", "libselinux1", "libsemanage-common", "libsemanage2",
        "libsepol2", "libsmartcols1", "libsqlite3-0", "libssl3t64", "libstdc++6",
        "libsystemd0", "libtinfo6", "libudev1", "libuuid1", "libxxhash0", "libzstd1",
        "login", "login.defs", "mawk", "mount", "ncurses-base", "ncurses-bin",
        "openssl", "openssl-provider-legacy", "passwd", "perl-base", "sed", "sqv",
        "sysvinit-utils", "tar", "tzdata", "usr-is-merged", "util-linux", "zlib1g"
    };

    /** 全清单（与 v1.0 rootfs 构建 build.sh 的 PKGS 逐字一致）。 */
    public static final String[] FULL_PACKAGES = {
        "xfce4", "xfce4-terminal", "dbus-x11", "dbus", "firefox-esr", "git", "vim",
        "build-essential", "python3", "python3-pip", "nodejs", "npm", "golang",
        "curl", "wget", "jq", "openssh-client", "htop", "net-tools", "iputils-ping",
        "bind9-dnsutils", "rsync", "tmux", "screen", "unzip", "xz-utils", "zstd",
        "fonts-noto-cjk", "locales", "sudo", "libgl1-mesa-dri", "mesa-vulkan-drivers",
        "libegl-mesa0", "libglx-mesa0", "mesa-utils", "vulkan-tools", "pulseaudio-utils",
        "xclip", "xdotool", "xdg-desktop-portal", "pipewire", "ca-certificates",
        "xkb-data", "xfonts-base",
        "bash-completion", "tzdata", "iproute2", "procps", "psmisc", "file", "less", "mawk",
        "nano", "tree", "zip"
    };
    /** 排除清单（apt 负包名，与 v1.0 构建一致：proot 里无用/起不来的守护进程不装）。 */
    public static final String[] EXCLUSIONS = {
        "xorg-", "desktop-base-", "mate-polkit-", "nodejs-doc-", "light-locker-",
        "xfce4-screensaver-", "xscreensaver-", "mate-screensaver-", "systemd-sysv-",
        "colord-", "xiccd-", "upower-", "udisks2-", "pulseaudio-", "wireplumber-",
        "pipewire-pulse-", "elogind-"
    };

    /** 组装子阶段（幂等：完成落盘，中断续跑；apt 阶段重跑本身幂等）。 */
    public enum SubStage {
        INDEX("下载软件包索引", 3),
        BOOTSTRAP_DOWNLOAD("下载最小系统", 8),
        BOOTSTRAP_EXTRACT("解包最小系统", 12),
        BOOTSTRAP_CONFIGURE("配置最小系统", 16),
        APT_UPDATE("更新软件源", 20),
        APT_INSTALL("下载并安装桌面与工具", 90),
        GUEST_CONFIGURE("配置中文与桌面", 97);
        public final String chinese;
        public final int progressEnd; // 该子阶段完成时的总进度百分比
        SubStage(String c, int p) { chinese = c; progressEnd = p; }
    }

    public static final class State {
        private final EnumSet<SubStage> done = EnumSet.noneOf(SubStage.class);
        public boolean isDone(SubStage s) { return done.contains(s); }
        public SubStage next() {
            for (SubStage s : SubStage.values()) if (!done.contains(s)) return s;
            return null;
        }
        public boolean markDone(SubStage s) {
            if (done.contains(s)) return true;
            for (SubStage prev : SubStage.values()) {
                if (prev == s) break;
                if (!done.contains(prev)) return false;
            }
            done.add(s);
            return true;
        }
        public void resetFrom(SubStage s) {
            boolean clearing = false;
            for (SubStage cur : SubStage.values()) {
                if (cur == s) clearing = true;
                if (clearing) done.remove(cur);
            }
        }
        public String serialize() {
            StringBuilder sb = new StringBuilder();
            for (SubStage s : SubStage.values())
                if (done.contains(s)) sb.append("done.").append(s.name()).append("=1\n");
            return sb.toString();
        }
        public static State parse(String text) {
            State st = new State();
            if (text == null) return st;
            for (String line : text.split("\n")) {
                line = line.trim();
                if (line.startsWith("done.") && line.endsWith("=1")) {
                    try { st.done.add(SubStage.valueOf(line.substring(5, line.length() - 2))); }
                    catch (IllegalArgumentException ignored) {}
                }
            }
            // 一致性修复：跳步截断到第一个缺口
            for (SubStage s : SubStage.values()) {
                if (!st.done.contains(s)) {
                    int idx = s.ordinal() + 1;
                    if (idx < SubStage.values().length) st.resetFrom(SubStage.values()[idx]);
                    break;
                }
            }
            return st;
        }
    }

    /** apt 全清单安装命令（guest root 下执行；eatmydata 加速 dpkg，失败回退普通装）。 */
    public static String aptInstallCommand() {
        StringBuilder sb = new StringBuilder();
        sb.append("export DEBIAN_FRONTEND=noninteractive\n");
        sb.append("apt-get ").append(AptLock.LOCK_TIMEOUT_OPT)
            .append(" install -y --no-install-recommends eatmydata || true\n");
        sb.append("if command -v eatmydata >/dev/null 2>&1; then EAT=eatmydata; else EAT=; fi\n");
        sb.append("$EAT apt-get ").append(AptLock.LOCK_TIMEOUT_OPT).append(" install -y");
        for (String p : FULL_PACKAGES) sb.append(' ').append(p);
        for (String p : EXCLUSIONS) sb.append(' ').append(p);
        sb.append('\n');
        return sb.toString();
    }
    public static String aptUpdateCommand() {
        // Error-Mode=any：任一索引拉取失败即退出码 100。默认模式下 apt-get update
        // 全部仓库失败也退出 0（"Some index files failed to download... ignored"），
        // v1.4 真机就是这样把空索引当成功，install 全报 Unable to locate。
        return "export DEBIAN_FRONTEND=noninteractive\n"
            + "apt-get " + AptLock.LOCK_TIMEOUT_OPT
            + " -o APT::Update::Error-Mode=any update\n";
    }

    /**
     * install 失败修复（半配置先 dpkg --configure -a 再 apt-get install -f）；
     * v1.8：带锁等待，撞残留锁等释放不直接中断（残留清理在宿主侧先行）。
     */
    public static String aptRepairCommand() {
        return "export DEBIAN_FRONTEND=noninteractive\n"
            + "dpkg --configure -a || true\n"
            + "apt-get " + AptLock.LOCK_TIMEOUT_OPT + " install -f -y\n";
    }

    /** update 后门禁探针包：覆盖桌面/浏览器/工具三类，任一无候选即索引不可用。 */
    public static final String[] APT_GATE_PACKAGES = {
        "git", "firefox-esr", "xfce4-terminal", "dbus-x11"
    };

    /** lists 门禁下限：真实 trixie 全组件索引落盘远大于此；空/截断索引过不了。 */
    public static final long MIN_APT_LISTS_BYTES = 1024L * 1024L;
    public static final int MIN_APT_LISTS_FILES = 1;

    /** 宿主侧 lists 判定：文件数与总字节都达标才算索引落盘。 */
    public static boolean aptListsUsable(int packagesFiles, long totalBytes) {
        return packagesFiles >= MIN_APT_LISTS_FILES && totalBytes >= MIN_APT_LISTS_BYTES;
    }

    /**
     * 宿主侧解析 apt-cache policy 输出，返回无候选版本的包名。
     * v1.6 真机教训：guest 脚本用 awk 解析 Candidate，而最小系统里
     * /usr/bin/awk 替代链接未生效（mawk 在种子清单但 awk 命令不存在），
     * 门禁把四条线路全误判失败。判定一律宿主 Java 解析，不依赖 guest 工具链。
     */
    public static List<String> missingCandidates(Iterable<String> policyLines,
                                                 String[] packages) {
        Map<String, String> candidates = new HashMap<>();
        String current = null;
        if (policyLines != null) {
            for (String raw : policyLines) {
                if (raw == null) continue;
                String line = raw.trim();
                if (!raw.startsWith(" ") && !raw.startsWith("\t")
                        && line.endsWith(":") && line.length() > 1
                        && line.indexOf(' ') < 0) {
                    current = line.substring(0, line.length() - 1);
                } else if (current != null && line.startsWith("Candidate:")) {
                    candidates.put(current, line.substring("Candidate:".length()).trim());
                }
            }
        }
        List<String> missing = new ArrayList<>();
        for (String p : packages) {
            String c = candidates.get(p);
            if (c == null || c.isEmpty() || "(none)".equals(c)) missing.add(p);
        }
        return missing;
    }

    /**
     * apt 索引门禁探针（guest 只跑 apt-cache，宿主解析输出 + 查 lists 落盘）：
     * guest 内不做任何文本解析，不依赖 awk 等最小系统外工具。
     */
    public static String aptGateCommand() {
        StringBuilder sb = new StringBuilder();
        sb.append("export DEBIAN_FRONTEND=noninteractive\n");
        sb.append("apt-cache policy");
        for (String p : APT_GATE_PACKAGES) sb.append(' ').append(p);
        sb.append("\n");
        return sb.toString();
    }

    /** install 前预检探针：全清单一次 apt-cache policy，宿主解析缺包名。 */
    public static String aptPrecheckCommand() {
        StringBuilder sb = new StringBuilder();
        sb.append("export DEBIAN_FRONTEND=noninteractive\n");
        sb.append("apt-cache policy");
        for (String p : FULL_PACKAGES) sb.append(' ').append(p);
        sb.append("\n");
        return sb.toString();
    }

    /** 基础工具补装（已装 guest 续跑时 mawk/awk 缺失用；索引有效后执行）。 */
    public static String ensureBaseToolsCommand() {
        return "export DEBIAN_FRONTEND=noninteractive\n"
            + "apt-get " + AptLock.LOCK_TIMEOUT_OPT
            + " install -y --no-install-recommends mawk\n"
            + "if [ -x /usr/bin/mawk ] && [ ! -x /usr/bin/awk ]; then "
            + "ln -sf mawk /usr/bin/awk; fi\n"
            + "command -v awk\n";
    }

    /**
     * 最小系统配置（guest 假 root 执行，幂等可重跑作修复）：
     * dpkg --configure -a 真跑且退出码不掩盖；门禁 = CA 证书束存在
     * （apt https 验镜像证书靠它）+ 关键包 Status=install ok installed。
     * v1.4 教训：旧脚本以 `apt-get --version | head -1` 结尾，dpkg 失败被管道吞掉。
     */
    public static String bootstrapConfigureCommand() {
        // CA 门禁按证书张数查，不查文件非空：只有注释头、零证书的坏束也非空，
        // v1.5 真机就是这样过门禁后 https 全线 certificate verify failed。
        // 宿主已种入内置 Mozilla 束（CaBundle）；这里 dpkg 配置后再数一遍，
        // 张数不足才让 update-ca-certificates --fresh 重建（本地证书副本会被并入）。
        return "export DEBIAN_FRONTEND=noninteractive\n"
            + "dpkg --configure -a || dpkg --configure -a || true\n"
            + "if [ -x /usr/bin/mawk ] && [ ! -x /usr/bin/awk ]; then "
            + "ln -sf mawk /usr/bin/awk; fi\n"
            + CaBundle.countCommand()
            + "if [ \"$ca_n\" -lt " + CaBundle.MIN_CERTS + " ]; then\n"
            + "  update-ca-certificates --fresh || update-ca-certificates || true\n"
            + CaBundle.countCommand()
            + "fi\n"
            + CaBundle.hashLinkCommand()
            + "echo \"CA 证书束: $ca_n 张根证书\"\n"
            + "unconf=$(dpkg -l 2>/dev/null | grep -c '^i[UFH]' || true)\n"
            + "case \"$unconf\" in ''|*[!0-9]*) unconf=0;; esac\n"
            + "echo \"未配置完的包: $unconf 个\"\n"
            + "if [ \"$ca_n\" -lt " + CaBundle.MIN_CERTS + " ]; then\n"
            + "  echo 'CA 证书束不可用（证书张数不足），apt https 会验签失败'\n"
            + "  exit 1\n"
            + "fi\n"
            + "for p in ca-certificates apt dpkg libc6 base-files; do\n"
            + "  st=$(dpkg-query -W -f='${Status}' \"$p\" 2>/dev/null)\n"
            + "  case \"$st\" in 'install ok installed') ;; *)\n"
            + "    echo \"关键包 $p 未配置完（状态: $st）\"; exit 1;; esac\n"
            + "done\n"
            + "apt-get --version | head -1\n"
            + "echo bootstrap-configure-ok\n";
    }

    /** apt 输出进度解析：累计 Get: 行数与 Need to get 总量估算百分比。 */
    public static final class AptProgress {
        private long needBytes = -1, fetchedFiles = 0;
        public void feedLine(String line) {
            if (line == null) return;
            if (line.startsWith("Need to get ")) {
                // Need to get 588 MB of archives.
                String[] parts = line.split("\\s+");
                try {
                    double v = Double.parseDouble(parts[3]);
                    String unit = parts.length > 4 ? parts[4] : "B";
                    long mul = unit.startsWith("GB") ? (1L << 30)
                        : unit.startsWith("MB") ? (1L << 20)
                        : unit.startsWith("kB") || unit.startsWith("KB") ? 1024L : 1L;
                    needBytes = (long) (v * mul);
                } catch (Exception ignored) {}
            } else if (line.startsWith("Get:")) {
                fetchedFiles++;
            }
        }
        public long needBytes() { return needBytes; }
        public long fetchedFiles() { return fetchedFiles; }
    }

    /**
     * guest 配置脚本（apt 全清单装完后以 root 在 proot 内执行，与 v1.0 rootfs 构建同配置）：
     * 主机名/时区/中文 locale/用户与密码/sudo 免密/profile/图形配置/start-desktop/
     * Firefox 关沙盒预置/瘦身清理/完成标记。幂等：密码只在首次配置时设置。
     */
    public static String guestConfigureScript() {
        return "#!/bin/bash\n"
            + "set -u\n"
            + "export DEBIAN_FRONTEND=noninteractive\n"
            + "echo linuxdesk > /etc/hostname\n"
            + "printf '127.0.0.1 localhost linuxdesk\\n::1 localhost ip6-localhost ip6-loopback\\n' > /etc/hosts\n"
            + "echo Asia/Shanghai > /etc/timezone\n"
            + "ln -sf /usr/share/zoneinfo/Asia/Shanghai /etc/localtime\n"
            + "sed -i 's/^# *zh_CN.UTF-8 UTF-8/zh_CN.UTF-8 UTF-8/; s/^# *en_US.UTF-8 UTF-8/en_US.UTF-8 UTF-8/' /etc/locale.gen\n"
            + "echo 配置步骤：生成中文 locale…\n"
            + "timeout 300 locale-gen zh_CN.UTF-8 en_US.UTF-8 || true\n"
            + "update-locale LANG=zh_CN.UTF-8 || true\n"
            + "printf 'LANG=zh_CN.UTF-8\\n' > /etc/default/locale\n"
            + "id user >/dev/null 2>&1 || useradd -m -s /bin/bash -G sudo user\n"
            + "if [ ! -f /etc/linuxdesk-configured ]; then\n"
            + "  echo 'root:linuxdesk' | chpasswd\n"
            + "  echo 'user:linuxdesk' | chpasswd\n"
            + "fi\n"
            + "printf 'user ALL=(ALL) NOPASSWD: ALL\\n' > /etc/sudoers.d/user\n"
            + "chmod 440 /etc/sudoers.d/user\n"
            + "cat > /etc/profile.d/linuxdesk.sh <<'EOF'\n"
            + "export LANG=zh_CN.UTF-8\n"
            + "export DISPLAY=\"${DISPLAY:-:0}\"\n"
            + "export PULSE_SERVER=\"${PULSE_SERVER:-127.0.0.1}\"\n"
            + "export XDG_RUNTIME_DIR=\"${XDG_RUNTIME_DIR:-/tmp/runtime-$(id -un)}\"\n"
            + "[ -d \"$XDG_RUNTIME_DIR\" ] || mkdir -p \"$XDG_RUNTIME_DIR\" 2>/dev/null\n"
            + "chmod 700 \"$XDG_RUNTIME_DIR\" 2>/dev/null\n"
            + "export MOZ_DISABLE_CONTENT_SANDBOX=1\n"
            + "export MOZ_DISABLE_RDD_SANDBOX=1\n"
            + "export MOZ_DISABLE_GMP_SANDBOX=1\n"
            + "export MOZ_LEGACY_PROFILES=1\n"
            + "EOF\n"
            + "mkdir -p /etc/linuxdesk\n"
            + "if [ ! -f /etc/linuxdesk/graphics.conf ]; then\n"
            + "  printf '# 图形档位：auto | turnip | virgl | llvmpipe\\nGRAPHICS=auto\\n' > /etc/linuxdesk/graphics.conf\n"
            + "fi\n"
            + startDesktopScriptHeredoc()
            + "chmod +x /usr/local/bin/start-desktop\n"
            + "FFLIB=$(ls -d /usr/lib/firefox-esr 2>/dev/null || true)\n"
            + "if [ -n \"$FFLIB\" ]; then\n"
            + "  mkdir -p \"$FFLIB/defaults/pref\"\n"
            + "  printf 'pref(\"general.config.filename\", \"mozilla.cfg\");\\npref(\"general.config.obscure_value\", 0);\\n' > \"$FFLIB/defaults/pref/autoconfig.js\"\n"
            + "  cat > \"$FFLIB/mozilla.cfg\" <<'EOF'\n"
            + "// Linux桌面：proot 环境 Firefox 预置（关沙盒、限进程）\n"
            + "lockPref(\"security.sandbox.content.level\", 0);\n"
            + "defaultPref(\"media.cubeb.sandbox\", false);\n"
            + "defaultPref(\"dom.ipc.processCount\", 2);\n"
            + "defaultPref(\"dom.ipc.processCount.webIsolated\", 2);\n"
            + "EOF\n"
            + "fi\n"
            + "echo 配置步骤：目录与共享内存…\n"
            + "mkdir -p /android /sdcard /proc /sys /run /public /home/user/Android\n"
            // /dev/shm 在 proot 下常无权限创建（v1.8 真机停在此行后无下文）：
            // 降级为警告不中断，运行时由 proot 绑定 tmp 目录替代。
            + "mkdir -p /dev/shm 2>/dev/null || echo '警告：/dev/shm 创建失败，运行时用 tmp 目录替代，不影响使用'\n"
            + "chmod 1777 /tmp\n"
            + "echo 配置步骤：清理 apt 缓存…\n"
            + "timeout 240 apt-get " + AptLock.LOCK_TIMEOUT_OPT + " purge -y eatmydata >/dev/null 2>&1 || true\n"
            + "timeout 120 apt-get " + AptLock.LOCK_TIMEOUT_OPT + " clean || true\n"
            + "rm -rf /var/lib/apt/lists/* /var/cache/apt/archives/*.deb\n"
            + "rm -f /etc/ssh/ssh_host_* 2>/dev/null || true\n"
            + "printf 'nameserver 223.5.5.5\\nnameserver 119.29.29.29\\n' > /etc/resolv.conf\n"
            + "echo 配置步骤：清理日志与语言包…\n"
            + "timeout 120 find /var/log -type f -exec truncate -s 0 {} \\; 2>/dev/null || true\n"
            + "rm -rf /root/.cache /home/user/.cache /root/.bash_history /home/user/.bash_history\n"
            + "timeout 180 find /usr/share/locale -mindepth 1 -maxdepth 1 -type d ! -name zh_CN ! -name en -exec rm -rf {} + 2>/dev/null || true\n"
            + ": > /etc/machine-id; chmod 644 /etc/machine-id\n"
            + "mkdir -p /home/user/.linuxdesk-clipboard\n"
            + "echo 配置步骤：用户目录权限…\n"
            + "timeout 180 chown -R user:user /home/user 2>/dev/null || true\n"
            + "echo 'Linux桌面配置完成' > /etc/linuxdesk-configured\n"
            + "echo guest-configure-ok\n";
    }

    /** start-desktop 全脚本（与 v1.0 rootfs 内置版一致）以 heredoc 形式嵌入配置脚本。 */
    static String startDesktopScriptHeredoc() {
        return "cat > /usr/local/bin/start-desktop <<'EOS'\n"
            + "#!/bin/bash\n"
            + "set -u\n"
            + "export DISPLAY=\"${DISPLAY:-:0}\"\n"
            + "export PULSE_SERVER=\"${PULSE_SERVER:-127.0.0.1}\"\n"
            + "export LANG=\"${LANG:-zh_CN.UTF-8}\"\n"
            + "export XDG_RUNTIME_DIR=\"${XDG_RUNTIME_DIR:-/tmp/runtime-$(id -un)}\"\n"
            + "mkdir -p \"$XDG_RUNTIME_DIR\"; chmod 700 \"$XDG_RUNTIME_DIR\"\n"
            + "export MOZ_DISABLE_CONTENT_SANDBOX=1 MOZ_DISABLE_RDD_SANDBOX=1 MOZ_DISABLE_GMP_SANDBOX=1 MOZ_LEGACY_PROFILES=1\n"
            + "GRAPHICS=auto\n"
            + "[ -f /etc/linuxdesk/graphics.conf ] && . /etc/linuxdesk/graphics.conf\n"
            + "if [ \"$GRAPHICS\" = auto ]; then\n"
            + "  if [ -e /dev/kgsl-3d0 ]; then GRAPHICS=turnip\n"
            + "  elif [ -S /tmp/.virgl_test ]; then GRAPHICS=virgl\n"
            + "  else GRAPHICS=llvmpipe; fi\n"
            + "fi\n"
            + "case \"$GRAPHICS\" in\n"
            + "  turnip)\n"
            + "    export GALLIUM_DRIVER=zink\n"
            + "    export MESA_LOADER_DRIVER_OVERRIDE=zink\n"
            + "    export VK_ICD_FILENAMES=/usr/share/vulkan/icd.d/freedreno_icd.json\n"
            + "    export MESA_VK_WSI_DEBUG=sw\n"
            + "    export ZINK_DESCRIPTORS=lazy\n"
            + "    unset LIBGL_ALWAYS_SOFTWARE LIBGL_DRI3_DISABLE\n"
            + "    ;;\n"
            + "  virgl)\n"
            + "    export GALLIUM_DRIVER=virtio_gpu\n"
            + "    export MESA_LOADER_DRIVER_OVERRIDE=virtio_gpu\n"
            + "    export VIRGL_SOCKET_PATH=\"${VIRGL_SOCKET_PATH:-/tmp/.virgl_test}\"\n"
            + "    export LIBGL_DRI3_DISABLE=1\n"
            + "    unset LIBGL_ALWAYS_SOFTWARE\n"
            + "    ;;\n"
            + "  *)\n"
            + "    GRAPHICS=llvmpipe\n"
            + "    export LIBGL_ALWAYS_SOFTWARE=1\n"
            + "    export GALLIUM_DRIVER=swrast\n"
            + "    export MESA_LOADER_DRIVER_OVERRIDE=swrast\n"
            + "    export VK_ICD_FILENAMES=/usr/share/vulkan/icd.d/lvp_icd.json\n"
            + "    export LIBGL_DRI3_DISABLE=1\n"
            + "    ;;\n"
            + "esac\n"
            + "export LINUXDESK_GRAPHICS=\"$GRAPHICS\"\n"
            + "echo \"[linuxdesk] graphics=$GRAPHICS display=$DISPLAY pulse=$PULSE_SERVER\" >&2\n"
            + "if [ ! -s /etc/machine-id ]; then dbus-uuidgen --ensure=/etc/machine-id 2>/dev/null || true; fi\n"
            + "FFDIR=\"$HOME/.mozilla/firefox\"\n"
            + "if [ ! -f \"$FFDIR/profiles.ini\" ]; then\n"
            + "  mkdir -p \"$FFDIR/linuxdesk.default\"\n"
            + "  cat > \"$FFDIR/profiles.ini\" <<'EOF'\n"
            + "[Profile0]\nName=default\nIsRelative=1\nPath=linuxdesk.default\nDefault=1\n"
            + "[General]\nStartWithLastProfile=1\nVersion=2\nEOF\n"
            + "  cat > \"$FFDIR/linuxdesk.default/user.js\" <<'EOF'\n"
            + "user_pref(\"security.sandbox.content.level\", 0);\n"
            + "user_pref(\"media.cubeb.sandbox\", false);\n"
            + "user_pref(\"dom.ipc.processCount\", 2);\n"
            + "user_pref(\"dom.ipc.processCount.webIsolated\", 2);\n"
            + "user_pref(\"browser.sessionstore.resume_from_crash\", false);\n"
            + "user_pref(\"toolkit.telemetry.enabled\", false);\n"
            + "user_pref(\"datareporting.healthreport.uploadEnabled\", false);\n"
            + "EOF\n"
            + "fi\n"
            + "mkdir -p \"$HOME/.config/autostart\"\n"
            + "for app in xfce4-power-manager light-locker xfce4-screensaver blueman nm-applet pulseaudio pipewire wireplumber at-spi-dbus-bus print-applet gnome-keyring-pkcs11 gnome-keyring-secrets gnome-keyring-ssh; do\n"
            + "  f=\"$HOME/.config/autostart/$app.desktop\"\n"
            + "  [ -f \"$f\" ] || printf '[Desktop Entry]\\nType=Application\\nName=%s\\nHidden=true\\n' \"$app\" > \"$f\"\n"
            + "done\n"
            + "if [ -n \"${DBUS_SESSION_BUS_ADDRESS:-}\" ]; then exec startxfce4 \"$@\"; else exec dbus-run-session startxfce4 \"$@\"; fi\n"
            + "EOS\n";
    }

    /** 组装完成自检清单（guest 路径，缺一不可）。 */
    public static final String[] REQUIRED_GUEST_FILES = {
        "usr/bin/bash", "usr/bin/apt-get", "usr/bin/dpkg", "usr/bin/startxfce4",
        "usr/bin/firefox-esr", "usr/bin/git", "usr/bin/python3", "usr/bin/node",
        "usr/bin/go", "usr/bin/ssh", "usr/local/bin/start-desktop",
        "etc/linuxdesk-configured"
    };
}
