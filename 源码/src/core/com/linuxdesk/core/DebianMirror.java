package com.linuxdesk.core;

import java.util.*;

/**
 * Debian 镜像线路（首启设备端组装）：清华为主，中科大、阿里云、官方兜底。
 * 2026-12-24 构建机实测四条线路 InRelease / Packages.gz / 样本 .deb 全部可达且支持 Range。
 * 竞速方式：首启先并发探测各线路 InRelease，按回应先后排序选主线路，
 * 后续文件按此顺序逐个尝试（失败换下一条），不逐文件重复探测。
 */
public final class DebianMirror {
    private DebianMirror() {}

    public static final String CODENAME = "trixie";
    public static final String[] COMPONENTS = {"main", "contrib", "non-free", "non-free-firmware"};
    public static final String[] SUITES = {"trixie", "trixie-updates", "trixie-security"};

    public static final class Line {
        public final String name;        // 中文名
        public final String debianBase;  // .../debian
        public final String securityBase;// .../debian-security
        public Line(String name, String debianBase, String securityBase) {
            this.name = name; this.debianBase = debianBase; this.securityBase = securityBase;
        }
        public String baseForSuite(String suite) {
            return suite.endsWith("-security") ? securityBase : debianBase;
        }
        /** 仓库相对路径 -> 本线路完整 URL。security 包的 Filename 同样以 pool/ 开头，挂 securityBase。 */
        public String url(String suite, String relativePath) {
            return baseForSuite(suite) + "/" + relativePath;
        }
        public String inReleaseUrl(String suite) {
            return baseForSuite(suite) + "/dists/" + suite + "/InRelease";
        }
        public String packagesUrl(String suite, String component) {
            return baseForSuite(suite) + "/dists/" + suite + "/" + component
                + "/binary-arm64/Packages.gz";
        }
        public String packagesRelative(String suite, String component) {
            return component + "/binary-arm64/Packages.gz";
        }
    }

    /** 线路表：清华第一（用户定案），其余兜底。 */
    public static final Line[] LINES = {
        new Line("清华镜像", "https://mirrors.tuna.tsinghua.edu.cn/debian",
            "https://mirrors.tuna.tsinghua.edu.cn/debian-security"),
        new Line("中科大镜像", "https://mirrors.ustc.edu.cn/debian",
            "https://mirrors.ustc.edu.cn/debian-security"),
        new Line("阿里云镜像", "https://mirrors.aliyun.com/debian",
            "https://mirrors.aliyun.com/debian-security"),
        new Line("Debian 官方", "https://deb.debian.org/debian",
            "https://deb.debian.org/debian-security"),
    };

    /** 某相对路径在各线路的下载候选（按给定线路顺序）。 */
    public static List<DownloadPlan.Mirror> mirrorsFor(List<Line> order, String suite, String relativePath) {
        List<DownloadPlan.Mirror> out = new ArrayList<>();
        for (Line l : order) out.add(new DownloadPlan.Mirror(l.name, l.url(suite, relativePath)));
        return out;
    }

    /** 探测结果排序：成功且快的在前，失败的按原序排后兜底（探测失败不等于下载失败）。 */
    public static List<Line> orderByProbe(Map<Line, Long> probeMs) {
        List<Line> ok = new ArrayList<>(), rest = new ArrayList<>();
        for (Line l : LINES) {
            Long ms = probeMs.get(l);
            if (ms != null && ms >= 0) ok.add(l); else rest.add(l);
        }
        ok.sort(Comparator.comparingLong(l -> probeMs.get(l)));
        // 清华可用时保持第一（用户定案清华为主；竞速只决定兜底顺序与清华不可用时谁先上）
        Line tsinghua = LINES[0];
        if (ok.contains(tsinghua)) { ok.remove(tsinghua); ok.add(0, tsinghua); }
        ok.addAll(rest);
        return ok;
    }

    /** apt sources.list（按所选主线路生成，含 updates/security；设置切换沿用 AptSources 语义）。 */
    public static String sourcesList(Line line) {
        return sourcesList(line, true);
    }

    /**
     * apt sources.list（指定协议）。https=false 为 http 兜底源（v1.6 双保险之二）：
     * Debian 仓库索引与包都有 GPG 签名/sha256 校验，http 传输不降完整性；
     * guest CA 束不可用导致 https 全线验签失败时，自动切 http 重试不中断。
     */
    public static String sourcesList(Line line, boolean https) {
        String comp = String.join(" ", COMPONENTS);
        String debian = https ? line.debianBase : toHttp(line.debianBase);
        String security = https ? line.securityBase : toHttp(line.securityBase);
        StringBuilder sb = new StringBuilder();
        sb.append("# Linux桌面 生成（").append(line.name)
          .append(https ? "，首启组装写入）\n" : " http 兜底源，首启组装写入）\n");
        sb.append("deb ").append(debian).append(' ').append(CODENAME).append(' ').append(comp).append('\n');
        sb.append("deb ").append(debian).append(' ').append(CODENAME).append("-updates ").append(comp).append('\n');
        sb.append("deb ").append(security).append(' ').append(CODENAME).append("-security ").append(comp).append('\n');
        return sb.toString();
    }

    /** https 地址转 http（已是 http 原样返回）。 */
    public static String toHttp(String url) {
        return url.startsWith("https://") ? "http://" + url.substring(8) : url;
    }
}
