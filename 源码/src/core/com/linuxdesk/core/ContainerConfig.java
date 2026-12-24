package com.linuxdesk.core;

import java.util.*;

/**
 * 配置驱动容器格式（自研 yaml 子集，借 tiny .tiny.yaml 思路）：
 * <pre>
 * name: debian
 * title: Debian 桌面
 * distro: debian13
 * rootfs: containers/debian/rootfs
 * user: user
 * boot: /usr/local/bin/linuxdesk-desktop
 * features: [desktop, audio, clipboard]
 * options:
 *   gpu: auto
 *   apt_source: cn
 * quick_commands:
 *   - name: 装办公软件
 *     cmd: sudo apt-get install -y libreoffice
 * </pre>
 * 只解析本格式需要的子集：顶层标量、内联列表、options 映射、quick_commands 列表。
 */
public final class ContainerConfig {
    public String name = "debian", title = "Debian 桌面", distro = "debian13";
    public String rootfs = "", user = "user", boot = "/usr/local/bin/linuxdesk-desktop";
    public String version = "1.0.0";
    public List<String> features = new ArrayList<>(Arrays.asList("desktop", "audio", "clipboard", "sdcard"));
    public Map<String, String> options = new LinkedHashMap<>();
    public List<String[]> quickCommands = new ArrayList<>(); // {名称, 命令}

    public static ContainerConfig parse(String text) {
        ContainerConfig c = new ContainerConfig();
        if (text == null) return c;
        String section = "";
        String[] curQuick = null;
        for (String raw : text.split("\n")) {
            String line = raw.replace("\t", "  ");
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            int indent = line.length() - line.replaceFirst("^ +", "").length();
            if (indent == 0) {
                section = "";
                int colon = trimmed.indexOf(':');
                if (colon < 0) continue;
                String key = trimmed.substring(0, colon).trim();
                String val = unquote(trimmed.substring(colon + 1).trim());
                switch (key) {
                    case "name": c.name = val; break;
                    case "title": c.title = val; break;
                    case "distro": c.distro = val; break;
                    case "rootfs": c.rootfs = val; break;
                    case "user": c.user = val; break;
                    case "boot": c.boot = val; break;
                    case "version": c.version = val; break;
                    case "features": c.features = parseInlineList(val); break;
                    case "options": section = "options"; break;
                    case "quick_commands": section = "quick"; c.quickCommands.clear(); break;
                    default: break;
                }
            } else if (section.equals("options")) {
                int colon = trimmed.indexOf(':');
                if (colon > 0) c.options.put(trimmed.substring(0, colon).trim(),
                        unquote(trimmed.substring(colon + 1).trim()));
            } else if (section.equals("quick")) {
                if (trimmed.startsWith("-")) {
                    curQuick = new String[]{"", ""};
                    c.quickCommands.add(curQuick);
                    trimmed = trimmed.substring(1).trim();
                    if (trimmed.isEmpty()) continue;
                }
                int colon = trimmed.indexOf(':');
                if (colon > 0 && curQuick != null) {
                    String k = trimmed.substring(0, colon).trim();
                    String v = unquote(trimmed.substring(colon + 1).trim());
                    if (k.equals("name")) curQuick[0] = v;
                    else if (k.equals("cmd")) curQuick[1] = v;
                }
            }
        }
        return c;
    }

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        sb.append("# Linux桌面 容器配置（可导入导出分享）\n");
        kv(sb, "name", name); kv(sb, "title", title); kv(sb, "distro", distro);
        kv(sb, "rootfs", rootfs); kv(sb, "user", user); kv(sb, "boot", boot); kv(sb, "version", version);
        sb.append("features: [").append(String.join(", ", features)).append("]\n");
        sb.append("options:\n");
        for (Map.Entry<String, String> e : options.entrySet())
            sb.append("  ").append(e.getKey()).append(": ").append(e.getValue()).append('\n');
        sb.append("quick_commands:\n");
        for (String[] q : quickCommands)
            sb.append("  - name: ").append(q[0]).append("\n    cmd: ").append(q[1]).append('\n');
        return sb.toString();
    }
    private static void kv(StringBuilder sb, String k, String v) { sb.append(k).append(": ").append(v).append('\n'); }

    public List<String> problems() {
        List<String> p = new ArrayList<>();
        if (name == null || !name.matches("[a-z0-9][a-z0-9_-]*")) p.add("容器名只能用小写字母、数字、-、_");
        if (user == null || !user.matches("[a-z_][a-z0-9_-]*")) p.add("用户名不合法");
        if (boot == null || !boot.startsWith("/")) p.add("启动命令必须是绝对路径");
        for (String[] q : quickCommands)
            if (q[0].isEmpty() || q[1].isEmpty()) p.add("一键命令缺少名称或命令");
        return p;
    }
    public boolean hasFeature(String f) { return features.contains(f); }

    static List<String> parseInlineList(String v) {
        List<String> out = new ArrayList<>();
        String t = v.trim();
        if (t.startsWith("[")) t = t.substring(1);
        if (t.endsWith("]")) t = t.substring(0, t.length() - 1);
        for (String s : t.split(",")) { s = unquote(s.trim()); if (!s.isEmpty()) out.add(s); }
        return out;
    }
    static String unquote(String v) {
        if (v.length() >= 2 && ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'"))))
            return v.substring(1, v.length() - 1);
        return v;
    }

    public static ContainerConfig defaultDebian() {
        ContainerConfig c = new ContainerConfig();
        c.options.put("gpu", "auto");
        c.options.put("apt_source", "cn");
        c.options.put("resolution_scale", "100");
        for (String[] q : QuickCommands.installers()) c.quickCommands.add(q);
        return c;
    }
}
