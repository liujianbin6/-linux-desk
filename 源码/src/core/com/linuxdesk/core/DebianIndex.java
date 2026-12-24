package com.linuxdesk.core;

import java.io.*;
import java.util.*;

/**
 * Debian 软件包索引解析与依赖闭包（首启组装最小系统用）：
 * - Packages 文件（RFC822 stanza）解析：包名/版本/架构/Filename/Size/SHA256/Depends/Pre-Depends/Provides。
 * - InRelease 解析：SHA256 段给出各索引文件哈希，下载后逐项校验（哈希链第一环）；
 *   InRelease 本身的签名由 guest 内 apt/sqv 在装全量前验证（第二环）。
 * - 依赖闭包：Depends/Pre-Depends 展开，备选依赖取第一个可满足者，虚拟包经 Provides 解析，
 *   版本约束用 Debian 版本比较校验；输出拓扑顺序（依赖在前，Pre-Depends 最优先）。
 */
public final class DebianIndex {
    private DebianIndex() {}

    public static final class Pkg {
        public String name = "", version = "", arch = "", filename = "", sha256 = "";
        public String suite = "", component = "";
        public long size = -1;
        public String depends = "", preDepends = "", recommends = "", provides = "";
        public boolean essential = false;
        public Map<String, String> fields = new LinkedHashMap<>();
        public String toString() { return name + " " + version; }
    }

    // 流式解析只保留组装需要的字段；Description 等大字段逐行丢弃，禁止整文件入内存。
    // 真机教训（v1.2）：trixie main Packages 解压 56MB/68200 包，整文件 String+split 爆 384MB 堆。
    private static boolean wantedField(String key) {
        switch (key) {
            case "Package": case "Version": case "Architecture": case "Filename":
            case "Size": case "SHA256": case "Depends": case "Pre-Depends":
            case "Provides": case "Essential":
                return true;
            default: return false;
        }
    }

    /**
     * 流式解析 Packages（已解压的字符流），同名只留最高版本进 byName（arm64/all）。
     * 内存有界：单 stanza 临时字段 + 每包一个瘦身 Pkg，不驻留全字段。
     * 返回本文件读到的 stanza 数。
     */
    public static int parsePackages(BufferedReader in, String suite, String component,
                                    Map<String, Pkg> byName) throws IOException {
        int count = 0;
        Pkg cur = null;
        String key = null;
        boolean keepLine = false;
        String line;
        while ((line = in.readLine()) != null) {
            if (line.isEmpty()) {
                if (cur != null) { count++; offer(byName, cur); cur = null; }
                key = null; keepLine = false;
                continue;
            }
            char c0 = line.charAt(0);
            if (c0 == ' ' || c0 == '\t') {
                // 续行：只拼保留字段（Depends 偶有折行），其余直接丢
                if (cur != null && keepLine && key != null) appendField(cur, key, line.trim());
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) { keepLine = false; continue; }
            key = line.substring(0, colon);
            keepLine = wantedField(key);
            if (!keepLine) continue;
            if (cur == null) { cur = new Pkg(); cur.suite = suite; cur.component = component; }
            setField(cur, key, line.substring(colon + 1).trim());
        }
        if (cur != null) { count++; offer(byName, cur); }
        return count;
    }

    private static void offer(Map<String, Pkg> byName, Pkg p) {
        if (p.name.isEmpty() || p.filename.isEmpty()) return;
        if (!"arm64".equals(p.arch) && !"all".equals(p.arch)) return;
        Pkg old = byName.get(p.name);
        if (old == null || compareVersions(p.version, old.version) > 0) byName.put(p.name, p);
    }

    private static void setField(Pkg p, String key, String v) {
        switch (key) {
            case "Package": p.name = v; break;
            case "Version": p.version = v; break;
            case "Architecture": p.arch = "arm64".equals(v) ? "arm64" : "all".equals(v) ? "all" : v; break;
            case "Filename": p.filename = v; break;
            case "SHA256": p.sha256 = v; break;
            case "Depends": p.depends = v; break;
            case "Pre-Depends": p.preDepends = v; break;
            case "Provides": p.provides = v; break;
            case "Essential": p.essential = "yes".equals(v); break;
            case "Size":
                try { p.size = Long.parseLong(v); } catch (NumberFormatException e) { p.size = -1; }
                break;
            default: break;
        }
    }

