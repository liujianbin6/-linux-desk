package com.linuxdesk.core;

/** 定时更新策略：间隔（每天/每周/关闭）→ JobScheduler 周期、到期判定、版本比较。 */
public final class UpdatePolicy {
    private UpdatePolicy() {}
    public static long periodMs(String interval) {
        if ("daily".equals(interval)) return 24L * 3600 * 1000;
        if ("weekly".equals(interval)) return 7L * 24 * 3600 * 1000;
        return -1; // off
    }
    public static String chineseName(String interval) {
        if ("daily".equals(interval)) return "每天检查一次";
        if ("weekly".equals(interval)) return "每周检查一次";
        return "关闭自动检查";
    }
    public static boolean due(String interval, long lastCheckMs, long nowMs) {
        long p = periodMs(interval);
        if (p < 0) return false;
        return lastCheckMs <= 0 || nowMs - lastCheckMs >= p;
    }
    /** 版本比较：点分数字，返回 -1/0/1。非数字段按 0 处理。 */
    public static int compareVersion(String a, String b) {
        String[] pa = (a == null ? "0" : a).split("[.-]"), pb = (b == null ? "0" : b).split("[.-]");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int va = i < pa.length ? num(pa[i]) : 0;
            int vb = i < pb.length ? num(pb[i]) : 0;
            if (va != vb) return va < vb ? -1 : 1;
        }
        return 0;
    }
    private static int num(String s) {
        try { return Integer.parseInt(s.replaceAll("[^0-9]", "")); } catch (Exception e) { return 0; }
    }
    public static boolean hasUpdate(String current, String latest) {
        return latest != null && !latest.isEmpty() && compareVersion(latest, current) > 0;
    }
}
