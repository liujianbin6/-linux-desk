package com.linuxdesk;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;

import android.view.*;
import android.widget.*;
import com.linuxdesk.core.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/**
 * Linux桌面 主界面：中文玻璃拟态、6 主题、逐级返回、顶部返回按钮。
 * 页面：home / setup / terminal / desktop / containers / settings / doctor / help
 */
public final class MainActivity extends Activity {
    private AppEnv env;
    private Themes.Theme theme;
    private final NavStack nav = new NavStack("home");
    private FrameLayout root;
    private LinearLayout pageHost;
    private TextView titleView;
    private Button backBtn;
    private int renderGeneration;

    private SetupController setup;
    private TextView setupLog, setupStatus;
    private ProgressBar setupProgress;
    private LinearLayout setupGuideHost;

    private static final class TermSession {
        String name; PtySession pty; TerminalView view;
    }
    private final List<TermSession> sessions = new ArrayList<>();
    private int activeSession = -1;
    private LinearLayout termHost, sessionBar;
    private boolean ctrlArmed, altArmed;
    private Button ctrlBtn, altBtn;

    private AudioHost audioHost;
    private ClipboardSync clipboardSync;
    private DesktopView desktopView;
    private TextView deskStatus;
    private TextView deskDiag;
    private final Handler deskHandler = new Handler(Looper.getMainLooper());
    private GraphicsTier.Tier deskTierOverride;
    private long deskPageStartMs;
    private volatile String deskProbeLine = "";
    // v2.5 看门狗（计数落盘，诊断区显示自愈次数与最近原因）
    private Stability.Watchdog guestWatchdog, xWatchdog;
    private volatile java.lang.Process intentionalKillFor;
    private volatile long guestStartedMs;
    private volatile String watchdogLine = "";
    private long lastMemWarnMs;

