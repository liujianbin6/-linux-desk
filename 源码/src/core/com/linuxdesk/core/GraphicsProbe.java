package com.linuxdesk.core;

import java.util.*;

/**
 * 图形档位真机自检（v2.3）：桌面启动前在 guest 内跑探针实测该档能不能用，
 * 不能用自动降一档（turnip→virgl→llvmpipe），结果落盘记忆，本机后续默认
 * 用能通的档，不再每回拿坏档撞墙。设置页改档位清记忆、重新探测。
 *
 * 背景（真机实证）：荣耀 X70 / Adreno 810 上 turnip 的 Vulkan 初始化失败
 * （VK_ERROR_INITIALIZATION_FAILED、ZINK failed to choose pdev），XFCE 进程
 * 不退出、被 GL 反复重试拖住，旧看门狗只认「15 秒内退出」从不降档。
 * 所以探针必须在起 XFCE 之前跑，看门狗也要认 GL 失败日志。
 */
public final class GraphicsProbe {
    private GraphicsProbe() {}

    /** 单档探针结论。 */
    public static final class Result {
        public final GraphicsTier.Tier tier;
        public final boolean ok;
        public final String reason; // 中文
        public Result(GraphicsTier.Tier tier, boolean ok, String reason) {
            this.tier = tier; this.ok = ok; this.reason = reason;
        }
    }

    /**
     * guest 内探针命令（经 proot 以该档 env 注入后 /bin/bash -lc 执行）。
     * turnip/llvmpipe 查 Vulkan 枚举（vulkan-tools 在全清单内）；
     * virgl 查 GL 渲染器（需 X 已起，DISPLAY 由 proot env 注入）。
     * 统一超时防挂死；输出带标记行供宿主判定，不靠退出码猜。
     */
    public static String probeScript(GraphicsTier.Tier t) {
        switch (t) {
            case TURNIP:
                return "out=$(timeout 20 vulkaninfo --summary 2>&1); "
                    + "echo \"$out\" | head -40; "
                    + "if echo \"$out\" | grep -q 'deviceName' "
                    + "&& ! echo \"$out\" | grep -q 'VK_ERROR'; "
                    + "then echo LINUXDESK_PROBE_OK; else echo LINUXDESK_PROBE_FAIL; fi";
            case VIRGL:
                return "if [ ! -S /tmp/.virgl_test ]; then echo 'virgl socket 不存在'; "
                    + "echo LINUXDESK_PROBE_FAIL; exit 0; fi; "
                    + "out=$(timeout 15 glxinfo -B 2>&1); "
                    + "echo \"$out\" | head -20; "
                    + "if echo \"$out\" | grep -qi 'virgl\\|virtio' "
                    + "&& ! echo \"$out\" | grep -qi 'failed to load driver'; "
                    + "then echo LINUXDESK_PROBE_OK; else echo LINUXDESK_PROBE_FAIL; fi";
            default:
                // llvmpipe 是终点档：探针只记录 Vulkan 软件设备在不在，不通也照用 GL 软件渲染
                return "out=$(timeout 20 vulkaninfo --summary 2>&1); "
                    + "echo \"$out\" | head -40; "
                    + "if echo \"$out\" | grep -q 'deviceName'; "
                    + "then echo LINUXDESK_PROBE_OK; else echo LINUXDESK_PROBE_FAIL; fi";
        }
    }

    /** 宿主判定探针输出：标记行说了算，附中文原因。llvmpipe 不通也放行（终点档）。 */
    public static Result parse(GraphicsTier.Tier t, String output) {
        String out = output == null ? "" : output;
        boolean marked = out.contains("LINUXDESK_PROBE_OK");
        if (marked) return new Result(t, true, GraphicsTier.id(t) + " 探针通过");
        if (t == GraphicsTier.Tier.LLVPIPE)
            return new Result(t, true, "llvmpipe 软件渲染兜底（Vulkan 软件设备未枚举到，GL 软件渲染照用）");
        String why;
        if (out.contains("VK_ERROR_INITIALIZATION_FAILED"))
            why = "Vulkan 初始化失败（VK_ERROR_INITIALIZATION_FAILED）";
        else if (out.contains("failed to choose pdev"))
            why = "ZINK 选不到物理设备（failed to choose pdev）";
        else if (out.contains("virgl socket 不存在"))
            why = "virgl 服务 socket 不存在";
        else if (out.contains("failed to load driver"))
            why = "GL 驱动加载失败（failed to load driver）";
        else if (out.trim().isEmpty())
            why = "探针无输出（超时或命令不存在）";
        else
            why = "探针未通过";
        return new Result(t, false, GraphicsTier.id(t) + " 不通：" + why);
    }

