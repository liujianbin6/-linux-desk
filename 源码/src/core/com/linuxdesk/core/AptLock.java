package com.linuxdesk.core;

import java.util.*;

/**
 * dpkg/apt 残留进程判定（纯逻辑，宿主扫 /proc 后调用）。
 *
 * v1.7 真机教训：桌面与工具 apt install 报
 *   E: Could not get lock /var/lib/dpkg/lock-frontend.
 *      It is held by process 31366 (apt-get)
 * 根因两条：重复点「开始安装」并发两条流水线（SetupController 实例级
 * running 标志挡不住新建实例）；暂停/中断只杀 proot 父进程，guest 内
 * apt-get/dpkg 成孤儿继续占锁。单飞见 SetupGate；本类负责进 apt 前
 * 识别并清掉组装器自己的残留进程树。
 *
 * 识别口径（防误杀用户终端里手动跑的 apt）：进程名是 apt-get/apt/dpkg/
 * eatmydata 且命令行带组装器特征标记，才算残留种子；种子向上追到
 * proot/bash 一次性脚本祖先（命令行含 rootfs 路径或特征标记）、向下
 * 带全部子孙（dpkg/维护脚本），整树终止。当前流水线自己的进程树
 * 由调用方传入 excludePids 排除。
 */
public final class AptLock {
    private AptLock() {}

    /** 组装器 apt 命令特征标记（v1.8 起全部 apt 命令带 DPkg::Lock::Timeout）。 */
    public static final String[] ASSEMBLER_MARKERS = {
        "DPkg::Lock::Timeout",
        "APT::Update::Error-Mode=any",
        "eatmydata",
        "xfce4-terminal",
        "--no-install-recommends mawk",
    };

    /** 锁等待秒数：apt 命令 -o DPkg::Lock::Timeout=120，撞锁等不中断。 */
    public static final int LOCK_TIMEOUT_SECONDS = 120;
    public static final String LOCK_TIMEOUT_OPT =
        "-o DPkg::Lock::Timeout=" + LOCK_TIMEOUT_SECONDS;

    /** guest 内锁文件相对 rootfs 路径（无活进程持有时才清）。 */
    public static final String[] LOCK_FILES = {
        "var/lib/dpkg/lock-frontend",
        "var/lib/dpkg/lock",
        "var/cache/apt/archives/lock",
        "var/lib/apt/lists/lock",
    };

    /** /proc 一行进程快照（宿主侧采集）。 */
    public static final class Proc {
        public final int pid;
        public final int ppid;
        public final String cmdline; // argv 以空格拼接
        public Proc(int pid, int ppid, String cmdline) {
            this.pid = pid; this.ppid = ppid;
            this.cmdline = cmdline == null ? "" : cmdline;
        }
    }

