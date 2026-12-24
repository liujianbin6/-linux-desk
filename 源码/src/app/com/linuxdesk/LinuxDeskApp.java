package com.linuxdesk;

import android.content.Context;
import com.termux.x11.LorieApp;

/**
 * Linux桌面 Application：attachBaseContext 最早装崩溃处理器；
 * lorie 初始化失败只记录不闪退，首屏不依赖桌面 native 组件。
 */
public final class LinuxDeskApp extends LorieApp {
    @Override
    protected void attachBaseContext(Context base) {
        // 先装处理器，再走父类；父类字段/初始化任何异常都有日志与错误页
        try { CrashGuard.install(base); } catch (Throwable ignored) {}
        super.attachBaseContext(base);
        try { CrashGuard.install(this); } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        try {
            super.onCreate();
        } catch (Throwable t) {
            // lorie 偏好/通知初始化失败不许拖死首屏；桌面功能用到时再报中文错
            try { CrashGuard.record(this, "Application 初始化（lorie）", Thread.currentThread(), t); }
            catch (Throwable ignored) {}
        }
        // v2.5：回收上次 native 崩溃/信号杀/低内存等 Java 抓不到的进程死亡，补中文记录
        try { CrashGuard.checkPreviousExits(this); } catch (Throwable ignored) {}
    }
}
