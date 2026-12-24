package com.linuxdesk.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * 首启引导流水线状态机：设备自检 → phantom 引导 → 竞速下载 → sha256 校验 →
 * 安全解包 → 配置系统 → 就绪。幂等 stages：每步完成落盘标记，中断重进从断点续，
 * 已完成步不重做。每次启动跑 FIXES 迁移清单（版本化、只跑一次、按序）。
 */
public final class SetupPipeline {
    public enum Stage {
        SELF_CHECK("设备自检"), PHANTOM_GUIDE("解除进程限制"), DOWNLOAD("下载系统"),
        VERIFY("校验文件"), EXTRACT("解包系统"), CONFIGURE("配置系统"), READY("就绪");
        public final String chinese;
        Stage(String c) { chinese = c; }
    }

    private final EnumSet<Stage> done = EnumSet.noneOf(Stage.class);
    private String container = "debian";
    private int fixesApplied = 0;

    public boolean isDone(Stage s) { return done.contains(s); }
    public boolean isReady() { return done.contains(Stage.READY); }
    public String container() { return container; }
    public int fixesApplied() { return fixesApplied; }

    /** 下一个待做阶段；全部完成返回 null。READY 只在 CONFIGURE 完成后可达。 */
    public Stage next() {
        for (Stage s : Stage.values()) if (!done.contains(s)) return s;
        return null;
    }
    /** 标记完成（幂等：重复标记无副作用；跳步拒绝，返回 false）。 */
    public boolean markDone(Stage s) {
        if (done.contains(s)) return true;
        for (Stage prev : Stage.values()) {
            if (prev == s) break;
            if (!done.contains(prev)) return false; // 前置未完成，不许跳步
        }
        done.add(s);
        return true;
    }
    /** 重置某步及其后续（校验失败重下、解包失败重解时用）。 */
    public void resetFrom(Stage s) {
        boolean clearing = false;
        for (Stage cur : Stage.values()) {
            if (cur == s) clearing = true;
            if (clearing) done.remove(cur);
        }
    }
    public int progressPercent() { return done.size() * 100 / Stage.values().length; }

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        sb.append("container=").append(container).append('\n');
        sb.append("fixes=").append(fixesApplied).append('\n');
        for (Stage s : Stage.values()) if (done.contains(s)) sb.append("done.").append(s.name()).append("=1\n");
        return sb.toString();
    }
    public static SetupPipeline parse(String text, String container) {
        SetupPipeline p = new SetupPipeline();
        p.container = container == null ? "debian" : container;
        if (text == null) return p;
        for (String line : text.split("\n")) {
            line = line.trim();
            if (line.startsWith("done.") && line.endsWith("=1")) {
                try { p.done.add(Stage.valueOf(line.substring(5, line.length() - 2))); }
                catch (IllegalArgumentException ignored) {}
            } else if (line.startsWith("fixes=")) {
                try { p.fixesApplied = Integer.parseInt(line.substring(6)); } catch (Exception ignored) {}
            } else if (line.startsWith("container=")) {
                p.container = line.substring(10);
            }
        }
        // 一致性修复：出现跳步（旧版/损坏）时截断到第一个缺口
        for (Stage s : Stage.values()) {
            if (!p.done.contains(s)) { p.resetFrom(nextAfter(s)); break; }
        }
        return p;
    }
    private static Stage nextAfter(Stage s) {
        Stage[] v = Stage.values();
        return s.ordinal() + 1 < v.length ? v[s.ordinal() + 1] : s;
    }
    public void save(File f) throws IOException {
        File parent = f.getParentFile(); if (parent != null) parent.mkdirs();
        try (OutputStream o = new FileOutputStream(f)) { o.write(serialize().getBytes(StandardCharsets.UTF_8)); }
    }
    public static SetupPipeline load(File f, String container) {
        try {
            if (!f.isFile()) return parse(null, container);
            return parse(new String(Settings.readAll(f), StandardCharsets.UTF_8), container);
        } catch (IOException e) { return parse(null, container); }
    }

    // ---- FIXES 迁移清单：每次启动检查，新增修复往后追加，永不改旧条目 ----
    public static final class Fix {
        public final int version; public final String id, chineseDesc;
        Fix(int v, String id, String d) { version = v; this.id = id; chineseDesc = d; }
    }
    public static final Fix[] FIXES = {
        new Fix(1, "resolv-conf", "写入 DNS 配置（223.5.5.5 / 8.8.8.8）"),
        new Fix(2, "apt-cn-source", "apt 切换境内镜像源"),
        new Fix(3, "graphics-env", "按图形档位写 guest 图形配置"),
        new Fix(4, "desktop-script", "写入桌面启动脚本（dbus+XFCE，减进程配方）"),
        new Fix(5, "firefox-nosandbox", "Firefox 关沙盒配置（proot 无 namespace）"),
        new Fix(6, "sudo-nopasswd", "普通用户 sudo 免密"),
        new Fix(7, "clipboard-dir", "建立剪贴板桥目录"),
        new Fix(8, "runtime-dir", "建立 XDG_RUNTIME_DIR 目录"),
        new Fix(9, "graphics-conf", "图形配置双写 graphics.env + graphics.conf（与 rootfs start-desktop 对齐）"),
        new Fix(10, "desktop-script-v2", "桌面脚本 v2（等 X socket、日志落盘、降档 env 不被覆盖）"),
        new Fix(11, "xkb-fonts", "补装 xkb-data 与 xfonts-base（X server 键盘/默认字体必需）"),
        new Fix(12, "desktop-script-v3", "桌面脚本 v3（llvmpipe 关合成器+强制软件 GL，图形探针降档配套）"),
        new Fix(13, "stability-v4", "稳定性加固 v2.5：桌面脚本 v4（单实例锁防双开/启动前杀净/日志轮转/ICE-unix 预建/pm-is-supported 桩/假 system bus/退出标记）"),
    };
    /** 本次启动待跑的修复（版本号大于已应用的，按序）。 */
    public List<Fix> pendingFixes() {
        List<Fix> out = new ArrayList<>();
        for (Fix f : FIXES) if (f.version > fixesApplied) out.add(f);
        return out;
    }
    public void markFixApplied(int version) { if (version > fixesApplied) fixesApplied = version; }
}