    private static final int REQ_IMPORT = 101, REQ_RESTORE = 102, REQ_RECORD = 103;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        try { CrashGuard.install(this); } catch (Throwable ignored) {}
        try {
            env = new AppEnv(this);
            guestWatchdog = env.loadWatchdog("guest");
            xWatchdog = env.loadWatchdog("xserver");
            theme = Themes.byId(env.settings.themeId);
            // 音频宿主只建对象不拉 native；真正启动在点终端/桌面时
            try { audioHost = new AudioHost(this); }
            catch (Throwable t) {
                CrashGuard.record(this, "音频宿主初始化", Thread.currentThread(), t);
                audioHost = null;
            }
            // 每次启动跑 FIXES 迁移清单（后台）；后台异常只记录，绝不杀首屏
            Thread fixes = new Thread(() -> {
                try { env.runFixes(); }
                catch (Throwable t) {
                    CrashGuard.record(MainActivity.this, "启动修复迁移", Thread.currentThread(), t);
                }
            }, "fixes");
            fixes.setDaemon(true);
            fixes.start();
            try { UpdateJobService.schedule(this, env.settings.updateInterval); }
            catch (Throwable t) {
                CrashGuard.record(this, "定时更新调度", Thread.currentThread(), t);
            }
            buildShell();
            showPage("home");
            if (!env.rootfsReady() && !env.pipeline().isReady()) {
                toast("第一次用：点「开始安装」自动装好 Linux 系统");
            }
        } catch (Throwable t) {
            String log = CrashGuard.record(this, "主界面启动", Thread.currentThread(), t);
            showStartupError(t, log);
        }
    }

    /** 启动失败中文错误页：不闪退、不跳回桌面，可复制日志发回。 */
    private void showStartupError(Throwable error, String log) {
        try {
            if (theme == null) theme = Themes.byId(null);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            int pad = Ui.dp(this, 18);
            col.setPadding(pad, pad, pad, pad);
            col.setBackground(Ui.bgGradient(theme));
            TextView title = Ui.text(this, theme, "Linux桌面打开时出错了", 22, true);
            title.setId(Ui.Ids.ERROR_TITLE);
            col.addView(title);
            TextView hint = Ui.subText(this, theme,
                "原因：" + com.linuxdesk.core.CrashLog.chineseSummary(error)
                + "\n日志已保存到：下载/Linux桌面/crash.log\n"
                + "点「复制日志」发给维护者即可定位。", 15);
            hint.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 12));
            col.addView(hint);
            Button copy = Ui.button(this, theme, "复制日志", true);
            copy.setId(Ui.Ids.ERROR_COPY_LOG);
            copy.setOnClickListener(v -> {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Linux桌面崩溃日志", log));
                    toast("日志已复制，粘贴发给维护者即可");
                } catch (Throwable ignored) {
                    toast("复制失败，请长按下方日志手动复制");
                }
            });
            col.addView(copy, Ui.matchWrap());
            Button retry = Ui.button(this, theme, "重新打开", false);
            retry.setId(Ui.Ids.ERROR_RETRY);
            retry.setOnClickListener(v -> recreate());
            LinearLayout.LayoutParams retryLp = Ui.matchWrap();
            retryLp.setMargins(0, Ui.dp(this, 10), 0, Ui.dp(this, 14));
            col.addView(retry, retryLp);
            TextView logView = Ui.text(this, theme, log, 12, false);
            logView.setId(Ui.Ids.ERROR_LOG);
            logView.setTextIsSelectable(true);
            ScrollView scroll = new ScrollView(this);
            scroll.addView(logView);
            col.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            setContentView(col);
        } catch (Throwable fatal) {
            // 错误页本身再失败时，至少留一屏纯文本，不跳回桌面
            TextView fallback = new TextView(this);
            fallback.setText("Linux桌面打开时出错了\n" + log);
            fallback.setTextIsSelectable(true);
            fallback.setPadding(36, 36, 36, 36);
            setContentView(fallback);
        }
    }

    private void buildShell() {
        root = new FrameLayout(this);
        root.setId(Ui.Ids.ROOT);
        root.setBackground(Ui.bgGradient(theme));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        // 顶部栏：返回按钮 + 标题
        LinearLayout top = Ui.row(this);
        top.setId(Ui.Ids.TOP_BAR);
        top.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 6));
        backBtn = Ui.button(this, theme, "‹ 返回", false);
        backBtn.setId(Ui.Ids.BACK_BTN);
        backBtn.setOnClickListener(v -> onBackPressed());
        titleView = Ui.text(this, theme, "Linux桌面", 20, true);
        titleView.setId(Ui.Ids.TITLE);
        LinearLayout.LayoutParams tlp = Ui.weight(1);
        tlp.setMargins(Ui.dp(this, 10), 0, 0, 0);
        top.addView(backBtn);
        top.addView(titleView, tlp);
        col.addView(top);
        ScrollView scroll = new ScrollView(this);
        pageHost = new LinearLayout(this);
        pageHost.setOrientation(LinearLayout.VERTICAL);
        pageHost.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 24));
        scroll.addView(pageHost);
        col.addView(scroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(col);
        setContentView(root);
    }

    @Override public void onBackPressed() {
        if (nav.back()) render();
        else super.onBackPressed();
    }
    private void go(String page) { nav.push(page); render(); }
    private void showPage(String page) { nav.resetTo(page); render(); }

    private void render() {
        try {
            renderInternal();
        } catch (Throwable t) {
            String log = CrashGuard.record(this, "页面渲染：" + nav.current(), Thread.currentThread(), t);
            showStartupError(t, log);
        }
    }

    private void renderInternal() {
        renderGeneration++;
        theme = Themes.byId(env.settings.themeId);
        root.setBackground(Ui.bgGradient(theme));
        backBtn.setVisibility(nav.depth() > 1 ? View.VISIBLE : View.GONE);
        backBtn.setBackground(Ui.glass(this, theme, 14));
        backBtn.setTextColor(theme.text);
        titleView.setTextColor(theme.text);
        pageHost.removeAllViews();
        if (!"desktop".equals(nav.current())
                && getRequestedOrientation() != android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        switch (nav.current()) {
            case "setup": titleView.setText("安装 Linux 系统"); renderSetup(); break;
            case "terminal": titleView.setText("终端"); renderTerminal(); break;
            case "desktop": titleView.setText("桌面"); renderDesktop(); break;
            case "containers": titleView.setText("容器管理"); renderContainers(); break;
            case "settings": titleView.setText("设置"); renderSettings(); break;
            case "doctor": titleView.setText("诊断"); renderDoctor(); break;
            case "help": titleView.setText("帮助"); renderHelp(); break;
            default: titleView.setText("Linux桌面"); renderHome(); break;
        }
    }

    // ---------- 首页 ----------
    private void renderHome() {
        boolean ready = env.rootfsReady();
        LinearLayout card = Ui.card(this, theme);
        card.addView(Ui.text(this, theme, ready ? "Linux 系统已就绪" : "还没安装 Linux 系统", 19, true));
        Ui.addSpacer(card, this, 4);
        String statusBase = homeStatusText();
        TextView status = Ui.subText(this, theme,
            ready ? statusBase + "\n系统占用：后台统计中…" : statusBase, 14);
        status.setId(Ui.Ids.HOME_STATUS);
        card.addView(status);
        pageHost.addView(card);
        if (ready) updateDirSizeAsync(status, statusBase, env.rootfs(), "\n系统占用：");
        if (!ready) {
            Button setupBtn = bigButton("开始安装（自动下载，约几百 MB）", true, Ui.Ids.HOME_SETUP);
            setupBtn.setOnClickListener(v -> go("setup"));
            pageHost.addView(wrap(setupBtn));
        }
        Button term = bigButton("终端（命令行）", ready, Ui.Ids.HOME_TERMINAL);
        term.setOnClickListener(v -> { if (ensureReady()) go("terminal"); });
        pageHost.addView(wrap(term));
        Button desk = bigButton("桌面（XFCE 图形界面）", false, Ui.Ids.HOME_DESKTOP);
        desk.setOnClickListener(v -> { if (ensureReady()) go("desktop"); });
        pageHost.addView(wrap(desk));
        Button cont = bigButton("容器管理（备份/恢复/多系统）", false, Ui.Ids.HOME_CONTAINERS);
        cont.setOnClickListener(v -> go("containers"));
        pageHost.addView(wrap(cont));
        Button set = bigButton("设置（主题/图形/更新）", false, Ui.Ids.HOME_SETTINGS);
        set.setOnClickListener(v -> go("settings"));
        pageHost.addView(wrap(set));
        Button doc = bigButton("诊断（出问题先看这里）", false, Ui.Ids.HOME_DOCTOR);
        doc.setOnClickListener(v -> go("doctor"));
        pageHost.addView(wrap(doc));
        Button help = bigButton("帮助（不会 Linux 也能看）", false, Ui.Ids.HOME_HELP);
        help.setOnClickListener(v -> go("help"));
        pageHost.addView(wrap(help));
        // v2.5 崩溃必留痕：有记录主页明示+一键复制，不再崩了没痕迹
        int crashCount = CrashGuard.historyCount(this);
        if (crashCount > 0) {
            LinearLayout crashCard = Ui.card(this, theme);
            crashCard.addView(Ui.text(this, theme,
                "崩溃/死亡记录 " + crashCount + " 条（已保存）", 16, true));
            String hist = CrashGuard.readHistory(this);
            String[] recs = hist.split(java.util.regex.Pattern.quote(CrashLog.RECORD_SEPARATOR));
            String latest = recs.length > 0 ? recs[recs.length - 1] : hist;
            crashCard.addView(Ui.subText(this, theme,
                Stability.tail(latest.trim(), 600), 12));
            Button copyCrash = Ui.button(this, theme, "复制崩溃记录", true);
            copyCrash.setId(Ui.Ids.HOME_CRASH_COPY);
            copyCrash.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(
                    "Linux桌面崩溃记录", CrashGuard.readHistory(this)));
                toast("崩溃记录已复制，发给维护者即可定位");
            });
            Ui.addSpacer(crashCard, this, 6);
            crashCard.addView(copyCrash, Ui.matchWrap());
            pageHost.addView(crashCard);
        }
    }
    private String homeStatusText() {
        StringBuilder sb = new StringBuilder();
        sb.append("容器：").append(env.container())
          .append("　图形：").append(GraphicsTier.chineseName(env.tier())).append('\n');
        sb.append("proot 组件：").append(env.nativeBridge.prootPresent() ? "已就位" : "未就位（等原生组件包）")
          .append("　桌面组件：").append(env.nativeBridge.lorieLibPresent() ? "已就位" : "未就位");
        // 主页状态只查固定路径；rootfs 占用遍历在后台线程统计，禁止阻塞/崩渲染。
        return sb.toString();
    }

    /** 目录占用后台统计；页面已切换或重渲染时丢弃旧结果。 */
    private void updateDirSizeAsync(TextView view, String baseText, File dir, String label) {
        final int generation = renderGeneration;
        Thread t = new Thread(() -> {
            long size;
            try { size = ContainerOps.dirSize(dir); }
            catch (Throwable ignored) { size = -1; }
            final long result = size;
            runOnUiThread(() -> {
                if (generation != renderGeneration || view.getParent() == null) return;
                view.setText(baseText + label
                    + (result < 0 ? "统计失败" : DownloadPlan.Progress.humanBytes(result)));
            });
        }, "dir-size");
        t.setDaemon(true);
        t.start();
    }
    private boolean ensureReady() {
        if (!env.rootfsReady()) {
            toast("先点「开始安装」装好系统");
            go("setup");
            return false;
        }
        if (!env.nativeBridge.prootPresent()) {
            toast("proot 组件还没就位，装好原生组件包后可用");
            return false;
        }
        return true;
    }
    private Button bigButton(String text, boolean primary, int id) {
        Button b = Ui.button(this, theme, text, primary);
        b.setId(id);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setPadding(Ui.dp(this, 18), Ui.dp(this, 14), Ui.dp(this, 18), Ui.dp(this, 14));
        return b;
    }
    private LinearLayout wrap(View v) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.setMargins(Ui.dp(this, 14), Ui.dp(this, 5), Ui.dp(this, 14), Ui.dp(this, 5));
        l.setLayoutParams(lp);
        l.addView(v, Ui.matchWrap());
        return l;
    }

    // ---------- 首启引导 ----------
    private void renderSetup() {
        LinearLayout card = Ui.card(this, theme);
        card.addView(Ui.text(this, theme, "一步一步自动装好，不用懂 Linux", 17, true));
        card.addView(Ui.subText(this, theme,
            "点开始后手机直接从清华镜像下载组装 Debian 13（中科大/阿里云/官方线路兜底），"
            + "首次约下载 600 MB、装完占约 2.5 GB，建议连 Wi-Fi。断点续传，中断下次续上；"
            + "也可以到「容器管理」手动导入 rootfs 包。", 13));
        Ui.addSpacer(card, this, 6);
        SetupPipeline p = env.pipeline();
        StringBuilder stages = new StringBuilder();
        for (SetupPipeline.Stage s : SetupPipeline.Stage.values())
            stages.append(p.isDone(s) ? "✓ " : "· ").append(s.chinese).append("　");
        card.addView(Ui.subText(this, theme, stages.toString(), 13));
        Ui.addSpacer(card, this, 8);
        setupStatus = Ui.text(this, theme, p.isReady() ? "已安装完成" : "点下面按钮开始，中断了下次续上", 15, false);
        card.addView(setupStatus);
        setupProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        setupProgress.setId(Ui.Ids.SETUP_PROGRESS);
        setupProgress.setMax(100);
        setupProgress.setProgress(p.progressPercent());
        card.addView(setupProgress, Ui.matchWrap());
        pageHost.addView(card);

        setupGuideHost = new LinearLayout(this);
        setupGuideHost.setOrientation(LinearLayout.VERTICAL);
        pageHost.addView(setupGuideHost);

        Button action = Ui.button(this, theme, p.isReady() ? "已完成，返回首页" : "开始安装（清华镜像组装，约600MB）", true);
        action.setId(Ui.Ids.SETUP_ACTION);
        action.setOnClickListener(v -> {
            if (env.pipeline().isReady()) { showPage("home"); return; }
            startSetup(false);
        });
        pageHost.addView(wrap(action));
        LinearLayout rowBtns = Ui.row(this);
        Button pause = Ui.button(this, theme, "暂停安装", false);
        pause.setId(Ui.Ids.SETUP_PAUSE);
        pause.setOnClickListener(v -> {
            try { if (setup != null) setup.pauseDownload(); }
            catch (Throwable e) { appendSetupLog("暂停异常（" + e + "），进度已保存，重新点开始会续上。"); }
        });
        Button battery = Ui.button(this, theme, "电池白名单", false);
        battery.setId(Ui.Ids.SETUP_BATTERY);
        battery.setOnClickListener(v -> openBatterySettings());
        rowBtns.addView(pause, Ui.weight(1));
        rowBtns.addView(battery, Ui.weight(1));
        pageHost.addView(wrap(rowBtns));

        LinearLayout logCard = Ui.card(this, theme);
        logCard.addView(Ui.text(this, theme, "安装日志", 15, true));
        setupLog = Ui.subText(this, theme, "", 13);
        setupLog.setId(Ui.Ids.SETUP_LOG);
        setupLog.setTypeface(android.graphics.Typeface.MONOSPACE);
        logCard.addView(setupLog);
        pageHost.addView(logCard);
    }
    private void startSetup(boolean waivePhantom) {
        setup = new SetupController(env, new SetupController.Ui() {
            public void log(String line) { runOnUiThread(() -> appendSetupLog(line)); }
            public void progress(int percent, String text) {
                runOnUiThread(() -> {
                    if (setupProgress != null) setupProgress.setProgress(percent);
                    if (setupStatus != null) setupStatus.setText(text);
                });
            }
            public void stageChanged(SetupPipeline.Stage stage) {
                runOnUiThread(() -> { if (setupStatus != null) setupStatus.setText("正在：" + stage.chinese); });
            }
            public void finished(boolean ok, String message) {
                runOnUiThread(() -> {
                    appendSetupLog(message);
                    if (setupStatus != null) setupStatus.setText(message);
                    if (ok) toast("安装完成");
                });
            }
            public void needPhantomGuide(List<String> steps, String verdict) {
                runOnUiThread(() -> showPhantomGuide(steps, verdict));
            }
        });
        if (waivePhantom) setup.waivePhantom();
        setup.runAsync();
    }
    private void appendSetupLog(String line) {
        if (setupLog == null) return;
        CharSequence old = setupLog.getText();
        String next = (old.length() == 0 ? "" : old + "\n") + line;
        if (next.length() > 8000) next = next.substring(next.length() - 8000);
        setupLog.setText(next);
    }
    private void showPhantomGuide(List<String> steps, String verdict) {
        if (setupGuideHost == null) return;
        setupGuideHost.removeAllViews();
        LinearLayout card = Ui.card(this, theme);
        card.addView(Ui.text(this, theme, "需要解除系统子进程限制", 17, true));
        Ui.addSpacer(card, this, 4);
        card.addView(Ui.subText(this, theme, verdict, 14));
        for (String s : steps) {
            Ui.addSpacer(card, this, 4);
            card.addView(Ui.text(this, theme, s, 14, false));
        }
        setupGuideHost.addView(card);
        LinearLayout rowBtns = Ui.row(this);
        Button dev = Ui.button(this, theme, "打开开发者选项", true);
        dev.setOnClickListener(v -> {
            try { startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }
            catch (Exception e) { toast("打不开开发者选项，请到系统设置里找"); }
        });
        Button recheck = Ui.button(this, theme, "重新检测", false);
        recheck.setId(Ui.Ids.SETUP_RECHECK);
        recheck.setOnClickListener(v -> startSetup(false));
        Button skip = Ui.button(this, theme, "先跳过", false);
        skip.setOnClickListener(v -> startSetup(true));
        rowBtns.addView(dev, Ui.weight(1));
        rowBtns.addView(recheck, Ui.weight(1));
        rowBtns.addView(skip, Ui.weight(1));
        setupGuideHost.addView(wrap(rowBtns));
    }
    private void openBatterySettings() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try { startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            catch (Exception e2) { toast("请到系统设置里把本 app 电池设为不限制"); }
        }
    }

    // ---------- 终端 ----------
    private void renderTerminal() {
        startKeepAlive();
        env.startVirglIfNeeded();
        startAudioQuietly();
        startClipboard();
        LinearLayout card = Ui.card(this, theme);
        sessionBar = Ui.row(this);
        sessionBar.setId(Ui.Ids.TERM_SESSIONS);
        card.addView(sessionBar);
        termHost = new LinearLayout(this);
        termHost.setOrientation(LinearLayout.VERTICAL);
        termHost.setId(Ui.Ids.TERM_VIEW);
        card.addView(termHost, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 380)));
        pageHost.addView(card);
        if (sessions.isEmpty()) newSession(null);
        else attachActiveSession();
        renderSessionBar();

        // 扩展键栏
        LinearLayout keysCard = Ui.card(this, theme);
        keysCard.setId(Ui.Ids.TERM_KEYS);
        for (String[] rowKeys : KeyEncoder.EXTRA_KEYS) {
            LinearLayout row = Ui.row(this);
            for (String key : rowKeys) {
                Button b = Ui.button(this, theme, key, false);
                b.setTextSize(12);
                b.setMinHeight(Ui.dp(this, 40));
                b.setPadding(Ui.dp(this, 2), Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 4));
                if (key.equals("CTRL")) ctrlBtn = b;
                if (key.equals("ALT")) altBtn = b;
                b.setOnClickListener(v -> onExtraKey(key));
                row.addView(b, Ui.weight(1));
            }
            keysCard.addView(row);
        }
        pageHost.addView(keysCard);

        // 常用操作按钮
        LinearLayout quickCard = Ui.card(this, theme);
        quickCard.setId(Ui.Ids.TERM_QUICK);
        quickCard.addView(Ui.text(this, theme, "常用操作（点一下就执行）", 16, true));
        for (String[] q : QuickCommands.TERMINAL) {
            Button b = Ui.button(this, theme, q[0] + "　·　" + q[1], false);
            b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            b.setOnClickListener(v -> sendToActive((q[2] + "\n").getBytes(StandardCharsets.UTF_8)));
            Ui.addSpacer(quickCard, this, 6);
            quickCard.addView(b, Ui.matchWrap());
        }
        pageHost.addView(quickCard);
        if (!PtyNative.available())
            pageHost.addView(wrap(Ui.subText(this, theme,
                "提示：终端组件 libpty.so 加载失败（" + PtyNative.loadError()
                + "），当前是管道模式，vim/htop 等全屏程序可能显示不正常。", 13)));
    }
    private void renderSessionBar() {
        if (sessionBar == null) return;
        sessionBar.removeAllViews();
        for (int i = 0; i < sessions.size(); i++) {
            final int idx = i;
            Button b = Ui.button(this, theme, sessions.get(i).name, i == activeSession);
            b.setTextSize(13);
            b.setOnClickListener(v -> { activeSession = idx; attachActiveSession(); renderSessionBar(); });
            sessionBar.addView(b, Ui.weight(1));
        }
        Button add = Ui.button(this, theme, "＋新会话", false);
        add.setId(Ui.Ids.TERM_NEW);
        add.setTextSize(13);
        add.setOnClickListener(v -> { newSession(null); renderSessionBar(); });
        sessionBar.addView(add, Ui.weight(1));
        Button close = Ui.button(this, theme, "关闭", false);
        close.setId(Ui.Ids.TERM_CLOSE);
        close.setTextSize(13);
        close.setOnClickListener(v -> closeActiveSession());
        sessionBar.addView(close, Ui.weight(1));
    }
    private void newSession(String guestCommandLine) {
        TermSession s = new TermSession();
        s.name = "会话" + (sessions.size() + 1);
        s.view = new TerminalView(this);
        s.view.setFontSizeSp(env.settings.terminalFontSize);
        s.pty = new PtySession(s.name, new PtySession.Listener() {
            public void onOutput(byte[] data, int len) {
                byte[] copy = Arrays.copyOf(data, len);
                runOnUiThread(() -> {
                    s.view.feed(copy, copy.length);
                    String txt = new String(copy, StandardCharsets.UTF_8);
                    if (txt.contains("CANNOT LINK") || txt.contains("not found: needed by"))
                        s.view.feed(("\r\n[终端启动失败：原生组件库链接失败，"
                            + "请到「诊断」页查看，或覆盖安装最新版后重试]\r\n")
                            .getBytes(StandardCharsets.UTF_8), 0);
                });
            }
            public void onExit(int code) {
                runOnUiThread(() -> s.view.feed(("\r\n[会话已结束，退出码 " + code + "]\r\n")
                    .getBytes(StandardCharsets.UTF_8), 0));
            }
        });
        s.view.setHost(new TerminalView.Host() {
            public void onInput(byte[] data) { s.pty.write(data); }
            public void onResize(int cols, int rows) { s.pty.resize(cols, rows); }
            public void onCopySelection(String text) {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Linux桌面", text));
                toast("已复制选中文本");
            }
        });
        s.view.screen().clipboardSink = text -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Linux桌面", text));
        };
        sessions.add(s);
        activeSession = sessions.size() - 1;
        attachActiveSession();
        List<String> argv = env.prootArgv(guestCommandLine == null
            ? ProotCommand.shellCommand() : ProotCommand.oneShot(guestCommandLine));
        try {
            s.pty.start(argv, env.nativeBridge.execEnv(),
                s.view.screen().cols(), s.view.screen().rows());
        } catch (IOException e) {
            toast("终端启动失败：" + e.getMessage());
        }
    }
    private void attachActiveSession() {
        if (termHost == null || activeSession < 0) return;
        termHost.removeAllViews();
        TermSession s = sessions.get(activeSession);
        if (s.view.getParent() != null) ((ViewGroup) s.view.getParent()).removeView(s.view);
        termHost.addView(s.view, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }
    private void closeActiveSession() {
        if (activeSession < 0) return;
        sessions.get(activeSession).pty.destroy();
        sessions.remove(activeSession);
        activeSession = sessions.isEmpty() ? -1 : 0;
        if (sessions.isEmpty()) newSession(null); else attachActiveSession();
        renderSessionBar();
    }
    private void sendToActive(byte[] data) {
        if (activeSession >= 0) sessions.get(activeSession).pty.write(data);
    }
    private void onExtraKey(String key) {
        if (key.equals("CTRL")) {
            ctrlArmed = !ctrlArmed;
            if (activeSession >= 0) sessions.get(activeSession).view.setCtrlArmed(ctrlArmed);
            if (ctrlBtn != null) ctrlBtn.setBackground(ctrlArmed ? Ui.accentBg(this, theme, 14) : Ui.glass(this, theme, 14));
            return;
        }
        if (key.equals("ALT")) {
            altArmed = !altArmed;
            if (activeSession >= 0) sessions.get(activeSession).view.setAltArmed(altArmed);
            if (altBtn != null) altBtn.setBackground(altArmed ? Ui.accentBg(this, theme, 14) : Ui.glass(this, theme, 14));
            return;
        }
        sendToActive(KeyEncoder.encode(key));
    }

    // ---------- 桌面 ----------
    /** 桌面方向锁定（v2.5 横屏）：设置 auto/横屏/竖屏，桌面页生效、离开恢复自动。 */
    private void applyDesktopOrientation() {
        int o;
        switch (env.settings.orientationMode) {
            case "landscape":
                o = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; break;
            case "portrait":
                o = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT; break;
            default:
                o = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; break;
        }
        if (getRequestedOrientation() != o) setRequestedOrientation(o);
    }
    private boolean isLandscapeNow() {
        DisplayMetricsHolder dm = new DisplayMetricsHolder(this);
        return dm.w > dm.h;
    }
    private int desktopViewHeightPx() {
        DisplayMetricsHolder dm = new DisplayMetricsHolder(this);
        // 横屏桌面占满大半屏（2640x1200 横屏画面），竖屏保持 460dp
        return dm.w > dm.h ? Math.max(Ui.dp(this, 300), dm.h * 72 / 100) : Ui.dp(this, 460);
    }
    /** 旋转不重建页面/视图：只调视图高度+重同步 Surface，连接不丢（v2.5）。 */
    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (desktopView != null && "desktop".equals(nav.current())) {
            ViewGroup.LayoutParams lp = desktopView.getLayoutParams();
            if (lp != null) { lp.height = desktopViewHeightPx(); desktopView.setLayoutParams(lp); }
            desktopView.onOrientationChanged();
            if (deskStatus != null) {
                DisplayMetricsHolder dm = new DisplayMetricsHolder(this);
                int eff = Stability.effectiveScalePercent(env.desktopTier(),
                    env.settings.resolutionScale, dm.w, dm.h);
                deskStatus.setText(deskStatusText(
                    X11Bridge.scaledResolution(dm.w, dm.h, eff)));
            }
        }
    }
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW && guestDesktopProcess != null
                && guestDesktopProcess.isAlive()) {
            long now = System.currentTimeMillis();
            if (now - lastMemWarnMs > 300_000) {
                lastMemWarnMs = now;
                toast(Stability.memoryChinese(Stability.Pressure.CRITICAL, env.memAvailKb()));
            }
        }
    }

    private void renderDesktop() {
        deskPageStartMs = System.currentTimeMillis();
        applyDesktopOrientation();
        startKeepAlive();
        env.startVirglIfNeeded();
        startAudioQuietly();
        startClipboard();
        env.ensureIceUnixDir();
        env.rotateGuestLogIfNeeded();
        // 启动 X server 独立进程 + guest 桌面；分辨率自动平衡（llvmpipe 降像素保流畅）
        DisplayMetricsHolder dm = new DisplayMetricsHolder(this);
        int effScale = Stability.effectiveScalePercent(env.desktopTier(),
            env.settings.resolutionScale, dm.w, dm.h);
        env.syncLoriePrefs(effScale);
        int[] res = X11Bridge.scaledResolution(dm.w, dm.h, effScale);
        Intent x = new Intent(this, XServerService.class);
        x.setAction(XServerService.ACTION_START);
        x.putExtra("width", res[0]); x.putExtra("height", res[1]);
        x.putExtra("dpi", X11Bridge.suggestedDpi(dm.density));
        startService(x);
        if (env.nativeBridge.lorieLibPresent()) startGuestDesktop();

        LinearLayout card = Ui.card(this, theme);
        deskStatus = Ui.subText(this, theme, deskStatusText(res), 13);
        deskStatus.setId(Ui.Ids.DESK_STATUS);
        card.addView(deskStatus);
        desktopView = new DesktopView(this);
        desktopView.setId(Ui.Ids.DESK_VIEW);
        // :xserver 死亡留痕+计数（视图层自动重绑拉起，用户无感恢复）
        desktopView.setDeathListener(reason -> {
            long ran = deskPageStartMs > 0 ? System.currentTimeMillis() - deskPageStartMs : 0;
            xWatchdog.onDeath(System.currentTimeMillis(), ran, reason);
            env.saveWatchdog("xserver", xWatchdog);
            CrashGuard.recordEvent(this, ":xserver 进程死亡", reason
                + "（看门狗自动拉起重连，累计自愈 " + xWatchdog.totalRestarts() + " 次）",
                readTail(new File(env.tmpDir(), X11Bridge.GUEST_DESKTOP_LOG), 1500));
        });
        card.addView(desktopView, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, desktopViewHeightPx()));
        pageHost.addView(card);

        LinearLayout rowBtns = Ui.row(this);
        Button keyboard = Ui.button(this, theme, "键盘", false);
        keyboard.setId(Ui.Ids.DESK_KEYBOARD);
        keyboard.setOnClickListener(v -> desktopView.toggleKeyboard());
        Button touch = Ui.button(this, theme,
            "触摸模式：" + ("trackpad".equals(env.settings.touchMode) ? "触控板" : "直触"), false);
        touch.setId(Ui.Ids.DESK_TOUCH_MODE);
        touch.setOnClickListener(v -> {
            env.settings.touchMode = "trackpad".equals(env.settings.touchMode) ? "direct" : "trackpad";
            env.saveSettings();
            render();
        });
        Button restart = Ui.button(this, theme, "重启桌面", false);
        restart.setOnClickListener(v -> {
            // 真重启：先杀旧 guest 桌面进程再起（旧版进程活着时直接返回，点了没反应）
            guestWatchdog.resetConsecutive();
            env.saveWatchdog("guest", guestWatchdog);
            killGuestDesktop();
            deskPageStartMs = System.currentTimeMillis();
            startGuestDesktop();
            toast("桌面重启中");
        });
        Button rotate = Ui.button(this, theme,
            isLandscapeNow() ? "竖屏" : "横屏", false);
        rotate.setId(Ui.Ids.DESK_ROTATE);
        rotate.setOnClickListener(v -> {
            // 一键横竖屏切换并记住（设置页也可锁定方向）
            env.settings.orientationMode = isLandscapeNow() ? "portrait" : "landscape";
            env.saveSettings();
            applyDesktopOrientation();
            env.syncLoriePrefs(Stability.effectiveScalePercent(env.desktopTier(),
                env.settings.resolutionScale,
                new DisplayMetricsHolder(this).w, new DisplayMetricsHolder(this).h));
            toast("已切换" + ("landscape".equals(env.settings.orientationMode) ? "横屏" : "竖屏")
                + "（设置页可改回自动）");
            // 不重渲染页面：onConfigurationChanged 调视图高度，连接不丢
        });
        rowBtns.addView(keyboard, Ui.weight(1));
        rowBtns.addView(touch, Ui.weight(1));
        rowBtns.addView(rotate, Ui.weight(1));
        rowBtns.addView(restart, Ui.weight(1));
        pageHost.addView(wrap(rowBtns));

        LinearLayout rowLorie = Ui.row(this);
        Button fullscreen = Ui.button(this, theme, "全屏桌面", false);
        fullscreen.setOnClickListener(v -> {
            // 上游 lorie 完整 UI（附加键栏/手势/偏好联动），与内嵌桌面共用同一 X server
            try { startActivity(new Intent(this, com.termux.x11.MainActivity.class)); }
            catch (Throwable t) {
                CrashGuard.record(this, "全屏桌面入口（libXlorie.so）", Thread.currentThread(), t);
                toast("全屏桌面打开失败，原因已记日志");
            }
        });
        Button deskPrefs = Ui.button(this, theme, "桌面设置", false);
        deskPrefs.setOnClickListener(v -> {
            try { startActivity(new Intent(this, com.termux.x11.LoriePreferences.class)); }
            catch (Throwable t) {
                CrashGuard.record(this, "桌面设置入口", Thread.currentThread(), t);
                toast("桌面设置打开失败，原因已记日志");
            }
        });
        rowLorie.addView(fullscreen, Ui.weight(1));
        rowLorie.addView(deskPrefs, Ui.weight(1));
        pageHost.addView(wrap(rowLorie));

        LinearLayout keysCard = Ui.card(this, theme);
        keysCard.setId(Ui.Ids.DESK_KEYS);
        keysCard.addView(Ui.subText(this, theme,
            "附加键栏与软键盘联动由桌面组件（lorie 输入层）提供；"
            + "触摸双模式：直触=点哪到哪，触控板=滑动移动指针、轻点左键、双指轻点右键。", 13));
        pageHost.addView(keysCard);

        LinearLayout diagCard = Ui.card(this, theme);
        diagCard.addView(Ui.text(this, theme, "桌面诊断（出问题看这里）", 16, true));
        deskDiag = Ui.subText(this, theme, "诊断中…", 12);
        deskDiag.setId(Ui.Ids.DESK_DIAG);
        diagCard.addView(deskDiag);
        Button copyDiag = Ui.button(this, theme, "复制诊断", false);
        copyDiag.setId(Ui.Ids.DESK_DIAG_COPY);
        copyDiag.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Linux桌面诊断", deskDiagText()));
            toast("诊断已复制，发给维护者即可定位");
        });
        diagCard.addView(copyDiag);
        pageHost.addView(diagCard);
        deskHandler.removeCallbacks(deskDiagPoll);
        deskHandler.post(deskDiagPoll);
    }

    private final Runnable deskDiagPoll = new Runnable() {
        @Override public void run() {
            if (deskDiag != null && deskDiag.isAttachedToWindow()) {
                deskDiag.setText(deskDiagText());
                deskHandler.postDelayed(this, 2000);
            }
        }
    };

    private String deskDiagText() {
        StringBuilder sb = new StringBuilder();
        sb.append("图形档位：").append(GraphicsTier.chineseName(
            deskTierOverride != null ? deskTierOverride : env.desktopTier())).append('\n');
        sb.append(env.gpuProbeMemory().chineseLine()).append('\n');
        if (!deskProbeLine.isEmpty()) sb.append(deskProbeLine).append('\n');
        sb.append("X server 状态：").append(readTail(env.xserverStatusFile(), 500).trim()).append('\n');
        File sock = new File(env.x11SocketDir(), "X" + X11Bridge.DISPLAY_NUMBER);
        sb.append("X socket：").append(sock.exists() ? "已就绪 " : "未就绪 ")
            .append(sock.getAbsolutePath()).append('\n');
        sb.append("xkb 数据：").append(env.xkbPresent() ? "有" : "缺（将自动补装）")
            .append("　X11 字体：").append(env.xfontsPresent() ? "有" : "缺（将自动补装）").append('\n');
        sb.append("桌面视图：").append(desktopView == null ? "未建"
            : desktopView.connected() ? "已连接" : "未连接 " + desktopView.statusText()).append('\n');
        if (desktopView != null) sb.append(desktopView.connectionDiag()).append('\n');
        sb.append("guest 桌面进程：").append(guestDesktopProcess == null ? "未启动"
            : guestDesktopProcess.isAlive() ? "运行中" : "已退出").append('\n');
        String log = readTail(new File(env.tmpDir(), X11Bridge.GUEST_DESKTOP_LOG), 1500).trim();
        // 视图未连接超过 30 秒：给中文原因推断，不让人对着黑屏猜
        boolean viewOk = desktopView != null && desktopView.connected();
        long waitedSec = (System.currentTimeMillis() - deskPageStartMs) / 1000;
        if (!viewOk && deskPageStartMs > 0 && waitedSec >= 30) {
            sb.append("未连接原因推断（已等 ").append(waitedSec).append(" 秒）：");
            if (!sock.exists())
                sb.append("X server socket 还没就绪，多半在补装 xkb/字体或 X server 起不来，看上方 X server 状态");
            else if (GraphicsProbe.logShowsGlFailure(log))
                sb.append("当前图形档 GL 初始化失败、桌面被重试拖住，正在自动降档重试，稍等画面");
            else if (guestDesktopProcess == null || !guestDesktopProcess.isAlive())
                sb.append("guest 桌面进程没在跑，点「重启桌面」再试，仍不行复制诊断发回");
            else
                sb.append("X server 与 guest 桌面都在跑，视图连接没接上，点「重启桌面」或返回重进桌面页");
            sb.append('\n');
        }
        sb.append(guestWatchdog.chineseLine("guest 桌面")).append('\n');
        sb.append(xWatchdog.chineseLine("X server")).append('\n');
        if (!watchdogLine.isEmpty()) sb.append(watchdogLine).append('\n');
        sb.append("音频自愈重启：").append(audioHost == null ? 0 : audioHost.restartCount())
            .append(" 次\n");
        sb.append(Stability.memoryChinese(Stability.memoryPressure(
            env.memAvailKb(), env.memTotalKb(), env.systemLowMemory()), env.memAvailKb())).append('\n');
        sb.append("方向：").append(isLandscapeNow() ? "横屏" : "竖屏")
            .append("（设置锁定：").append(env.settings.orientationMode).append("）\n");
        for (String w : Stability.classifyGuestWarnings(log))
            sb.append("已知警告：").append(w).append('\n');
        sb.append("guest 桌面日志尾部：\n").append(log.isEmpty() ? "（暂无）" : log);
        return sb.toString();
    }

    private static String readTail(File f, int maxChars) {
        // 只读尾部字节，不整文件进内存（日志再大也不爆，v2.5）
        try {
            if (!f.isFile()) return "（暂无）";
            long len = f.length();
            int want = (int) Math.min(len, (long) maxChars * 3);
            byte[] b = new byte[want];
            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
                raf.seek(len - want);
                raf.readFully(b);
            }
            String s = new String(b, StandardCharsets.UTF_8);
            return s.length() > maxChars ? s.substring(s.length() - maxChars) : s;
        } catch (Exception e) {
            return "（读失败：" + e.getMessage() + "）";
        }
    }

    private String deskStatusText(int[] res) {
        DisplayMetricsHolder dm = new DisplayMetricsHolder(this);
        int eff = Stability.effectiveScalePercent(env.desktopTier(),
            env.settings.resolutionScale, dm.w, dm.h);
        return "分辨率 " + res[0] + "x" + res[1] + "（" + (isLandscapeNow() ? "横屏" : "竖屏") + "）　"
            + Stability.scaleChinese(env.settings.resolutionScale, eff, env.desktopTier())
            + "\n图形 " + GraphicsTier.chineseName(env.desktopTier())
            + "\n" + (audioHost == null ? "音频组件初始化失败，其余功能不受影响" : audioHost.statusChinese());
    }
    private java.lang.Process guestDesktopProcess;
    /** 杀 guest 桌面进程（重启/降档用）：标记主动杀，看门狗不误判崩溃。 */
    private void killGuestDesktop() {
        java.lang.Process p = guestDesktopProcess;
        intentionalKillFor = p;
        guestDesktopProcess = null;
        new Thread(() -> {
            try {
                // 先杀净 guest 内 XFCE 子进程（只杀 proot 父进程会留孤儿叠双开，v2.4）
                env.killGuestDesktopProcesses();
                if (p != null && p.isAlive()) {
                    p.destroy();
                    if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly();
                }
            } catch (Exception ignored) {}
        }, "guest-desktop-kill").start();
    }
    /**
     * 桌面启动（v2.3 探针定档 + v2.5 看门狗自愈）：
     * 起步档 = 本次降档覆盖 > 探针记忆能通的档 > 自动/手动选档；
     * 没探过的档逐档 guest 内实测，不通自动降，结论落盘记忆。
     * 监控循环常驻：早期（60 秒内）退出/GL 失败降档重试；
     * 稳定运行后退出落中文崩溃记录并限频自动重启（退避 1~30 秒，
     * 连续短命死 6 次停手报中文防死循环，手动「重启桌面」清计数）。
     */
    private void startGuestDesktop() {
        new Thread(() -> {
            try {
                if (guestDesktopProcess != null && guestDesktopProcess.isAlive()) return;
                // 等 X socket 就绪再探针/起 XFCE（X server 预检补装可能要几分钟）
                File sock = new File(env.x11SocketDir(), "X" + X11Bridge.DISPLAY_NUMBER);
                for (int i = 0; i < 300 && !sock.exists(); i++) Thread.sleep(1000);

                GraphicsTier.Tier start = deskTierOverride != null ? deskTierOverride : env.desktopTier();
                Map<GraphicsTier.Tier, Boolean> probed =
                    new EnumMap<>(env.gpuProbeMemory().probed);
                GraphicsTier.Tier tier = GraphicsProbe.decide(start, probed);
                while (tier == null) {
                    GraphicsTier.Tier toProbe = GraphicsProbe.nextToProbe(start, probed);
                    if (toProbe == null) { tier = GraphicsTier.Tier.LLVPIPE; break; }
                    deskProbeLine = "图形探针：正在实测 " + GraphicsTier.id(toProbe) + "…";
                    GraphicsProbe.Result r = env.runGuestProbe(toProbe);
                    probed.put(toProbe, r.ok);
                    deskProbeLine = "图形探针：" + r.reason
                        + (r.ok ? "" : "，自动降档");
                    if (!r.ok) {
                        final GraphicsTier.Tier bad = toProbe;
                        runOnUiThread(() -> toast(GraphicsTier.chineseName(bad)
                            + " 在本机不通，已自动降档"));
                    }
                    tier = GraphicsProbe.decide(start, probed);
                }
                // 定档落盘记忆 + 同步 guest 图形配置；与选档不同则本次覆盖
                env.saveGpuProbeMemory(probed, tier);
                env.applyProbedTier(tier);
                if (tier != env.tier()) deskTierOverride = tier;
                if (tier == GraphicsTier.Tier.VIRGL) env.startVirglFor(tier);
                deskProbeLine = "图形探针：本机用 " + GraphicsTier.id(tier)
                    + "（" + GraphicsTier.chineseName(tier) + "）";

                // 起新桌面之前杀净旧 XFCE 残留，防双开叠加（v2.4 真机日志）
                env.ensureIceUnixDir();
                env.rotateGuestLogIfNeeded();
                env.killGuestDesktopProcesses();
                guestDesktopProcess = env.nativeBridge.process(
                    env.prootArgvTier(tier, ProotCommand.desktopCommand())).start();
                guestStartedMs = System.currentTimeMillis();
                java.lang.Process p = guestDesktopProcess;
                GraphicsTier.Tier next = GraphicsTier.nextTier(tier);
                // 常驻监控：5 秒一轮，直到本进程被接管/主动杀/看门狗停手
                for (int i = 0; ; i++) {
                    Thread.sleep(5000);
                    if (guestDesktopProcess != p || intentionalKillFor == p) return;
                    boolean exited = !p.isAlive();
                    long ranMs = System.currentTimeMillis() - guestStartedMs;
                    String log = readTail(new File(env.tmpDir(), X11Bridge.GUEST_DESKTOP_LOG), 4000);
                    boolean glDead = !exited && i >= 3 && i < 12
                        && GraphicsProbe.logShowsGlFailure(log)
                        && (desktopView == null || !desktopView.connected());
                    if (!exited && !glDead) continue;
                    if (guestDesktopProcess != p || intentionalKillFor == p) return;
                    // 早期失败且可降档：记 fail 入记忆、杀进程降档重走探针链
                    if (next != null && ranMs < 90_000) {
                        probed.put(tier, false);
                        env.saveGpuProbeMemory(probed, next);
                        deskProbeLine = "图形探针：" + GraphicsTier.id(tier)
                            + (exited ? " 桌面进程退出" : " GL 初始化失败") + "，自动降到 "
                            + GraphicsTier.id(next);
                        CrashGuard.recordEvent(this, "guest 桌面进程退出",
                            GraphicsTier.id(tier) + " 档桌面" + (exited ? "进程退出" : "GL 初始化失败")
                                + "，自动降档到 " + GraphicsTier.id(next) + " 重试", log);
                        final GraphicsTier.Tier to = next;
                        runOnUiThread(() -> toast("桌面没起来，已自动降档到 "
                            + GraphicsTier.chineseName(to) + " 重试"));
                        killGuestDesktop();
                        Thread.sleep(1500);
                        deskTierOverride = next;
                        startGuestDesktop();
                        return;
                    }
                    if (!exited) continue; // GL 日志但已稳定连接：无害，不杀
                    // 稳定运行后退出：留痕 + 看门狗限频自愈
                    int exitCode = -1;
                    try { exitCode = p.exitValue(); } catch (Exception ignored) {}
                    String exitMarker = readTail(
                        new File(env.tmpDir(), "linuxdesk-desktop.exit"), 200).trim();
                    String reason = "XFCE 桌面进程退出，" + CrashLog.exitCodeChinese(exitCode)
                        + "，本次运行 " + (ranMs / 1000) + " 秒"
                        + (exitMarker.isEmpty() ? "" : "，guest 标记：" + exitMarker);
                    Stability.Decision decision = guestWatchdog.onDeath(
                        System.currentTimeMillis(), ranMs, reason);
                    env.saveWatchdog("guest", guestWatchdog);
                    watchdogLine = guestWatchdog.chineseLine("guest 桌面");
                    CrashGuard.recordEvent(this, "guest 桌面进程退出", reason
                        + (decision == Stability.Decision.RESTART
                            ? "（看门狗自动重启，累计自愈 " + guestWatchdog.totalRestarts() + " 次）"
                            : "（连续失败过多，看门狗停手防死循环，点「重启桌面」再试）"), log);
                    guestDesktopProcess = null;
                    if (decision == Stability.Decision.GIVE_UP) {
                        runOnUiThread(() -> toast("桌面连续起不来，已停手防死循环："
                            + "复制诊断发回，或点「重启桌面」再试"));
                        return;
                    }
                    runOnUiThread(() -> toast("桌面退出了，正在自动恢复…"));
                    Thread.sleep(guestWatchdog.restartDelayMs());
                    startGuestDesktop();
                    return;
                }
            } catch (IOException e) {
                CrashGuard.recordEvent(this, "guest 桌面启动",
                    "桌面启动失败：" + e.getMessage(),
                    readTail(new File(env.tmpDir(), X11Bridge.GUEST_DESKTOP_LOG), 1500));
                runOnUiThread(() -> toast("桌面启动失败：" + e.getMessage()));
            } catch (InterruptedException ignored) {}
        }, "guest-desktop").start();
    }

    // ---------- 容器管理 ----------
    private void renderContainers() {
        LinearLayout listCard = Ui.card(this, theme);
        listCard.setId(Ui.Ids.CONT_LIST);
        listCard.addView(Ui.text(this, theme, "我的容器", 17, true));
        List<ContainerConfig> containers = ContainerOps.list(env.baseDir());
        if (containers.isEmpty())
            listCard.addView(Ui.subText(this, theme, "还没有容器，先到首页开始安装", 14));
        for (ContainerConfig c : containers) {
            Ui.addSpacer(listCard, this, 6);
            boolean active = c.name.equals(env.container());
            boolean installed = ContainerOps.isInstalled(env.baseDir(), c.name);
            listCard.addView(Ui.text(this, theme,
                (active ? "● " : "○ ") + c.title + "（" + c.name + "）", 15, true));
            String detailBase = (installed ? "已安装" : "未安装") + "　版本 " + c.version;
            TextView detail = Ui.subText(this, theme, detailBase + "　占用 后台统计中…", 13);
            listCard.addView(detail);
            updateDirSizeAsync(detail, detailBase,
                ContainerOps.containerDir(env.baseDir(), c.name), "　占用 ");
            if (!active) {
                Button use = Ui.button(this, theme, "切换到这个容器", false);
                use.setOnClickListener(v -> {
                    env.settings.activeContainer = c.name;
                    env.saveSettings();
                    render();
                });
                listCard.addView(use, Ui.matchWrap());
            }
            for (String[] q : c.quickCommands) {
                Button b = Ui.button(this, theme, q[0], false);
                b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                b.setOnClickListener(v -> {
                    if (!ensureReady()) return;
                    go("terminal");
                    newSession(q[1]);
                    renderSessionBar();
                });
                Ui.addSpacer(listCard, this, 4);
                listCard.addView(b, Ui.matchWrap());
            }
        }
        pageHost.addView(listCard);

        LinearLayout ops = Ui.card(this, theme);
        ops.addView(Ui.text(this, theme, "备份与恢复", 16, true));
        Button backup = Ui.button(this, theme, "备份当前容器（打包+校验）", true);
        backup.setId(Ui.Ids.CONT_BACKUP);
        backup.setOnClickListener(v -> doBackup());
        Ui.addSpacer(ops, this, 6); ops.addView(backup, Ui.matchWrap());
        Button restore = Ui.button(this, theme, "从备份恢复（选文件）", false);
        restore.setId(Ui.Ids.CONT_RESTORE);
        restore.setOnClickListener(v -> pickFile(REQ_RESTORE));
        Ui.addSpacer(ops, this, 6); ops.addView(restore, Ui.matchWrap());
        Button reset = Ui.button(this, theme, "重置容器（删掉重装）", false);
        reset.setId(Ui.Ids.CONT_RESET);
        reset.setOnClickListener(v -> confirmReset());
        Ui.addSpacer(ops, this, 6); ops.addView(reset, Ui.matchWrap());
        pageHost.addView(ops);

        LinearLayout io = Ui.card(this, theme);
        io.addView(Ui.text(this, theme, "导入导出", 16, true));
        Button add = Ui.button(this, theme, "新建容器（复制当前配置）", false);
        add.setId(Ui.Ids.CONT_ADD);
        add.setOnClickListener(v -> promptNewContainer());
        Ui.addSpacer(io, this, 6); io.addView(add, Ui.matchWrap());
        Button export = Ui.button(this, theme, "导出容器配置（分享）", false);
        export.setId(Ui.Ids.CONT_EXPORT);
        export.setOnClickListener(v -> exportConfig());
        Ui.addSpacer(io, this, 6); io.addView(export, Ui.matchWrap());
        Button imp = Ui.button(this, theme, "导入容器配置/rootfs 包（选文件）", false);
        imp.setId(Ui.Ids.CONT_IMPORT);
        imp.setOnClickListener(v -> pickFile(REQ_IMPORT));
        Ui.addSpacer(io, this, 6); io.addView(imp, Ui.matchWrap());
        io.addView(Ui.subText(this, theme,
            "手动导入系统包（备选）：选 rootfs 包文件（如 linuxdesk-debian13-arm64.tar.zst），"
            + "会自动安全解包并配置。文件桥：手机存储在 Linux 里是 /android，共享目录是 /public；"
            + "系统文件管理器里也能看到「Linux容器」和「Linux共享目录」。", 13));
        pageHost.addView(io);
    }
    private void doBackup() {
        if (!env.rootfsReady()) { toast("容器还没安装，不能备份"); return; }
        toast("备份中，稍等…");
        new Thread(() -> {
            try {
                File dir = ContainerOps.backupsDir(env.baseDir());
                dir.mkdirs();
                String name = env.container() + "-backup-"
                    + new java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(new Date())
                    + ".tar.gz";
                Backup.Result r = Backup.create(env.rootfs(), new File(dir, name),
                    env.container(), "1.0.0", null);
                runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle("备份完成").setMessage(r.describe()
                        + "\n位置：app 私有目录 backups/，可用系统文件管理器经「Linux共享目录」拷出（先复制到 public）。")
                    .setPositiveButton("知道了", null).show());
            } catch (Exception e) {
                runOnUiThread(() -> toast("备份失败：" + e.getMessage()));
            }
        }, "backup").start();
    }
    private void confirmReset() {
        new AlertDialog.Builder(this)
            .setTitle("重置容器「" + env.container() + "」？")
            .setMessage(String.join("\n", Backup.resetPlan(env.container())))
            .setPositiveButton("确定重置", (d, w) -> new Thread(() -> {
                try {
                    ContainerOps.deleteRecursively(env.containerDir());
                    runOnUiThread(() -> { toast("已重置，回首页重新安装"); showPage("home"); });
                } catch (IOException e) {
                    runOnUiThread(() -> toast("重置失败：" + e.getMessage()));
                }
            }, "reset").start())
            .setNegativeButton("取消", null)
            .show();
    }
    private void promptNewContainer() {
        EditText input = new EditText(this);
        input.setHint("新容器名（小写字母/数字）");
        new AlertDialog.Builder(this)
            .setTitle("新建容器")
            .setMessage("新容器需要单独下载系统；配置先复制当前容器的。")
            .setView(input)
            .setPositiveButton("创建", (d, w) -> {
                String name = input.getText().toString().trim();
                String err = ContainerOps.validateNewName(env.baseDir(), name);
                if (err != null) { toast(err); return; }
                try {
                    ContainerConfig c = ContainerConfig.defaultDebian();
                    c.name = name; c.title = name;
                    c.rootfs = "containers/" + name + "/rootfs";
                    ContainerOps.saveConfig(env.baseDir(), c);
                    env.settings.activeContainer = name;
                    env.saveSettings();
                    toast("已创建并切换，去首页开始安装");
                    showPage("home");
                } catch (IOException e) { toast("创建失败：" + e.getMessage()); }
            })
            .setNegativeButton("取消", null)
            .show();
    }
    private void exportConfig() {
        try {
            ContainerConfig c = ContainerConfig.parse(new String(Files.readAllBytes(
                ContainerOps.configFile(env.baseDir(), env.container()).toPath()), StandardCharsets.UTF_8));
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "Linux桌面容器配置 " + c.name);
            send.putExtra(Intent.EXTRA_TEXT, ContainerOps.exportConfig(c));
            startActivity(Intent.createChooser(send, "导出容器配置"));
        } catch (Exception e) { toast("导出失败：" + e.getMessage()); }
    }
    private void pickFile(int request) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, request);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        new Thread(() -> {
            try {
                File tmp = new File(env.downloadDir(), "import-" + System.currentTimeMillis());
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[1 << 16]; int n;
                    while (in != null && (n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                byte[] headBuf = new byte[4096];
                int headLen;
                try (InputStream hin = new FileInputStream(tmp)) { headLen = hin.read(headBuf); }
                String head = headLen > 0
                    ? new String(headBuf, 0, headLen, StandardCharsets.UTF_8) : "";
                if (request == REQ_IMPORT && tmp.length() < (1 << 20)
                        && head.contains("name:") && head.contains("distro:")) {
                    ContainerConfig c = ContainerOps.importConfig(env.baseDir(),
                        new String(Files.readAllBytes(tmp.toPath()), StandardCharsets.UTF_8));
                    runOnUiThread(() -> { toast("已导入容器配置 " + c.name); render(); });
                } else if (request == REQ_RESTORE || request == REQ_IMPORT) {
                    // rootfs 包 / 备份包：安全解包进当前容器
                    File named = new File(env.downloadDir(), guessArchiveName(uri, tmp));
                    tmp.renameTo(named);
                    SetupController sc = new SetupController(env, silentUi());
                    SafeExtract.Report rep = sc.extractArchive(named, env.rootfs());
                    env.configureGuest();
                    runOnUiThread(() -> {
                        toast("导入完成：" + rep.describe());
                        showPage("home");
                    });
                }
            } catch (Exception e) {
                runOnUiThread(() -> toast("导入失败：" + e.getMessage()));
            }
        }, "import").start();
    }
    private String guessArchiveName(Uri uri, File tmp) {
        String s = uri.toString().toLowerCase(Locale.ROOT);
        if (s.contains(".tar.xz")) return "import.tar.xz";
        if (s.contains(".tar.zst")) return "import.tar.zst";
        if (s.contains(".tar.gz") || s.contains(".tgz")) return "import.tar.gz";
        if (s.contains(".tar")) return "import.tar";
        return "import.tar.gz";
    }
    private SetupController.Ui silentUi() {
        return new SetupController.Ui() {
            public void log(String line) {}
            public void progress(int percent, String text) {}
            public void stageChanged(SetupPipeline.Stage stage) {}
            public void finished(boolean ok, String message) {}
            public void needPhantomGuide(List<String> steps, String verdict) {}
        };
    }

    // ---------- 设置 ----------
    private void renderSettings() {
        LinearLayout themeCard = Ui.card(this, theme);
        themeCard.setId(Ui.Ids.SET_THEME);
        themeCard.addView(Ui.text(this, theme, "主题（点选即换）", 16, true));
        LinearLayout themeRow = Ui.row(this);
        for (Themes.Theme t : Themes.ALL) {
            Button b = Ui.button(this, t, t.name, t.id.equals(env.settings.themeId));
            b.setTextSize(12);
            b.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
            b.setOnClickListener(v -> {
                env.settings.themeId = t.id;
                env.saveSettings();
                render();
            });
            themeRow.addView(b, Ui.weight(1));
        }
        Ui.addSpacer(themeCard, this, 6);
        themeCard.addView(themeRow);
        pageHost.addView(themeCard);

        LinearLayout sys = Ui.card(this, theme);
        sys.addView(Ui.text(this, theme, "系统", 16, true));
        sys.addView(choiceRow("图形档位", Ui.Ids.SET_GPU,
            new String[][]{{"auto", "自动（推荐）"}, {"turnip", "turnip 硬件"}, {"virgl", "virgl 硬件"}, {"llvmpipe", "软件渲染"}},
            env.settings.gpuMode, v -> {
                env.settings.gpuMode = v; env.saveSettings();
                // 改档位清探针记忆：下次进桌面从选定档重新实测（手动改回说了算）
                env.clearGpuProbeMemory();
                deskTierOverride = null;
                new Thread(() -> env.runFixes(), "gpu-fix").start();
                toast("图形档位：" + GraphicsTier.chineseName(env.tier()) + "（重启桌面时重新探测）");
            }));
        sys.addView(choiceRow("apt 软件源", Ui.Ids.SET_APT,
            new String[][]{{"cn", "境内镜像（推荐）"}, {"official", "官方源"}},
            env.settings.aptSource, v -> {
                env.settings.aptSource = v; env.saveSettings();
                try {
                    if (env.rootfsReady())
                        env.writeGuest(env.rootfs(), "etc/apt/sources.list", AptSources.sourcesList(v), false);
                    toast("已切换：" + AptSources.chineseName(v));
                } catch (IOException e) { toast("切换失败：" + e.getMessage()); }
            }));
        sys.addView(choiceRow("定时检查更新", Ui.Ids.SET_UPDATE,
            new String[][]{{"daily", "每天"}, {"weekly", "每周"}, {"off", "关闭"}},
            env.settings.updateInterval, v -> {
                env.settings.updateInterval = v; env.saveSettings();
                UpdateJobService.schedule(this, v);
                toast(UpdatePolicy.chineseName(v));
            }));
        sys.addView(choiceRow("桌面触摸模式", Ui.Ids.SET_TOUCH,
            new String[][]{{"direct", "直触"}, {"trackpad", "触控板"}},
            env.settings.touchMode, v -> { env.settings.touchMode = v; env.saveSettings(); }));
        sys.addView(choiceRow("桌面分辨率", Ui.Ids.SET_RESOLUTION,
            new String[][]{{"0", "自动平衡（推荐）"}, {"100", "全分辨率"}, {"75", "75%（更流畅）"}, {"50", "50%（最流畅）"}},
            "" + env.settings.resolutionScale, v -> {
                env.settings.resolutionScale = Integer.parseInt(v); env.saveSettings();
                toast("分辨率档已改，重启桌面后生效（软件渲染自动平衡降像素保流畅）");
            }));
        sys.addView(choiceRow("桌面方向（横屏）", Ui.Ids.SET_ORIENTATION,
            new String[][]{{"auto", "自动旋转"}, {"landscape", "锁定横屏"}, {"portrait", "锁定竖屏"}},
            env.settings.orientationMode, v -> {
                env.settings.orientationMode = v; env.saveSettings();
                DisplayMetricsHolder dm = new DisplayMetricsHolder(this);
                env.syncLoriePrefs(Stability.effectiveScalePercent(env.desktopTier(),
                    env.settings.resolutionScale, dm.w, dm.h));
                toast("桌面方向：" + ("landscape".equals(v) ? "锁定横屏"
                    : "portrait".equals(v) ? "锁定竖屏" : "自动旋转（横竖屏随手机）"));
            }));
        pageHost.addView(sys);

        LinearLayout feat = Ui.card(this, theme);
        feat.addView(Ui.text(this, theme, "功能开关", 16, true));
        feat.addView(switchRow("音频输出", Ui.Ids.SET_AUDIO, env.settings.audioEnabled, v -> {
            env.settings.audioEnabled = v; env.saveSettings();
            if (v) startAudioQuietly(); else if (audioHost != null) audioHost.stop();
        }));
        feat.addView(switchRow("麦克风桥", Ui.Ids.SET_MIC, env.settings.micEnabled, v -> {
            env.settings.micEnabled = v; env.saveSettings();
            if (v) requestMic();
            else if (audioHost != null) audioHost.stopMicBridge();
        }));
        feat.addView(switchRow("剪贴板双向同步", Ui.Ids.SET_CLIPBOARD, env.settings.clipboardSync, v -> {
            env.settings.clipboardSync = v; env.saveSettings();
            if (v) startClipboard(); else if (clipboardSync != null) clipboardSync.stop();
        }));
        feat.addView(switchRow("全屏桌面底部附加键栏默认显示", Ui.Ids.SET_EXTRA_KEYS,
            env.settings.extraKeysVisible, v -> {
                env.settings.extraKeysVisible = v; env.saveSettings();
                env.syncExtraKeysDefault();
                toast(v ? "附加键栏默认显示（全屏里点右下小把手可收起）"
                    : "附加键栏默认隐藏（全屏里点右下小把手唤回）");
            }));
        feat.addView(switchRow("手机存储挂载到 /android", Ui.Ids.SET_SDCARD, env.settings.sdcardMount, v -> {
            env.settings.sdcardMount = v; env.saveSettings();
            toast("重启终端/桌面后生效");
        }));
        pageHost.addView(feat);

        LinearLayout perm = Ui.card(this, theme);
        perm.addView(Ui.text(this, theme, "权限与保活", 16, true));
        Button battery = Ui.button(this, theme,
            "电池白名单（" + (env.batteryWhitelisted() ? "已设置" : "未设置，点这里") + "）", false);
        battery.setId(Ui.Ids.SET_BATTERY);
        battery.setOnClickListener(v -> openBatterySettings());
        Ui.addSpacer(perm, this, 6); perm.addView(battery, Ui.matchWrap());
        Button files = Ui.button(this, theme,
            "文件访问授权（" + (env.sdcardGranted() ? "已授权" : "未授权，点这里") + "）", false);
        files.setId(Ui.Ids.SET_FILE_ACCESS);
        files.setOnClickListener(v -> requestFileAccess());
        Ui.addSpacer(perm, this, 6); perm.addView(files, Ui.matchWrap());
        Ui.addSpacer(perm, this, 8);
        perm.addView(Ui.subText(this, theme, Stability.magicOsGuide(), 13));
        pageHost.addView(perm);

        LinearLayout about = Ui.card(this, theme);
        about.setId(Ui.Ids.SET_ABOUT);
        about.addView(Ui.text(this, theme, "关于", 16, true));
        about.addView(Ui.subText(this, theme,
            "Linux桌面 v2.5（com.linuxdesk）\n免 Root 在手机上跑完整 Debian + XFCE。\n"
            + "不跑 systemd/Docker（proot 天花板）；图形三档自动选；境内线路竞速下载。\n"
            + "开源组件：proot / PulseAudio / Mesa / virgl / termux-x11 lorie，"
            + "许可证与源码获取方式随包附带（assets/licenses）。", 13));
        pageHost.addView(about);
    }
    private interface ChoiceListener { void onChoice(String value); }
    private LinearLayout choiceRow(String label, int id, String[][] options, String current, ChoiceListener l) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setId(id);
        Ui.addSpacer(col, this, 8);
        col.addView(Ui.text(this, theme, label, 14, false));
        LinearLayout row = Ui.row(this);
        for (String[] o : options) {
            Button b = Ui.button(this, theme, o[1], o[0].equals(current));
            b.setTextSize(12);
            b.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
            b.setOnClickListener(v -> { l.onChoice(o[0]); render(); });
            row.addView(b, Ui.weight(1));
        }
        Ui.addSpacer(col, this, 4);
        col.addView(row);
        return col;
    }
    private interface SwitchListener { void onChange(boolean v); }
    private LinearLayout switchRow(String label, int id, boolean value, SwitchListener l) {
        LinearLayout row = Ui.row(this);
        row.setId(id);
        row.addView(Ui.text(this, theme, label, 14, false), Ui.weight(1));
        Switch sw = new Switch(this);
        sw.setChecked(value);
        sw.setOnCheckedChangeListener((b, checked) -> l.onChange(checked));
        row.addView(sw);
        Ui.addSpacer(row, this, 2);
        return row;
    }
    private void requestMic() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_RECORD);
        } else {
            toast(audioHost != null && audioHost.startMicBridge() ? "麦克风桥已启动" : "麦克风桥启动失败");
        }
    }
    @Override public void onRequestPermissionsResult(int request, String[] perms, int[] results) {
        super.onRequestPermissionsResult(request, perms, results);
        if (request == REQ_RECORD && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED)
            toast(audioHost != null && audioHost.startMicBridge() ? "麦克风桥已启动" : "麦克风桥启动失败");
    }
    private void requestFileAccess() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } else {
                requestPermissions(new String[]{
                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 104);
            }
        } catch (Exception e) { toast("请到系统设置里给本 app 文件访问权限"); }
    }

    // ---------- 诊断 ----------
    private void renderDoctor() {
        LinearLayout card = Ui.card(this, theme);
        TextView report = Ui.text(this, theme, "正在诊断（子进程实测约 1 秒）…", 14, false);
        report.setId(Ui.Ids.DOCTOR_REPORT);
        report.setTypeface(android.graphics.Typeface.MONOSPACE);
        card.addView(report);
        pageHost.addView(card);
        Button stability = Ui.button(this, theme, "一键稳定性自检（长稳检查）", true);
        stability.setId(Ui.Ids.DOCTOR_STABILITY);
        stability.setOnClickListener(v -> runStabilityCheck(report));
        pageHost.addView(wrap(stability));
        Button copyAll = Ui.button(this, theme, "复制诊断+崩溃记录", false);
        copyAll.setId(Ui.Ids.DOCTOR_COPY);
        copyAll.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Linux桌面诊断",
                report.getText() + "\n\n" + CrashGuard.readHistory(this)));
            toast("诊断与崩溃记录已复制，发给维护者即可定位");
        });
        pageHost.addView(wrap(copyAll));
        Button rerun = Ui.button(this, theme, "重新诊断", false);
        rerun.setId(Ui.Ids.DOCTOR_RERUN);
        rerun.setOnClickListener(v -> render());
        pageHost.addView(wrap(rerun));
        new Thread(() -> {
            int[] phantom = env.phantomProbe();
            Doctor.Inputs in = new Doctor.Inputs();
            in.abi = env.abi(); in.model = Build.MODEL; in.sdkInt = Build.VERSION.SDK_INT;
            in.cpuCount = env.cpuCount(); in.memTotalKb = env.memTotalKb(); in.freeBytes = env.freeBytes();
            in.vulkanVersion = env.vulkanVersion(); in.kgsl = env.kgslExists();
            in.aliveChildren = phantom[0]; in.attemptedChildren = phantom[1];
            in.prootPresent = env.nativeBridge.prootPresent();
            in.loriePresent = env.nativeBridge.lorieLibPresent() && env.nativeBridge.lorieClassPresent();
            in.pulsePresent = env.nativeBridge.pulsePresent();
            in.virglPresent = env.nativeBridge.virglPresent();
            in.rootfsReady = env.rootfsReady();
            in.sdcardGranted = env.sdcardGranted();
            in.batteryWhitelisted = env.batteryWhitelisted();
            in.audioRunning = audioHost != null && audioHost.isRunning();
            in.tier = env.tier();
            in.rootfsVersion = UpdateJobService.currentVersion(env);
            String text = Doctor.report(Doctor.run(in))
                + "\n\n" + guestWatchdog.chineseLine("guest 桌面")
                + "\n" + xWatchdog.chineseLine("X server")
                + "\n崩溃/死亡记录：" + CrashGuard.historyCount(this) + " 条（点上方按钮复制）";
            runOnUiThread(() -> report.setText(text));
        }, "doctor").start();
    }

    /** 一键稳定性自检（v2.5）：X server/guest/音频/视图/内存/存储中文结论。 */
    private void runStabilityCheck(TextView report) {
        report.setText("正在做稳定性自检…");
        new Thread(() -> {
            Stability.Inputs in = new Stability.Inputs();
            File sock = new File(env.x11SocketDir(), "X" + X11Bridge.DISPLAY_NUMBER);
            in.xSocketReady = sock.exists();
            File status = env.xserverStatusFile();
            if (status.isFile())
                in.xHeartbeatAgeSec = Math.max(0,
                    (System.currentTimeMillis() - status.lastModified()) / 1000);
            java.util.List<Integer> pids = env.guestDesktopPids();
            in.guestProcessCount = pids.size();
            in.guestAlive = !pids.isEmpty()
                || (guestDesktopProcess != null && guestDesktopProcess.isAlive());
            in.viewConnected = desktopView != null && desktopView.connected();
            in.audioEnabled = env.settings.audioEnabled;
            in.audioRunning = audioHost != null && audioHost.isRunning();
            in.audioRestarts = audioHost == null ? 0 : audioHost.restartCount();
            in.memAvailKb = env.memAvailKb();
            in.memTotalKb = env.memTotalKb();
            in.systemLowMemory = env.systemLowMemory();
            in.freeBytes = env.freeBytes();
            File guestLog = new File(env.tmpDir(), X11Bridge.GUEST_DESKTOP_LOG);
            in.guestLogBytes = guestLog.isFile() ? guestLog.length() : 0;
            in.crashRecordCount = CrashGuard.historyCount(this);
            in.batteryWhitelisted = env.batteryWhitelisted();
            in.guestWatchdogLine = guestWatchdog.chineseLine("guest 桌面");
            in.xWatchdogLine = xWatchdog.chineseLine("X server");
            String text = Stability.stabilityReport(in);
            runOnUiThread(() -> report.setText(text));
        }, "stability-check").start();
    }

    // ---------- 帮助 ----------
    private void renderHelp() {
        LinearLayout card = Ui.card(this, theme);
        card.addView(Ui.text(this, theme, "不会 Linux？看这里就够了", 17, true));
        String[] lines = {
            "1. 第一次用：首页点「开始安装」，它会自动下载并装好 Debian 系统（几百 MB，建议连 Wi-Fi）。",
            "2. 想用图形界面：点「桌面」，就是电脑一样的 XFCE 桌面，有浏览器、文件管理器。",
            "3. 想敲命令：点「终端」，或者直接点终端页的「常用操作」按钮，不用背命令。",
            "4. 装软件：终端里点「装常用软件」，输入软件名回车；办公软件在容器管理页一键装。",
            "5. 连服务器：终端里点「连服务器 (ssh)」，输入 用户名@服务器地址。",
            "6. 手机文件在哪：Linux 里 /android 就是手机存储，/public 是共享目录；系统文件管理器里也能看到容器文件。",
            "7. 复制粘贴：手机和 Linux 剪贴板自动同步（设置里可关）。",
            "8. 桌面闪退/崩溃：现在会自动恢复并保存崩溃记录，主页/诊断页点复制发给维护者；多半是系统子进程限制没解除或被 MagicOS 杀后台，去「诊断」页做稳定性自检，按引导设置。",
            "11. 横屏：桌面页点「横屏」按钮，或设置里锁定横屏；全屏桌面底部附加键栏点右下小把手可收起/展开，设置里可设默认隐藏。",
            "9. 备份：容器管理页一键备份，换手机也能恢复。",
            "10. 账号：普通用户 user，sudo 免密（输 sudo 命令不用密码）。",
            "说明：这是免 Root 方案，跑不了 systemd/Docker；图形加速自动选档，卡顿时到设置里降分辨率或切软件渲染。",
        };
        for (String s : lines) {
            Ui.addSpacer(card, this, 6);
            card.addView(Ui.text(this, theme, s, 14, false));
        }
        pageHost.addView(card);
    }

    // ---------- 杂项 ----------
    private void startKeepAlive() {
        if (!env.settings.keepAlive) return;
        try {
            Intent i = new Intent(this, KeepAliveService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Exception ignored) {}
    }
    private void startClipboard() {
        if (!env.settings.clipboardSync || !env.rootfsReady()) return;
        if (clipboardSync == null)
            clipboardSync = new ClipboardSync(this, new File(env.rootfs(), "home/user"));
        clipboardSync.start();
    }
    private void startAudioQuietly() {
        try {
            if (audioHost == null) audioHost = new AudioHost(this);
            audioHost.start();
        } catch (Throwable t) {
            CrashGuard.record(this, "音频启动（libexec_pulseaudio.so）", Thread.currentThread(), t);
            toast("音频组件启动失败，桌面暂无声，其余功能不受影响");
        }
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private static final class DisplayMetricsHolder {
        final int w, h; final float density;
        DisplayMetricsHolder(Activity a) {
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            a.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            w = dm.widthPixels; h = dm.heightPixels; density = dm.density;
        }
    }

    /** .desktop 快捷方式：把 Linux 应用加到安卓启动器（容器管理/桌面菜单调用）。 */
    public void addLauncherShortcut(DesktopEntry entry) {
        if (Build.VERSION.SDK_INT < 26) { toast("系统版本太低，不支持快捷方式"); return; }
        android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) { toast("启动器不支持添加快捷方式"); return; }
        Intent launch = new Intent(this, MainActivity.class);
        launch.setAction(Intent.ACTION_VIEW);
        launch.putExtra("guest_command", entry.launchCommand());
        android.content.pm.ShortcutInfo info = new android.content.pm.ShortcutInfo.Builder(
                this, "app-" + entry.name.hashCode())
            .setShortLabel(entry.name)
            .setLongLabel(entry.name + "（Linux桌面）")
            .setIcon(android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.sym_def_app_icon))
            .setIntent(launch)
            .build();
        sm.requestPinShortcut(info, null);
    }
}
