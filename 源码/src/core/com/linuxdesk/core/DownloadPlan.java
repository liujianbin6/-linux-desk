package com.linuxdesk.core;

import java.util.*;

/**
 * 下载竞速计划：境内线路优先（jsDelivr 三节点 + gh-proxy 两节点）+ GitHub 直连兜底。
 * 竞速规则：各线路并发探测（Range 0-0），第一个成功回应的胜出开始正式下载；
 * 断点续传：本地已有字节数发 Range，服务端回 206 且 Content-Range 起点对齐才续，
 * 回 200 则从头下。sha256 必验，失败换线路重下（由上层调度，本类给纯逻辑）。
 */
public final class DownloadPlan {
    private DownloadPlan() {}

    public static final class Mirror {
        public final String name, url;
        public Mirror(String name, String url) { this.name = name; this.url = url; }
        public String toString() { return name + " " + url; }
    }

    /**
     * 由 GitHub Release 直链生成竞速线路。
     * 输入形如 https://github.com/<owner>/<repo>/releases/download/<tag>/<file>
     * jsDelivr 只代理仓库文件（gh/<owner>/<repo>@<tag>/<path>），Release 资产走
     * gh-proxy 前缀与直连；若 manifest 直接给出 urls，则优先用 manifest 的。
     */
    public static List<Mirror> mirrorsFor(String directUrl) {
        List<Mirror> out = new ArrayList<>();
        if (directUrl == null || directUrl.isEmpty()) return out;
        String[] gh = parseGithubRelease(directUrl);
        if (gh != null) {
            // gh: owner, repo, tag, file
            String assetPath = gh[0] + "/" + gh[1] + "@" + gh[2] + "/" + gh[3];
            out.add(new Mirror("jsDelivr 主节点", "https://cdn.jsdelivr.net/gh/" + assetPath));
            out.add(new Mirror("jsDelivr 快速节点", "https://fastly.jsdelivr.net/gh/" + assetPath));
            out.add(new Mirror("jsDelivr 备用节点", "https://testingcf.jsdelivr.net/gh/" + assetPath));
        }
        out.add(new Mirror("gh-proxy 线路", "https://gh-proxy.com/" + directUrl));
        out.add(new Mirror("ghproxy 镜像", "https://mirror.ghproxy.com/" + directUrl));
        out.add(new Mirror("GitHub 直连", directUrl));
        return out;
    }

    /** manifest 给的 urls 优先，缺项时用直链推导补齐，去重保序。 */
    public static List<Mirror> merge(List<String> manifestUrls, String directUrl) {
        List<Mirror> out = new ArrayList<>(); Set<String> seen = new HashSet<>();
        if (manifestUrls != null) {
            int i = 1;
            for (String u : manifestUrls)
                if (u != null && !u.isEmpty() && seen.add(u)) out.add(new Mirror("线路" + (i++), u));
        }
        for (Mirror m : mirrorsFor(directUrl)) if (seen.add(m.url)) out.add(m);
        return out;
    }

    static String[] parseGithubRelease(String url) {
        String pre = "https://github.com/";
        if (!url.startsWith(pre)) return null;
        String[] parts = url.substring(pre.length()).split("/");
        // owner/repo/releases/download/tag/file...
        if (parts.length < 6 || !"releases".equals(parts[2]) || !"download".equals(parts[3])) return null;
        StringBuilder file = new StringBuilder();
        for (int i = 5; i < parts.length; i++) { if (file.length() > 0) file.append('/'); file.append(parts[i]); }
        return new String[]{parts[0], parts[1], parts[4], file.toString()};
    }