    private static void appendField(Pkg p, String key, String v) {
        switch (key) {
            case "Depends": p.depends = p.depends.isEmpty() ? v : p.depends + " " + v; break;
            case "Pre-Depends": p.preDepends = p.preDepends.isEmpty() ? v : p.preDepends + " " + v; break;
            case "Provides": p.provides = p.provides.isEmpty() ? v : p.provides + " " + v; break;
            default: break;
        }
    }

    /** 小文本兼容入口（测试/小索引）：内部仍走流式，不 split 整串。 */
    public static List<Pkg> parsePackages(String text, String suite, String component) {
        Map<String, Pkg> byName = new LinkedHashMap<>();
        try {
            parsePackages(new BufferedReader(new StringReader(text == null ? "" : text)),
                suite, component, byName);
        } catch (IOException impossible) { /* StringReader 不抛 */ }
        return new ArrayList<>(byName.values());
    }

    /** RFC822 stanza 通用解析（小文本：dpkg status / control 共用，逐行不 split）。 */
    public static List<Map<String, String>> parseStanzas(String text) {
        List<Map<String, String>> out = new ArrayList<>();
        if (text == null) return out;
        Map<String, String> cur = null;
        String key = null;
        try (BufferedReader in = new BufferedReader(new StringReader(text))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.trim().isEmpty()) {
                    if (cur != null && !cur.isEmpty()) out.add(cur);
                    cur = null; key = null;
                    continue;
                }
                if ((line.startsWith(" ") || line.startsWith("\t")) && cur != null && key != null) {
                    cur.put(key, cur.get(key) + "\n" + line.trim());
                    continue;
                }
                int colon = line.indexOf(':');
                if (colon <= 0) continue;
                if (cur == null) cur = new LinkedHashMap<>();
                key = line.substring(0, colon).trim();
                cur.put(key, line.substring(colon + 1).trim());
            }
        } catch (IOException impossible) { /* StringReader 不抛 */ }
        if (cur != null && !cur.isEmpty()) out.add(cur);
        return out;
    }

    /** InRelease SHA256 段流式解析（文件逐行读，不整文件入内存）。 */
    public static Map<String, String[]> parseInReleaseSha256(BufferedReader in) throws IOException {
        Map<String, String[]> out = new LinkedHashMap<>();
        boolean inSha = false;
        String line;
        while ((line = in.readLine()) != null) {
            if (line.startsWith("SHA256:")) { inSha = true; continue; }
            if (inSha) {
                if (!line.startsWith(" ") && !line.startsWith("\t")) break;
                String[] parts = line.trim().split("\\s+");
                if (parts.length >= 3) out.put(parts[2], new String[]{parts[0], parts[1]});
            }
        }
        return out;
    }

    /** InRelease 的 SHA256 段：相对路径 -> {sha256, size}。 */
    public static Map<String, String[]> parseInReleaseSha256(String inReleaseText) {
        Map<String, String[]> out = new LinkedHashMap<>();
        boolean inSha = false;
        for (String line : inReleaseText.split("\n")) {
            if (line.startsWith("SHA256:")) { inSha = true; continue; }
            if (inSha) {
                if (!line.startsWith(" ") && !line.startsWith("\t")) break;
                String[] parts = line.trim().split("\\s+");
                if (parts.length >= 3) out.put(parts[2], new String[]{parts[0], parts[1]});
            }
        }
        return out;
    }
    /** InRelease 的 Date 字段（定时更新检查用）。 */
    public static String parseInReleaseDate(String inReleaseText) {
        for (String line : inReleaseText.split("\n"))
            if (line.startsWith("Date:")) return line.substring(5).trim();
        return "";
    }
    /** 校验索引文件哈希是否与 InRelease 登记一致。 */
    public static boolean verifyIndexHash(Map<String, String[]> inReleaseSha,
                                          String relativePath, String actualSha256, long actualSize) {
        String[] rec = inReleaseSha.get(relativePath);
        if (rec == null) return false;
        return rec[0].equalsIgnoreCase(actualSha256)
            && Long.parseLong(rec[1]) == actualSize;
    }

    // ---- 依赖表达式 ----
    public static final class Dep {
        public String name = "", op = "", version = "";
        public boolean satisfiedBy(String candidateVersion) {
            if (op.isEmpty()) return true;
            int cmp = compareVersions(candidateVersion, version);
            switch (op) {
                case "<<": return cmp < 0;
                case "<=": return cmp <= 0;
                case "=": return cmp == 0;
                case ">=": return cmp >= 0;
                case ">>": return cmp > 0;
                default: return true;
            }
        }
    }
    /** 解析 Depends 串：逗号分项，每项可含 | 备选；返回每项的备选列表。 */
    public static List<List<Dep>> parseDepends(String expr) {
        List<List<Dep>> out = new ArrayList<>();
        if (expr == null || expr.trim().isEmpty()) return out;
        for (String item : expr.split(",")) {
            List<Dep> alts = new ArrayList<>();
            for (String alt : item.split("\\|")) {
                Dep d = parseDep(alt.trim());
                if (d != null) alts.add(d);
            }
            if (!alts.isEmpty()) out.add(alts);
        }
        return out;
    }
    static Dep parseDep(String s) {
        if (s.isEmpty()) return null;
        Dep d = new Dep();
        int paren = s.indexOf('(');
        String namePart = paren >= 0 ? s.substring(0, paren).trim() : s;
        // 去掉架构限定（:any / :arm64）与构建限定 [...]
        int colon = namePart.indexOf(':');
        if (colon > 0) namePart = namePart.substring(0, colon);
        int bracket = namePart.indexOf('[');
        if (bracket > 0) namePart = namePart.substring(0, bracket).trim();
        d.name = namePart.trim();
        if (paren >= 0) {
            int close = s.indexOf(')', paren);
            String inside = s.substring(paren + 1, close > paren ? close : s.length()).trim();
            String[] parts = inside.split("\\s+", 2);
            if (parts.length == 2) { d.op = parts[0]; d.version = parts[1].trim(); }
        }
        return d.name.isEmpty() ? null : d;
    }

    /** Debian 版本比较（epoch:upstream-revision，dpkg 算法）。 */
    public static int compareVersions(String a, String b) {
        String[] ea = splitEpoch(a), eb = splitEpoch(b);
        int c = Integer.compare(Integer.parseInt(ea[0]), Integer.parseInt(eb[0]));
        if (c != 0) return c;
        String[] ra = splitRevision(ea[1]), rb = splitRevision(eb[1]);
        c = verrevcmp(ra[0], rb[0]);
        if (c != 0) return c;
        return verrevcmp(ra[1], rb[1]);
    }
    private static String[] splitEpoch(String v) {
        int colon = v.indexOf(':');
        if (colon > 0 && v.substring(0, colon).matches("[0-9]+"))
            return new String[]{v.substring(0, colon), v.substring(colon + 1)};
        return new String[]{"0", v};
    }
    private static String[] splitRevision(String v) {
        int dash = v.lastIndexOf('-');
        if (dash > 0) return new String[]{v.substring(0, dash), v.substring(dash + 1)};
        return new String[]{v, "0"};
    }
    private static int order(char c) {
        if (Character.isDigit(c)) return 0;
        if (Character.isLetter(c)) return c;
        if (c == '~') return -1;
        if (c == 0) return 0;
        return c + 256;
    }
    private static int verrevcmp(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() || j < b.length()) {
            int firstDiff = 0;
            while ((i < a.length() && !Character.isDigit(a.charAt(i)))
                || (j < b.length() && !Character.isDigit(b.charAt(j)))) {
                int ac = order(i < a.length() ? a.charAt(i) : 0);
                int bc = order(j < b.length() ? b.charAt(j) : 0);
                if (ac != bc) return ac - bc;
                i++; j++;
            }
            while (i < a.length() && a.charAt(i) == '0') i++;
            while (j < b.length() && b.charAt(j) == '0') j++;
            while (i < a.length() && j < b.length()
                && Character.isDigit(a.charAt(i)) && Character.isDigit(b.charAt(j))) {
                if (firstDiff == 0) firstDiff = a.charAt(i) - b.charAt(j);
                i++; j++;
            }
            if (i < a.length() && Character.isDigit(a.charAt(i))) return 1;
            if (j < b.length() && Character.isDigit(b.charAt(j))) return -1;
            if (firstDiff != 0) return firstDiff;
        }
        return 0;
    }

    // ---- 闭包求解 ----
    public static final class Closure {
        public final List<Pkg> ordered = new ArrayList<>(); // 依赖在前
        public final List<String> missing = new ArrayList<>();
        public long totalDownloadBytes = 0;
    }

    /**
     * 由种子包求 Depends/Pre-Depends 闭包（不含 Recommends，最小系统口径与 debootstrap minbase 一致）。
     * 同名多版本（trixie 与 security）取版本高者；虚拟包经 Provides 解析（取第一个提供者）。
     */
    public static Closure resolveClosure(List<Pkg> index, List<String> seeds) {
        Map<String, Pkg> byName = new HashMap<>();
        Map<String, Pkg> provider = new HashMap<>();
        for (Pkg p : index) {
            if (!"arm64".equals(p.arch) && !"all".equals(p.arch)) continue;
            Pkg cur = byName.get(p.name);
            if (cur == null || compareVersions(p.version, cur.version) > 0) byName.put(p.name, p);
        }
        for (Pkg p : byName.values()) {
            for (List<Dep> item : parseDepends(p.provides)) {
                for (Dep d : item) provider.putIfAbsent(d.name, p);
            }
        }
        Closure closure = new Closure();
        Map<String, Pkg> chosen = new LinkedHashMap<>();
        Deque<String> queue = new ArrayDeque<>(seeds);
        Set<String> queued = new HashSet<>(seeds);
        while (!queue.isEmpty()) {
            String name = queue.removeFirst();
            if (chosen.containsKey(name)) continue;
            Pkg p = byName.get(name);
            if (p == null) p = provider.get(name);
            if (p == null) { closure.missing.add(name); continue; }
            chosen.put(p.name, p);
            for (String expr : new String[]{p.preDepends, p.depends}) {
                for (List<Dep> alts : parseDepends(expr)) {
                    Pkg pick = null;
                    for (Dep d : alts) {
                        Pkg cand = byName.get(d.name);
                        if (cand == null) cand = provider.get(d.name);
                        if (cand != null && d.satisfiedBy(cand.version)) { pick = cand; break; }
                    }
                    if (pick == null) {
                        closure.missing.add(alts.get(0).name + "（" + p.name + " 依赖）");
                    } else if (!chosen.containsKey(pick.name) && queued.add(pick.name)) {
                        queue.addLast(pick.name);
                    }
                }
            }
        }
        // 拓扑排序：Pre-Depends 边权重最高先行，环时按名打破（dpkg configure 兜底）
        Map<String, Set<String>> edges = new HashMap<>(); // pkg -> 必须先于它的包
        for (Pkg p : chosen.values()) {
            Set<String> before = new HashSet<>();
            for (String expr : new String[]{p.preDepends, p.depends}) {
                for (List<Dep> alts : parseDepends(expr)) {
                    for (Dep d : alts) {
                        Pkg cand = chosen.get(d.name);
                        if (cand == null) {
                            Pkg prov = provider.get(d.name);
                            if (prov != null) cand = chosen.get(prov.name);
                        }
                        if (cand != null && !cand.name.equals(p.name)) { before.add(cand.name); break; }
                    }
                }
            }
            edges.put(p.name, before);
        }
        Set<String> emitted = new HashSet<>();
        List<Pkg> remaining = new ArrayList<>(chosen.values());
        remaining.sort(Comparator.comparing(p -> p.name));
        while (!remaining.isEmpty()) {
            Pkg next = null;
            for (Pkg p : remaining) {
                if (emitted.containsAll(edges.getOrDefault(p.name, Collections.emptySet()))) { next = p; break; }
            }
            if (next == null) next = remaining.get(0); // 环：按名取一个打破
            remaining.remove(next);
            emitted.add(next.name);
            closure.ordered.add(next);
            if (next.size > 0) closure.totalDownloadBytes += next.size;
        }
        return closure;
    }
}