    /**
     * 降档链决策：从 start 档往下，第一档探针通过即选它；
     * 没探过的档返回 null 表示「先去探这一档」；llvmpipe 永远可选（终点）。
     */
    public static GraphicsTier.Tier decide(GraphicsTier.Tier start, Map<GraphicsTier.Tier, Boolean> probed) {
        GraphicsTier.Tier t = start;
        while (t != null) {
            if (t == GraphicsTier.Tier.LLVPIPE) return t;
            Boolean ok = probed.get(t);
            if (ok == null) return null;
            if (ok) return t;
            t = GraphicsTier.nextTier(t);
        }
        return GraphicsTier.Tier.LLVPIPE;
    }

    /** 下一档待探：decide 返回 null 时，从 start 往下第一档未探的。 */
    public static GraphicsTier.Tier nextToProbe(GraphicsTier.Tier start, Map<GraphicsTier.Tier, Boolean> probed) {
        GraphicsTier.Tier t = start;
        while (t != null && t != GraphicsTier.Tier.LLVPIPE) {
            if (!probed.containsKey(t)) return t;
            if (Boolean.TRUE.equals(probed.get(t))) return null;
            t = GraphicsTier.nextTier(t);
        }
        return null;
    }

    /** guest 桌面日志是否显示 GL 失败重试（进程活着但桌面起不来）。 */
    public static boolean logShowsGlFailure(String logTail) {
        if (logTail == null) return false;
        int hits = 0;
        if (logTail.contains("VK_ERROR_INITIALIZATION_FAILED")) hits++;
        if (logTail.contains("failed to choose pdev")) hits++;
        if (logTail.contains("failed to load driver: zink")) hits++;
        if (logTail.contains("failed to create drisw screen")) hits++;
        return hits >= 2;
    }

    // ---- 落盘记忆：gpu-probe.txt，一行一档 + chosen + 时间 ----
    public static String serialize(Map<GraphicsTier.Tier, Boolean> probed,
                                   GraphicsTier.Tier chosen, long epochMs) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Linux桌面 图形探针记忆（app 自动生成，设置页改档位会清掉重探）\n");
        for (GraphicsTier.Tier t : GraphicsTier.Tier.values()) {
            Boolean ok = probed.get(t);
            if (ok != null) sb.append(GraphicsTier.id(t)).append('=').append(ok ? "ok" : "fail").append('\n');
        }
        if (chosen != null) sb.append("chosen=").append(GraphicsTier.id(chosen)).append('\n');
        sb.append("time=").append(epochMs).append('\n');
        return sb.toString();
    }

    public static final class Memory {
        public final Map<GraphicsTier.Tier, Boolean> probed = new EnumMap<>(GraphicsTier.Tier.class);
        public GraphicsTier.Tier chosen;
        public long timeMs;
        public boolean isEmpty() { return probed.isEmpty() && chosen == null; }
        /** 诊断区一行中文。 */
        public String chineseLine() {
            if (isEmpty()) return "图形探针：还没探过（进桌面时自动探）";
            StringBuilder sb = new StringBuilder("图形探针：");
            boolean first = true;
            for (GraphicsTier.Tier t : GraphicsTier.Tier.values()) {
                Boolean ok = probed.get(t);
                if (ok == null) continue;
                if (!first) sb.append("，");
                sb.append(GraphicsTier.id(t)).append(ok ? " 通" : " 不通");
                first = false;
            }
            if (chosen != null) sb.append("；本机默认 ").append(GraphicsTier.id(chosen));
            return sb.toString();
        }
    }

    public static Memory parseMemory(String text) {
        Memory m = new Memory();
        if (text == null) return m;
        for (String line : text.split("\n")) {
            line = line.trim();
            int eq = line.indexOf('=');
            if (eq <= 0 || line.startsWith("#")) continue;
            String k = line.substring(0, eq).trim(), v = line.substring(eq + 1).trim();
            GraphicsTier.Tier t = GraphicsTier.fromId(k);
            if (t != null) m.probed.put(t, "ok".equals(v));
            else if ("chosen".equals(k)) m.chosen = GraphicsTier.fromId(v);
            else if ("time".equals(k)) {
                try { m.timeMs = Long.parseLong(v); } catch (NumberFormatException ignored) {}
            }
        }
        return m;
    }
}
