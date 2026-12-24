package com.linuxdesk.core;

/** 6 套玻璃拟态主题表（纯数据，安卓层负责渲染）。颜色为 ARGB int。 */
public final class Themes {
    private Themes() {}

    public static final class Theme {
        public final String id, name;
        public final int bgTop, bgBottom, glass, glassBorder, text, subText, accent, onAccent, danger, ok;
        public final boolean dark;
        Theme(String id, String name, boolean dark, int bgTop, int bgBottom, int glass, int glassBorder,
              int text, int subText, int accent, int onAccent, int danger, int ok) {
            this.id = id; this.name = name; this.dark = dark;
            this.bgTop = bgTop; this.bgBottom = bgBottom; this.glass = glass; this.glassBorder = glassBorder;
            this.text = text; this.subText = subText; this.accent = accent; this.onAccent = onAccent;
            this.danger = danger; this.ok = ok;
        }
    }

    public static final Theme[] ALL = {
        new Theme("glass_blue_purple", "玻璃蓝紫", true,
            0xFF1B2340, 0xFF3B2A63, 0x33FFFFFF, 0x55FFFFFF, 0xFFFFFFFF, 0xCCCDD6F4,
            0xFF7C6CF0, 0xFFFFFFFF, 0xFFFF6B81, 0xFF4ADE80),
        new Theme("midnight", "暗夜黑", true,
            0xFF05070D, 0xFF10141F, 0x22FFFFFF, 0x3DFFFFFF, 0xFFF2F4F8, 0xB8AAB4C4,
            0xFF4DA3FF, 0xFFFFFFFF, 0xFFFF6B81, 0xFF4ADE80),
        new Theme("fresh_light", "浅色清新", false,
            0xFFDFF3FF, 0xFFF2FBF4, 0x99FFFFFF, 0xFFFFFFFF, 0xFF17303B, 0xFF4A6572,
            0xFF0E9F8A, 0xFFFFFFFF, 0xFFE5484D, 0xFF1F9D55),
        new Theme("warm_sunset", "暖橙落日", true,
            0xFF3A1C2E, 0xFF8A3B2E, 0x33FFE8D6, 0x55FFD9B0, 0xFFFFF6EC, 0xD9FFDCC2,
            0xFFFF8A3D, 0xFF2A1408, 0xFFFF5A5A, 0xFF7BE495),
        new Theme("ink_green", "墨绿", true,
            0xFF06231C, 0xFF0C3B2E, 0x2ECCFFE8, 0x4D9FE8C8, 0xFFEFFAF3, 0xC2BFE6D2,
            0xFF2FBF8F, 0xFF04241A, 0xFFFF7A7A, 0xFF6EE7A8),
        new Theme("sakura", "樱粉", false,
            0xFFFFE3EE, 0xFFFFF3E4, 0x99FFFFFF, 0xFFFFFFFF, 0xFF4A2436, 0xFF8A5A70,
            0xFFF06292, 0xFFFFFFFF, 0xFFE5484D, 0xFF1F9D55),
    };

    public static Theme byId(String id) {
        if (id != null) for (Theme t : ALL) if (t.id.equals(id)) return t;
        return ALL[0];
    }
    public static int indexOf(String id) {
        if (id != null) for (int i = 0; i < ALL.length; i++) if (ALL[i].id.equals(id)) return i;
        return 0;
    }
}
