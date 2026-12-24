package com.linuxdesk.core;

import java.util.*;

/** 设备自检与兼容探针的纯逻辑：解析 /proc、判定 phantom 上限、生成中文报告。 */
public final class DeviceProbe {
    private DeviceProbe() {}

    public static long parseMemTotalKb(String meminfo) {
        if (meminfo == null) return -1;
        for (String line : meminfo.split("\n"))
            if (line.startsWith("MemTotal:")) {
                String num = line.replaceAll("[^0-9]", "");
                try { return Long.parseLong(num); } catch (Exception e) { return -1; }
            }
        return -1;
    }
    public static int countCpus(String cpuinfo) {
        if (cpuinfo == null) return 0;
        int n = 0;
        for (String line : cpuinfo.split("\n")) if (line.startsWith("processor")) n++;
        return n;
    }
    public static boolean isArm64(String abi) {
        return abi != null && (abi.equals("arm64-v8a") || abi.equals("aarch64"));
    }

    /**
     * phantom 子进程限制判定：首启实测能同时存活的子进程数。
     * Android 默认上限 32；桌面需要远超 32。>=64 视为已解除，32 左右视为被限制。
     */
    public enum PhantomVerdict { OK, LIMITED, UNKNOWN }
    public static PhantomVerdict phantomVerdict(int aliveChildren, int attempted) {
        if (attempted <= 0 || aliveChildren < 0) return PhantomVerdict.UNKNOWN;
        if (aliveChildren >= 64) return PhantomVerdict.OK;
        if (aliveChildren <= 40) return PhantomVerdict.LIMITED;
        return PhantomVerdict.UNKNOWN;
    }
    public static String phantomChinese(PhantomVerdict v, int alive) {
        switch (v) {
            case OK: return "进程限制已解除（实测可同时运行 " + alive + " 个子进程），桌面可以放心用。";
            case LIMITED: return "检测到系统子进程上限约 " + alive + " 个（Android 默认限制），"
                + "开桌面会闪退。请按下面步骤在开发者选项里关掉这个限制，再回来点「重新检测」。";
            default: return "没测准（实测 " + alive + " 个）。可以先继续，桌面闪退时再回来按引导操作。";
        }
    }

    /** phantom 引导步骤（说人话，一步一步），按 Android 版本给不同路径。 */
    public static List<String> phantomGuideSteps(int sdkInt) {
        List<String> s = new ArrayList<>();
        if (sdkInt >= 34) { // Android 14+
            s.add("第 1 步：打开手机「设置」→「关于手机」，连续点「版本号」7 次，直到提示已开启开发者模式。");
            s.add("第 2 步：回到「设置」→「系统和更新」→「开发者选项」（荣耀手机在「系统和更新」里）。");
            s.add("第 3 步：在开发者选项里找到「停用子进程限制」或「Disable child process restrictions」，把它打开。");
            s.add("第 4 步：找不到这一项时，在开发者选项顶部搜索框里搜「子进程」。");
            s.add("第 5 步：回来点下面「重新检测」，显示已解除就可以继续。");
        } else if (sdkInt >= 31) { // Android 12-13：ADB 路径
            s.add("你的 Android 版本没有开发者选项开关，需要用电脑执行三条命令（只做一次）：");
            s.add("第 1 步：电脑装好 adb，手机开 USB 调试并连上电脑。");
            s.add("第 2 步：依次执行：adb shell settings put global settings_enable_monitor_phantom_procs false");
            s.add("第 3 步：adb shell device_config put activity_manager max_phantom_processes 2147483647");
            s.add("第 4 步：adb shell settings put global phantom_process_limit 2147483647");
            s.add("第 5 步：回来点「重新检测」。没有电脑也可以用无线调试自连，方法见帮助页。");
        } else {
            s.add("你的 Android 版本没有这个限制，可以直接继续。");
        }
        s.add("另外建议：点下面「电池白名单」把本 app 设为不限制后台活动，防止桌面被系统杀掉。");
        return s;
    }

    /** 设备自检中文报告行。 */
    public static List<String> selfCheckReport(String abi, int cpuCount, long memTotalKb,
                                               long freeBytes, int vulkanVersion, boolean kgsl,
                                               int sdkInt, String model) {
        List<String> r = new ArrayList<>();
        r.add("手机型号：" + (model == null || model.isEmpty() ? "未知" : model));
        r.add("系统版本：Android（API " + sdkInt + "）");
        r.add("处理器架构：" + abi + (isArm64(abi) ? "（符合要求）" : "（警告：本 app 只支持 arm64）"));
        r.add("CPU 核心：" + cpuCount + " 核");
        r.add("内存：" + (memTotalKb > 0 ? DownloadPlan.Progress.humanBytes(memTotalKb * 1024) : "未知"));
        r.add("可用存储：" + DownloadPlan.Progress.humanBytes(freeBytes)
            + (freeBytes >= 4L << 30 ? "（够用）" : "（警告：建议至少留 4GB）"));
        r.add("显卡 Vulkan：" + GraphicsTier.vulkanVersionText(vulkanVersion));
        r.add("高通显卡直达（KGSL）：" + (kgsl ? "有，可用 turnip 硬件加速" : "无，走 virgl/软件渲染"));
        return r;
    }
    public static boolean storageEnough(long freeBytes, long rootfsDownloadBytes) {
        // 下载包 + 解包约 3.5 倍 + 预留 1GB
        long need = (rootfsDownloadBytes > 0 ? rootfsDownloadBytes * 9 / 2 : 3L << 30) + (1L << 30);
        return freeBytes >= need;
    }
}
