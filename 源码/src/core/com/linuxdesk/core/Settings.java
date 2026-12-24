package com.linuxdesk.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** 设置持久化（key=value 文本，与 SharedPreferences 解耦，core 可测）。 */
public final class Settings {
    public String themeId = "glass_blue_purple";
    public String gpuMode = "auto";          // auto/turnip/virgl/llvmpipe
    public String aptSource = "cn";          // cn/official
    public String updateInterval = "weekly"; // daily/weekly/off
    public String touchMode = "direct";      // direct/trackpad
    public int resolutionScale = 0;          // 0=自动平衡（v2.5 默认），50/75/100 手动百分比
    public String orientationMode = "auto";  // auto/landscape/portrait 桌面方向锁定（v2.5）
    public boolean audioEnabled = true;
    public boolean micEnabled = false;
    public boolean clipboardSync = true;
    public boolean sdcardMount = true;
    public boolean keepAlive = true;
    public boolean extraKeysVisible = true; // 全屏桌面底部附加键栏默认显示（v2.5，可隐藏）
    public int terminalFontSize = 14;
    public String activeContainer = "debian";
    public long lastUpdateCheck = 0;
    public String mirrorReleaseDate = ""; // 上次见到的 Debian trixie InRelease Date
    public String language = "zh_CN";

    public Map<String, String> toMap() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("themeId", themeId); m.put("gpuMode", gpuMode); m.put("aptSource", aptSource);
        m.put("updateInterval", updateInterval); m.put("touchMode", touchMode);
        m.put("resolutionScale", "" + resolutionScale);
        m.put("orientationMode", orientationMode);
        m.put("audioEnabled", "" + audioEnabled); m.put("micEnabled", "" + micEnabled);
        m.put("clipboardSync", "" + clipboardSync); m.put("sdcardMount", "" + sdcardMount);
        m.put("keepAlive", "" + keepAlive);
        m.put("extraKeysVisible", "" + extraKeysVisible); m.put("terminalFontSize", "" + terminalFontSize);
        m.put("activeContainer", activeContainer); m.put("lastUpdateCheck", "" + lastUpdateCheck);
        m.put("language", language);
        m.put("mirrorReleaseDate", mirrorReleaseDate);
        return m;
    }

    public void fromMap(Map<String, String> m) {
        if (m == null) return;
        themeId = Themes.byId(m.getOrDefault("themeId", themeId)).id;
        gpuMode = oneOf(m.get("gpuMode"), gpuMode, "auto", "turnip", "virgl", "llvmpipe");
        aptSource = oneOf(m.get("aptSource"), aptSource, "cn", "official");
        updateInterval = oneOf(m.get("updateInterval"), updateInterval, "daily", "weekly", "off");
        touchMode = oneOf(m.get("touchMode"), touchMode, "direct", "trackpad");
        resolutionScale = parseInt(m.get("resolutionScale"), resolutionScale);
        if (resolutionScale != 0) resolutionScale = clamp(resolutionScale, 50, 100);
        orientationMode = oneOf(m.get("orientationMode"), orientationMode, "auto", "landscape", "portrait");
        audioEnabled = parseBool(m.get("audioEnabled"), audioEnabled);
        micEnabled = parseBool(m.get("micEnabled"), micEnabled);
        clipboardSync = parseBool(m.get("clipboardSync"), clipboardSync);
        sdcardMount = parseBool(m.get("sdcardMount"), sdcardMount);
        keepAlive = parseBool(m.get("keepAlive"), keepAlive);
        extraKeysVisible = parseBool(m.get("extraKeysVisible"), extraKeysVisible);
        terminalFontSize = clamp(parseInt(m.get("terminalFontSize"), terminalFontSize), 10, 24);
        if (m.get("activeContainer") != null && !m.get("activeContainer").isEmpty())
            activeContainer = m.get("activeContainer");
        lastUpdateCheck = parseLong(m.get("lastUpdateCheck"), lastUpdateCheck);
        if (m.get("language") != null) language = m.get("language");
        if (m.get("mirrorReleaseDate") != null) mirrorReleaseDate = m.get("mirrorReleaseDate");
    }

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : toMap().entrySet())
            sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        return sb.toString();
    }

    public static Settings parse(String text) {
        Settings s = new Settings();
        if (text == null) return s;
        Map<String, String> m = new HashMap<>();
        for (String line : text.split("\n")) {
            int i = line.indexOf('=');
            if (i > 0) m.put(line.substring(0, i).trim(), line.substring(i + 1).trim());
        }
        s.fromMap(m);
        return s;
    }

    public void save(File f) throws IOException {
        File p = f.getParentFile(); if (p != null) p.mkdirs();
        try (OutputStream o = new FileOutputStream(f)) { o.write(serialize().getBytes(StandardCharsets.UTF_8)); }
    }
    public static Settings load(File f) {
        try {
            if (!f.isFile()) return new Settings();
            return parse(new String(readAll(f), StandardCharsets.UTF_8));
        } catch (IOException e) { return new Settings(); }
    }
    static byte[] readAll(File f) throws IOException {
        try (InputStream in = new FileInputStream(f); ByteArrayOutputStream b = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return b.toByteArray();
        }
    }
    static String oneOf(String v, String def, String... ok) {
        if (v != null) for (String o : ok) if (o.equals(v)) return v;
        return def;
    }
    static int parseInt(String v, int def) { try { return v == null ? def : Integer.parseInt(v.trim()); } catch (Exception e) { return def; } }
    static long parseLong(String v, long def) { try { return v == null ? def : Long.parseLong(v.trim()); } catch (Exception e) { return def; } }
    static boolean parseBool(String v, boolean def) { return v == null ? def : Boolean.parseBoolean(v.trim()); }
    static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
