package com.linuxdesk;

import com.linuxdesk.core.DownloadPlan;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * 竞速下载器：各线路并发探测（Range 0-0，8 秒超时），第一个成功者胜出正式下载；
 * 断点续传（本地 .part 文件 + Range），真实进度回调，可暂停；失败换下一条线路。
 * sha256 校验由上层在下载完成后做（必验），失败则删 .part 换线路重下。
 */
public final class Downloader {
    public interface Callback {
        void onLog(String line);
        void onProgress(long done, long total, long bytesPerSec, String mirrorName);
        void onDone(File file);
        void onError(String chineseReason);
    }

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile HttpURLConnection activeConn;

    public void cancel() {
        cancelled.set(true);
        HttpURLConnection c = activeConn;
        if (c != null) c.disconnect();
    }

    /** 同步执行（调用方放后台线程）。dest 为最终文件，断点在 dest.part。 */
    public void download(List<DownloadPlan.Mirror> mirrors, File dest, long expectedSize, Callback cb) {
        downloadInternal(mirrors, dest, expectedSize, cb, true);
    }

    /** 已排序线路直接下载（首启组装多文件用：线路只探测一次，不逐文件竞速）。 */
    public void downloadOrdered(List<DownloadPlan.Mirror> mirrors, File dest, long expectedSize, Callback cb) {
        downloadInternal(mirrors, dest, expectedSize, cb, false);
    }

    private void downloadInternal(List<DownloadPlan.Mirror> mirrors, File dest, long expectedSize,
                                  Callback cb, boolean race) {
        cancelled.set(false);
        File part = new File(dest.getPath() + ".part");
        dest.getParentFile().mkdirs();
        if (dest.isFile() && expectedSize > 0 && dest.length() == expectedSize) {
            cb.onLog("文件已下载完整，跳过下载");
            cb.onDone(dest);
            return;
        }
        List<DownloadPlan.Mirror> order = race ? raceOrder(mirrors, cb) : mirrors;
        if (order.isEmpty()) { cb.onError("所有下载线路都连不上，请检查网络后重试"); return; }
        String lastError = "";
        for (DownloadPlan.Mirror mirror : order) {
            if (cancelled.get()) { cb.onError("已暂停下载，下次会从断点继续"); return; }
            try {
                cb.onLog("使用线路：" + mirror.name);
                downloadFrom(mirror, part, expectedSize, cb);
                if (part.renameTo(dest) || copyMove(part, dest)) { cb.onDone(dest); return; }
                lastError = "下载完成但文件落盘失败";
            } catch (Exception e) {
                if (cancelled.get()) { cb.onError("已暂停下载，下次会从断点继续"); return; }
                lastError = mirror.name + " 失败：" + e.getMessage();
                cb.onLog(lastError + "，换下一条线路");
            }
        }
        cb.onError("全部线路下载失败（" + lastError + "）。已下载部分保留，下次断点续传。");
    }

