package com.linuxdesk;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import com.linuxdesk.core.Themes;

/** 玻璃拟态 UI 工具（程序化构建，主题驱动）。 */
public final class Ui {
    private Ui() {}

    /** 控件 id 常量（check_ui.py 抽查）。 */
    public static final class Ids {
        public static final int ROOT = 1001, TOP_BAR = 1002, BACK_BTN = 1003, TITLE = 1004;
        public static final int HOME_TERMINAL = 1101, HOME_DESKTOP = 1102, HOME_CONTAINERS = 1103;
        public static final int HOME_SETTINGS = 1104, HOME_DOCTOR = 1105, HOME_HELP = 1106;
        public static final int HOME_STATUS = 1107, HOME_SETUP = 1108, HOME_CRASH_COPY = 1109;
        public static final int SETUP_PROGRESS = 1201, SETUP_LOG = 1202, SETUP_ACTION = 1203;
        public static final int SETUP_RECHECK = 1204, SETUP_BATTERY = 1205, SETUP_PAUSE = 1206;
        public static final int TERM_VIEW = 1301, TERM_KEYS = 1302, TERM_QUICK = 1303;
        public static final int TERM_NEW = 1304, TERM_SESSIONS = 1305, TERM_CLOSE = 1306;
        public static final int DESK_VIEW = 1401, DESK_KEYS = 1402, DESK_KEYBOARD = 1403;
        public static final int DESK_TOUCH_MODE = 1404, DESK_STATUS = 1405;
        public static final int DESK_DIAG = 1406, DESK_DIAG_COPY = 1407, DESK_ROTATE = 1408;
        public static final int CONT_LIST = 1501, CONT_ADD = 1502, CONT_BACKUP = 1503;
        public static final int CONT_RESTORE = 1504, CONT_RESET = 1505, CONT_EXPORT = 1506, CONT_IMPORT = 1507;
        public static final int SET_THEME = 1601, SET_GPU = 1602, SET_APT = 1603, SET_UPDATE = 1604;
        public static final int SET_TOUCH = 1605, SET_RESOLUTION = 1606, SET_AUDIO = 1607;
        public static final int SET_CLIPBOARD = 1608, SET_SDCARD = 1609, SET_BATTERY = 1610;
        public static final int SET_FILE_ACCESS = 1611, SET_ABOUT = 1612, SET_MIC = 1613;
        public static final int SET_ORIENTATION = 1614, SET_EXTRA_KEYS = 1615;
        public static final int DOCTOR_REPORT = 1701, DOCTOR_RERUN = 1702;
        public static final int DOCTOR_STABILITY = 1703, DOCTOR_COPY = 1704;
        public static final int ERROR_TITLE = 1801, ERROR_LOG = 1802;
        public static final int ERROR_COPY_LOG = 1803, ERROR_RETRY = 1804;
    }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
    public static GradientDrawable bgGradient(Themes.Theme t) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{t.bgTop, t.bgBottom});
        return g;
    }
    public static GradientDrawable glass(Context c, Themes.Theme t, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(t.glass);
        g.setCornerRadius(dp(c, radiusDp));
        g.setStroke(Math.max(1, dp(c, 1)), t.glassBorder);
        return g;
    }
    public static GradientDrawable accentBg(Context c, Themes.Theme t, float radiusDp) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{t.accent, t.accent});
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    public static TextView text(Context c, Themes.Theme t, String s, float sizeSp, boolean bold) {
        TextView v = new TextView(c);
        v.setText(s);
        v.setTextColor(t.text);
        v.setTextSize(sizeSp);
        if (bold) v.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        v.setLineSpacing(0, 1.25f);
        return v;
    }
    public static TextView subText(Context c, Themes.Theme t, String s, float sizeSp) {
        TextView v = text(c, t, s, sizeSp, false);
        v.setTextColor(t.subText);
        return v;
    }
    public static Button button(Context c, Themes.Theme t, String s, boolean primary) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(primary ? t.onAccent : t.text);
        b.setBackground(primary ? accentBg(c, t, 14) : glass(c, t, 14));
        b.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        b.setMinHeight(dp(c, 48));
        return b;
    }
    public static LinearLayout card(Context c, Themes.Theme t) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(glass(c, t, 18));
        l.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(c, 14), dp(c, 7), dp(c, 14), dp(c, 7));
        l.setLayoutParams(lp);
        return l;
    }
    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    public static void addSpacer(LinearLayout parent, Context c, int heightDp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, heightDp)));
        parent.addView(v);
    }
    public static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
    public static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }
}
