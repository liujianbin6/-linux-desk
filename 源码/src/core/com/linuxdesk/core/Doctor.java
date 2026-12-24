package com.linuxdesk.core;

import java.util.*;

/** 兼容探针与 doctor 诊断页：汇总各项检查，中文报告 + 修复建议。 */
public final class Doctor {
    private Doctor() {}
    public enum Level { OK, WARN, FAIL }
    public static final class Check {
        public final String name; public final Level level; public final String detail, fix;
        public Check(String name, Level level, String detail, String fix) {
            this.name = name; this.level = level; this.detail = detail; this.fix = fix;
        }
        public String line() {
            String mark = level == Level.OK ? "✓" : level == Level.WARN ? "!" : "✗";
            String s = mark + " " + name + "：" + detail;
            if (level != Level.OK && fix != null && !fix.isEmpty()) s += "\n    怎么办：" + fix;
            return s;
        }
    }

    public static final class Inputs {
        public String abi = "", model = "";
        public int sdkInt, cpuCount, vulkanVersion, aliveChildren = -1, attemptedChildren = 0;
        public long memTotalKb, freeBytes;
        public boolean kgsl, prootPresent, loriePresent, pulsePresent, virglPresent;
        public boolean rootfsReady, sdcardGranted, batteryWhitelisted, audioRunning;
        public GraphicsTier.Tier tier = GraphicsTier.Tier.LLVPIPE;
        public String rootfsVersion = "", latestVersion = "";
    }

    public static List<Check> run(Inputs in) {
        List<Check> out = new ArrayList<>();
        out.add(new Check("处理器架构", DeviceProbe.isArm64(in.abi) ? Level.OK : Level.FAIL,
            in.abi, "本 app 只支持 arm64 手机"));
        out.add(new Check("内存", in.memTotalKb >= 4L * 1024 * 1024 ? Level.OK : Level.WARN,
            DownloadPlan.Progress.humanBytes(Math.max(0, in.memTotalKb) * 1024),
            "内存小于 4GB 时桌面会卡，建议关掉其他 app"));
        out.add(new Check("可用存储", in.freeBytes >= 4L << 30 ? Level.OK : Level.WARN,
            DownloadPlan.Progress.humanBytes(in.freeBytes), "建议至少留 4GB 给系统和软件"));
        DeviceProbe.PhantomVerdict pv = DeviceProbe.phantomVerdict(in.aliveChildren, in.attemptedChildren);
        out.add(new Check("子进程限制（phantom）",
            pv == DeviceProbe.PhantomVerdict.OK ? Level.OK
                : pv == DeviceProbe.PhantomVerdict.LIMITED ? Level.FAIL : Level.WARN,
            DeviceProbe.phantomChinese(pv, Math.max(0, in.aliveChildren)),
            "按首启引导在开发者选项里关掉子进程限制"));
        out.add(new Check("电池白名单", in.batteryWhitelisted ? Level.OK : Level.WARN,
            in.batteryWhitelisted ? "已设为不限制" : "未设置，桌面可能被系统杀掉",
            "到设置页点「电池白名单」按提示操作"));
        out.add(new Check("图形加速", in.tier == GraphicsTier.Tier.LLVPIPE ? Level.WARN : Level.OK,
            GraphicsTier.chineseName(in.tier) + "（Vulkan " + GraphicsTier.vulkanVersionText(in.vulkanVersion)
                + "，KGSL " + (in.kgsl ? "有" : "无") + "）",
            "软件渲染也能用桌面，浏览器/3D 会慢；可在设置页手动切档"));
        out.add(new Check("proot 组件", in.prootPresent ? Level.OK : Level.FAIL,
            in.prootPresent ? "已就位" : "未就位", "等原生组件包集成后重装 app"));
        out.add(new Check("X server 组件", in.loriePresent ? Level.OK : Level.WARN,
            in.loriePresent ? "已就位" : "未就位（桌面模式暂不可用，终端可用）",
            "等原生组件包集成后重装 app"));
        out.add(new Check("音频组件", in.pulsePresent ? (in.audioRunning ? Level.OK : Level.WARN) : Level.WARN,
            in.pulsePresent ? (in.audioRunning ? "运行中" : "已就位但未运行") : "未就位（无声）",
            "打开桌面或终端会自动拉起音频"));
        out.add(new Check("系统文件（rootfs）", in.rootfsReady ? Level.OK : Level.FAIL,
            in.rootfsReady ? "已安装，版本 " + in.rootfsVersion : "未安装",
            "回首页点「开始安装」走首启引导"));
        out.add(new Check("手机文件访问", in.sdcardGranted ? Level.OK : Level.WARN,
            in.sdcardGranted ? "已授权，Linux 里 /android 就是手机存储" : "未授权",
            "到设置页点「文件访问授权」"));
        if (UpdatePolicy.hasUpdate(in.rootfsVersion, in.latestVersion))
            out.add(new Check("系统更新", Level.WARN,
                "有新版 " + in.latestVersion + "（当前 " + in.rootfsVersion + "）",
                "到容器管理页点「检查更新」"));
        return out;
    }
    public static String report(List<Check> checks) {
        StringBuilder sb = new StringBuilder("诊断报告\n");
        int ok = 0, warn = 0, fail = 0;
        for (Check c : checks) {
            sb.append(c.line()).append('\n');
            if (c.level == Level.OK) ok++; else if (c.level == Level.WARN) warn++; else fail++;
        }
        sb.append("汇总：正常 ").append(ok).append(" 项、提醒 ").append(warn)
          .append(" 项、问题 ").append(fail).append(" 项");
        return sb.toString();
    }
}
