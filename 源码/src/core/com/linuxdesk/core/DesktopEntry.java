package com.linuxdesk.core;

import java.util.*;

/** .desktop 应用解析（加安卓启动器快捷方式、应用菜单互通）。 */
public final class DesktopEntry {
    public String name = "", exec = "", icon = "", comment = "";
    public boolean noDisplay = false, terminal = false;
    public List<String> categories = new ArrayList<>();

    public static DesktopEntry parse(String text) {
        DesktopEntry e = new DesktopEntry();
        if (text == null) return e;
        boolean inEntry = false;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("[")) { inEntry = line.equals("[Desktop Entry]"); continue; }
            if (!inEntry) continue;
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String k = line.substring(0, eq).trim(), v = line.substring(eq + 1).trim();
            switch (k) {
                case "Name": case "Name[zh_CN]": if (e.name.isEmpty() || k.contains("zh")) e.name = v; break;
                case "Exec": e.exec = stripFieldCodes(v); break;
                case "Icon": e.icon = v; break;
                case "Comment": e.comment = v; break;
                case "NoDisplay": e.noDisplay = v.equalsIgnoreCase("true"); break;
                case "Terminal": e.terminal = v.equalsIgnoreCase("true"); break;
                case "Categories": e.categories = Arrays.asList(v.split(";")); break;
                default: break;
            }
        }
        return e;
    }
    /** 去掉 Exec 里的 %f/%U 等字段码。 */
    public static String stripFieldCodes(String exec) {
        return exec.replaceAll("%[fFuUdDnNickvm]", "").replace("%%", "%").trim();
    }
    public boolean usable() { return !name.isEmpty() && !exec.isEmpty() && !noDisplay; }
    /** 快捷方式启动时在 guest 里执行的命令（带 DISPLAY）。 */
    public String launchCommand() {
        return "DISPLAY=:0 nohup " + exec + " >/tmp/app.log 2>&1 &";
    }
}
