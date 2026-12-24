package com.linuxdesk.core;

import java.util.*;

/**
 * 组装流水线单飞门禁（全局静态状态，纯逻辑可测）。
 *
 * v1.7 真机教训：MainActivity 每次点「开始安装」都 new 一个
 * SetupController，实例级 running 标志挡不住重复点击，两条流水线
 * 并发跑 apt install 抢 dpkg 锁（lock-frontend held by apt-get）。
 * 同一容器同一时间只许一条流水线；重复点开始直接拒绝并提示。
 */
public final class SetupGate {
    private final Set<String> running = new HashSet<>();

    /** 抢占容器流水线名额；已在跑返回 false（调用方提示用户，不并发第二条）。 */
    public synchronized boolean tryAcquire(String container) {
        if (container == null || container.isEmpty()) container = "debian";
        if (running.contains(container)) return false;
        running.add(container);
        return true;
    }

    public synchronized void release(String container) {
        if (container == null || container.isEmpty()) container = "debian";
        running.remove(container);
    }

    public synchronized boolean isRunning(String container) {
        if (container == null || container.isEmpty()) container = "debian";
        return running.contains(container);
    }

    public synchronized boolean anyRunning() { return !running.isEmpty(); }
}