    /** 竞速裁决：记录各线路探测结果，第一个成功者胜出，其余取消。 */
    public static final class Race {
        private int winner = -1;
        private final boolean[] failed;
        public Race(int lanes) { failed = new boolean[lanes]; }
        /** @return true 表示本线路胜出（应开始下载），false 表示已有胜者或本线路失败。 */
        public synchronized boolean report(int lane, boolean ok) {
            if (winner >= 0) return false;
            if (!ok) { failed[lane] = true; return false; }
            winner = lane; return true;
        }
        public synchronized int winner() { return winner; }
        public synchronized boolean allFailed() {
            if (winner >= 0) return false;
            for (boolean f : failed) if (!f) return false;
            return true;
        }
        /** 失败后换下一条未试线路的下标，-1 表示无。 */
        public synchronized int nextUntried(int after) {
            for (int i = after + 1; i < failed.length; i++) if (!failed[i] && i != winner) return i;
            return -1;
        }
    }

    /** 断点续传决策。 */
    public enum Resume { FRESH, APPEND, RESTART, ALREADY_COMPLETE }
    public static Resume decideResume(long localBytes, long totalBytes, int httpStatus, long contentRangeStart) {
        if (totalBytes > 0 && localBytes >= totalBytes) return Resume.ALREADY_COMPLETE;
        if (localBytes <= 0) return Resume.FRESH;
        if (httpStatus == 206 && contentRangeStart == localBytes) return Resume.APPEND;
        if (httpStatus == 416 && totalBytes > 0 && localBytes >= totalBytes) return Resume.ALREADY_COMPLETE;
        return Resume.RESTART; // 服务端不支持 Range 或起点不对齐，从头下
    }
    public static String rangeHeader(long from) { return "bytes=" + from + "-"; }
    /** 解析 Content-Range: bytes 123-456/789，返回 {start,end,total}，失败返回 null。 */
    public static long[] parseContentRange(String v) {
        if (v == null) return null;
        try {
            String t = v.trim().toLowerCase(Locale.ROOT);
            if (!t.startsWith("bytes ")) return null;
            t = t.substring(6);
            int dash = t.indexOf('-'), slash = t.indexOf('/');
            long start = Long.parseLong(t.substring(0, dash).trim());
            long end = Long.parseLong(t.substring(dash + 1, slash).trim());
            String tot = t.substring(slash + 1).trim();
            long total = "*".equals(tot) ? -1 : Long.parseLong(tot);
            return new long[]{start, end, total};
        } catch (Exception e) { return null; }
    }

    /** 真实进度：百分比、速度、剩余秒数、中文文案。 */
    public static final class Progress {
        public final long done, total;
        public Progress(long done, long total) { this.done = done; this.total = total; }
        public int percent() { return total <= 0 ? 0 : (int) Math.min(100, done * 100 / total); }
        public static String humanBytes(long b) {
            if (b < 1024) return b + " B";
            String[] u = {"KB", "MB", "GB", "TB"};
            double v = b; int i = -1;
            while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
            return String.format(Locale.ROOT, "%.1f %s", v, u[i]);
        }
        public String describe(long bytesPerSec) {
            String base = total > 0
                ? humanBytes(done) + " / " + humanBytes(total) + "（" + percent() + "%）"
                : humanBytes(done);
            if (bytesPerSec > 0 && total > done) {
                long eta = (total - done) / bytesPerSec;
                base += "，速度 " + humanBytes(bytesPerSec) + "/s，还需约 " + humanEta(eta);
            }
            return base;
        }
        public static String humanEta(long sec) {
            if (sec < 60) return sec + " 秒";
            if (sec < 3600) return (sec / 60) + " 分 " + (sec % 60) + " 秒";
            return (sec / 3600) + " 小时 " + ((sec % 3600) / 60) + " 分";
        }
    }

    /** 速度估算：滑动窗口样本。 */
    public static final class SpeedMeter {
        private long lastTime = -1, lastBytes = 0; private double ema = 0;
        public synchronized long sample(long nowMs, long totalBytes) {
            if (lastTime < 0) { lastTime = nowMs; lastBytes = totalBytes; return 0; }
            long dt = nowMs - lastTime;
            if (dt < 200) return (long) ema;
            double inst = (totalBytes - lastBytes) * 1000.0 / dt;
            ema = ema == 0 ? inst : ema * 0.6 + inst * 0.4;
            lastTime = nowMs; lastBytes = totalBytes;
            return (long) ema;
        }
    }
}