    /** 竞速探测：并发发 Range 请求，按回应先后排序（先回的排前面）。 */
    List<DownloadPlan.Mirror> raceOrder(List<DownloadPlan.Mirror> mirrors, Callback cb) {
        cb.onLog("正在竞速测试 " + mirrors.size() + " 条下载线路（境内优先）…");
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, mirrors.size()));
        CompletionService<DownloadPlan.Mirror> cs = new ExecutorCompletionService<>(pool);
        for (DownloadPlan.Mirror m : mirrors) {
            cs.submit(() -> probe(m) ? m : null);
        }
        List<DownloadPlan.Mirror> ok = new ArrayList<>();
        long deadline = System.currentTimeMillis() + 12_000;
        for (int i = 0; i < mirrors.size(); i++) {
            long wait = deadline - System.currentTimeMillis();
            if (wait <= 0) break;
            try {
                Future<DownloadPlan.Mirror> f = cs.poll(wait, TimeUnit.MILLISECONDS);
                if (f == null) break;
                DownloadPlan.Mirror m = f.get();
                if (m != null) {
                    ok.add(m);
                    if (ok.size() == 1) cb.onLog("最快线路：" + m.name + "，开始下载");
                }
            } catch (Exception ignored) {}
        }
        pool.shutdownNow();
        // 探测没回但可能可用的线路排后面兜底（探测失败不等于下载失败）
        for (DownloadPlan.Mirror m : mirrors) if (!ok.contains(m)) ok.add(m);
        // 若全部探测失败，仍按原序尝试（直连兜底），但先告知
        return ok;
    }

    private boolean probe(DownloadPlan.Mirror m) {
        HttpURLConnection c = null;
        try {
            c = open(m.url);
            c.setConnectTimeout(6000); c.setReadTimeout(6000);
            c.setRequestProperty("Range", "bytes=0-0");
            int code = c.getResponseCode();
            return code == 200 || code == 206;
        } catch (Exception e) { return false; }
        finally { if (c != null) c.disconnect(); }
    }

    private void downloadFrom(DownloadPlan.Mirror mirror, File part, long expectedSize, Callback cb) throws IOException {
        long local = part.isFile() ? part.length() : 0;
        if (expectedSize > 0 && local > expectedSize) { part.delete(); local = 0; }
        HttpURLConnection c = open(mirror.url);
        activeConn = c;
        c.setConnectTimeout(15000); c.setReadTimeout(30000);
        if (local > 0) c.setRequestProperty("Range", DownloadPlan.rangeHeader(local));
        int code = c.getResponseCode();
        long[] range = DownloadPlan.parseContentRange(c.getHeaderField("Content-Range"));
        long total = expectedSize > 0 ? expectedSize
            : range != null && range[2] > 0 ? range[2]
            : c.getContentLengthLong() > 0 ? local + c.getContentLengthLong() : -1;
        DownloadPlan.Resume decision = DownloadPlan.decideResume(local, total, code, range == null ? -1 : range[0]);
        if (decision == DownloadPlan.Resume.ALREADY_COMPLETE) { c.disconnect(); return; }
        boolean append = decision == DownloadPlan.Resume.APPEND;
        if (code != 200 && code != 206) { c.disconnect(); throw new IOException("服务器返回 " + code); }
        if (local > 0 && append) cb.onLog("断点续传：已下 " + DownloadPlan.Progress.humanBytes(local));
        if (local > 0 && !append) cb.onLog("服务器不支持断点续传，从头下载");
        long done = append ? local : 0;
        DownloadPlan.SpeedMeter meter = new DownloadPlan.SpeedMeter();
        try (InputStream in = new BufferedInputStream(c.getInputStream());
             OutputStream out = new BufferedOutputStream(new FileOutputStream(part, append))) {
            byte[] buf = new byte[1 << 16];
            int n; long lastReport = 0;
            while ((n = in.read(buf)) > 0) {
                if (cancelled.get()) throw new IOException("用户暂停");
                out.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - lastReport >= 300) {
                    lastReport = now;
                    cb.onProgress(done, total, meter.sample(now, done), mirror.name);
                }
            }
            out.flush();
        } finally { c.disconnect(); activeConn = null; }
        cb.onProgress(done, total, 0, mirror.name);
        if (total > 0 && done < total) throw new IOException("连接中断（下到 " + done + "/" + total + "）");
    }

    private HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "LinuxDesk/2.5 (Android)");
        return c;
    }
    private boolean copyMove(File from, File to) {
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[1 << 16]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            from.delete();
            return true;
        } catch (IOException e) { return false; }
    }

    /** 拉取清单文本（小文件，多线路依次试）。 */
    public static String fetchText(List<String> urls, int timeoutMs) throws IOException {
        IOException last = null;
        for (String u : urls) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(u).openConnection();
                c.setConnectTimeout(timeoutMs); c.setReadTimeout(timeoutMs);
                c.setRequestProperty("User-Agent", "LinuxDesk/2.5 (Android)");
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                try (InputStream in = c.getInputStream(); ByteArrayOutputStream b = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[8192]; int n;
                    while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
                    return b.toString("UTF-8");
                }
            } catch (IOException e) { last = e; }
            finally { if (c != null) c.disconnect(); }
        }
        throw last == null ? new IOException("没有可用线路") : last;
    }
}
