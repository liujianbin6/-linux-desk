package com.linuxdesk;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 中文错误页（:crash 独立进程）：只用系统控件，不碰 native/AppCompat，
 * 崩溃后也能打开。提供复制日志、重新打开、查看日志位置。
 * v2.5 持久显示：不自动消失、返回键不误关，只能点「关闭」或「重新打开」离开，
 * 不再一闪而过看不到原因；记录同时落 crash-history.log 主页可复制。
 */
public final class CrashActivity extends Activity {
    private String crashText = "";

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        try { CrashGuard.install(this); } catch (Throwable ignored) {}
        crashText = getIntent() == null ? "" : getIntent().getStringExtra(CrashGuard.EXTRA_CRASH_TEXT);
        if (crashText == null || crashText.isEmpty()) crashText = CrashGuard.readLatest(this);
        if (crashText == null || crashText.isEmpty())
            crashText = "没有读到崩溃日志。日志位置：下载/Linux桌面/crash.log";

        int pad = dp(18);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, pad, pad, pad);
        col.setBackgroundColor(0xFF141A2E);

        String stage = getIntent() == null ? "" : getIntent().getStringExtra(CrashGuard.EXTRA_CRASH_STAGE);
        TextView title = text("Linux桌面出错了（记录已保存，不会消失）", 22, true);
        title.setId(Ui.Ids.ERROR_TITLE);
        col.addView(title);
        TextView hint = text("别急，系统和数据没坏。" + (stage == null || stage.isEmpty() ? "" : "出错阶段：" + stage + "。")
            + "把下面日志复制发给维护者，就能定位是哪一步出问题。"
            + "日志已保存到：下载/Linux桌面/crash.log，主页也能复制崩溃记录。此页不会自动消失，看完点「关闭」。", 15, false);
        hint.setPadding(0, dp(8), 0, dp(12));
        col.addView(hint);

        Button copy = button("复制日志");
        copy.setId(Ui.Ids.ERROR_COPY_LOG);
        copy.setOnClickListener(v -> copyLog());
        col.addView(copy, matchWrap());

        Button retry = button("重新打开 Linux桌面");
        retry.setId(Ui.Ids.ERROR_RETRY);
        retry.setOnClickListener(v -> {
            try {
                Intent i = new Intent(this, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(i);
                finish();
            } catch (Throwable t) {
                Toast.makeText(this, "重新打开失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
        LinearLayout.LayoutParams retryLp = matchWrap();
        retryLp.setMargins(0, dp(10), 0, dp(10));
        col.addView(retry, retryLp);

        Button close = button("关闭（看完再关）");
        close.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams closeLp = matchWrap();
        closeLp.setMargins(0, 0, 0, dp(14));
        col.addView(close, closeLp);

        TextView log = text(crashText, 12, false);
        log.setId(Ui.Ids.ERROR_LOG);
        log.setTextIsSelectable(true);
        log.setGravity(Gravity.START);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(log);
        col.addView(scroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(col);
    }

    /** 返回键不误关：持久显示直到用户点「关闭」/「重新打开」（v2.5）。 */
    @Override public void onBackPressed() {
        Toast.makeText(this, "崩溃记录已保存，看完点「关闭」或「重新打开」", Toast.LENGTH_LONG).show();
    }

    private void copyLog() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null) throw new IllegalStateException("剪贴板不可用");
            cm.setPrimaryClip(ClipData.newPlainText("Linux桌面崩溃日志", crashText));
            Toast.makeText(this, "日志已复制，粘贴发给维护者即可", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "复制失败，请长按下方日志手动复制", Toast.LENGTH_LONG).show();
        }
    }

    private TextView text(String s, float size, boolean bold) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextColor(0xFFFFFFFF);
        v.setTextSize(size);
        if (bold) v.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        v.setLineSpacing(0, 1.3f);
        return v;
    }

    private Button button(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setMinHeight(dp(52));
        return b;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