    /** /proc/<pid>/cmdline 原始字节（NUL 分隔）转空格拼接字符串。 */
    public static String parseCmdline(byte[] raw) {
        if (raw == null || raw.length == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (byte b : raw) {
            if (b == 0) { if (sb.length() > 0) sb.append(' '); }
            else sb.append((char) (b & 0xff));
        }
        return sb.toString().trim();
    }

    /** /proc/<pid>/stat 解析 ppid（comm 可能含空格/括号，从最后一个 ')' 后取）。 */
    public static int parsePpid(String stat) {
        if (stat == null) return -1;
        int close = stat.lastIndexOf(')');
        if (close < 0 || close + 2 >= stat.length()) return -1;
        String[] f = stat.substring(close + 2).trim().split("\\s+");
        // f[0]=state f[1]=ppid
        if (f.length < 2) return -1;
        try { return Integer.parseInt(f[1]); } catch (NumberFormatException e) { return -1; }
    }

    static String argv0Base(String cmdline) {
        if (cmdline == null) return "";
        String s = cmdline.trim();
        int sp = s.indexOf(' ');
        String a0 = sp < 0 ? s : s.substring(0, sp);
        int slash = a0.lastIndexOf('/');
        return slash >= 0 ? a0.substring(slash + 1) : a0;
    }

    /** 是否 apt/dpkg 类进程（eatmydata 包装的 apt-get 也算）。 */
    public static boolean isAptOrDpkg(String cmdline) {
        String b = argv0Base(cmdline);
        return b.equals("apt-get") || b.equals("apt") || b.equals("dpkg")
            || b.equals("eatmydata");
    }

    public static boolean hasAssemblerMarker(String cmdline) {
        if (cmdline == null) return false;
        for (String m : ASSEMBLER_MARKERS) if (cmdline.contains(m)) return true;
        return false;
    }

    private static Map<Integer, Proc> byPid(List<Proc> procs) {
        Map<Integer, Proc> map = new HashMap<>();
        if (procs != null) for (Proc p : procs) map.put(p.pid, p);
        return map;
    }
    private static Map<Integer, List<Integer>> childrenOf(List<Proc> procs) {
        Map<Integer, List<Integer>> kids = new HashMap<>();
        if (procs != null) for (Proc p : procs)
            kids.computeIfAbsent(p.ppid, k -> new ArrayList<>()).add(p.pid);
        return kids;
    }

    /** rootPid 的全部子孙 pid（不含自身）。 */
    public static Set<Integer> descendants(List<Proc> procs, int rootPid) {
        Map<Integer, List<Integer>> kids = childrenOf(procs);
        Set<Integer> out = new HashSet<>();
        Deque<Integer> stack = new ArrayDeque<>();
        stack.push(rootPid);
        while (!stack.isEmpty()) {
            int cur = stack.pop();
            for (int kid : kids.getOrDefault(cur, Collections.emptyList()))
                if (out.add(kid)) stack.push(kid);
        }
        return out;
    }

    private static int depth(Map<Integer, Proc> map, int pid) {
        int d = 0, cur = pid;
        Set<Integer> seen = new HashSet<>();
        while (map.containsKey(cur) && seen.add(cur)) {
            int ppid = map.get(cur).ppid;
            if (ppid <= 0 || ppid == cur || !map.containsKey(ppid)) break;
            cur = ppid; d++;
            if (d > 64) break;
        }
        return d;
    }

    /**
     * 找组装器残留 apt 进程树，返回终止顺序（深层子孙在前、祖先在后）。
     * excludeTreePids：当前流水线自己的 guest 根进程（子孙一并排除）；
     * excludeExactPids：app 自身 pid 等只排除本体（残留 proot 是 app 的
     * 子进程，整树排除会把残留一起放过）。
     * rootfsPath：proot 祖先命令行含此路径才向上追（防追到 app 主进程）。
     */
    public static List<Integer> findStaleKillList(List<Proc> procs, String rootfsPath,
                                                  Set<Integer> excludeTreePids,
                                                  Set<Integer> excludeExactPids) {
        Map<Integer, Proc> map = byPid(procs);
        Set<Integer> excluded = new HashSet<>();
        if (excludeExactPids != null) excluded.addAll(excludeExactPids);
        if (excludeTreePids != null) {
            for (int pid : excludeTreePids) {
                excluded.add(pid);
                excluded.addAll(descendants(procs, pid));
            }
        }
        Set<Integer> kill = new HashSet<>();
        if (procs != null) {
            for (Proc seed : procs) {
                if (excluded.contains(seed.pid)) continue;
                if (!isAptOrDpkg(seed.cmdline) || !hasAssemblerMarker(seed.cmdline))
                    continue;
                // 种子 + 全部子孙（dpkg/维护脚本）
                kill.add(seed.pid);
                kill.addAll(descendants(procs, seed.pid));
                // 向上追祖先：proot（含 rootfs 路径）或一次性 bash 脚本（含标记），
                // 只杀 apt 不杀 bash/proot 的话脚本会继续跑下一步与新流水线抢锁。
                int cur = seed.pid;
                Set<Integer> seen = new HashSet<>();
                while (seen.add(cur)) {
                    Proc p = map.get(cur);
                    if (p == null || p.ppid <= 0) break;
                    Proc parent = map.get(p.ppid);
                    if (parent == null || excluded.contains(parent.pid)) break;
                    boolean assemblerAncestor =
                        (rootfsPath != null && !rootfsPath.isEmpty()
                            && parent.cmdline.contains(rootfsPath))
                        || hasAssemblerMarker(parent.cmdline);
                    if (!assemblerAncestor) break;
                    // 祖先只杀本体（防脚本继续下一步），不带祖先的其他子孙
                    // （同父进程下可能有无关进程，误杀风险）
                    kill.add(parent.pid);
                    cur = parent.pid;
                }
            }
        }
        kill.removeAll(excluded);
        List<Integer> out = new ArrayList<>(kill);
        out.sort((a, b) -> Integer.compare(depth(map, b), depth(map, a)));
        return out;
    }
}
