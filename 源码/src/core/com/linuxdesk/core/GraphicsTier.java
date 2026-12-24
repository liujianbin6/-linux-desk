package com.linuxdesk.core;

import java.util.*;

/**
 * 图形三档：turnip+zink（Adreno 直达 KGSL）/ virgl（socket 转发全 GPU）/ llvmpipe（软件兜底）。
 * 启动自检自动选，设置手动切；档位同时写入 guest 两份同内容配置：
 * /etc/linuxdesk/graphics.env（app 桌面脚本 source）与
 * /etc/linuxdesk/graphics.conf（rootfs /usr/local/bin/start-desktop 读 GRAPHICS=），
 * proot 环境注入同一套变量。档位 env 配方与 rootfs start-desktop 实查一致
 * （Debian stock mesa：virgl 驱动名 virtio_gpu 非 virpipe、llvmpipe DRI 名 swrast、
 * freedreno ICD 文件名 freedreno_icd.json 无 .aarch64 后缀）。
 */
public final class GraphicsTier {
    private GraphicsTier() {}
    public enum Tier { TURNIP, VIRGL, LLVPIPE }

    public static String id(Tier t) {
        switch (t) {
            case TURNIP: return "turnip";
            case VIRGL: return "virgl";
            default: return "llvmpipe";
        }
    }
    public static Tier fromId(String s) {
        if (s == null) return null;
        for (Tier t : Tier.values()) if (id(t).equalsIgnoreCase(s.trim())) return t;
        return null;
    }
    /** 桌面起不来自动降档顺序：turnip→virgl→llvmpipe，llvmpipe 为终点返回 null。 */
    public static Tier nextTier(Tier t) {
        switch (t) {
            case TURNIP: return Tier.VIRGL;
            case VIRGL: return Tier.LLVPIPE;
            default: return null;
        }
    }
    public static String chineseName(Tier t) {
        switch (t) {
            case TURNIP: return "turnip 硬件加速（高通 Adreno 直达）";
            case VIRGL: return "virgl 硬件加速（通用转发）";
            default: return "llvmpipe 软件渲染（最稳，费电）";
        }
    }

    /**
     * 自动选档：手动指定优先；探测到 /dev/kgsl-3d0 且 Vulkan>=1.1 选 turnip；
     * 有 Vulkan 或 GLES3 选 virgl；否则 llvmpipe。
     * @param kgslExists /dev/kgsl-3d0 是否存在
     * @param vulkanVersion Vulkan 版本号打包值（major<<22|minor<<12），0=无
     * @param glesMajor OpenGL ES 主版本，0=未知
     * @param manualOverride 设置里的手动档位 id，"auto"/null 表示自动
     */
    public static Tier select(boolean kgslExists, int vulkanVersion, int glesMajor, String manualOverride) {
        Tier manual = fromId(manualOverride);
        if (manual != null) return manual;
        int vkMajor = (vulkanVersion >> 22) & 0x7F, vkMinor = (vulkanVersion >> 12) & 0x3FF;
        if (kgslExists && (vkMajor > 1 || (vkMajor == 1 && vkMinor >= 1))) return Tier.TURNIP;
        if (vulkanVersion != 0 || glesMajor >= 3) return Tier.VIRGL;
        return Tier.LLVPIPE;
    }
    public static String vulkanVersionText(int v) {
        if (v == 0) return "无";
        return ((v >> 22) & 0x7F) + "." + ((v >> 12) & 0x3FF) + "." + (v & 0xFFF);
    }

    /** 每档注入 guest 的环境变量。virglSocket 为 guest 内可见的 socket 路径。 */
    public static Map<String, String> env(Tier t, String virglSocket) {
        Map<String, String> m = new LinkedHashMap<>();
        switch (t) {
            case TURNIP:
                m.put("GALLIUM_DRIVER", "zink");
                m.put("MESA_LOADER_DRIVER_OVERRIDE", "zink");
                m.put("VK_ICD_FILENAMES", "/usr/share/vulkan/icd.d/freedreno_icd.json");
                m.put("MESA_VK_WSI_DEBUG", "sw");
                m.put("ZINK_DESCRIPTORS", "lazy");
                break;
            case VIRGL:
                m.put("GALLIUM_DRIVER", "virtio_gpu");
                m.put("MESA_LOADER_DRIVER_OVERRIDE", "virtio_gpu");
                m.put("VIRGL_SOCKET_PATH", virglSocket == null ? "/tmp/.virgl_test" : virglSocket);
                m.put("LIBGL_DRI3_DISABLE", "1");
                break;
            default:
                m.put("LIBGL_ALWAYS_SOFTWARE", "1");
                m.put("GALLIUM_DRIVER", "swrast");
                m.put("MESA_LOADER_DRIVER_OVERRIDE", "swrast");
                m.put("VK_ICD_FILENAMES", "/usr/share/vulkan/icd.d/lvp_icd.json");
                m.put("LIBGL_DRI3_DISABLE", "1");
        }
        return m;
    }

    /** 写入 guest 的配置文件内容（shell 可 source；graphics.env 与 graphics.conf 同一份）。
     *  GRAPHICS= 供 rootfs start-desktop 读，export 行供 app 桌面脚本与终端用。 */
    public static String guestConfigFile(Tier t, String virglSocket) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Linux桌面 图形档位（app 自动生成，勿手改；改档位请到 app 设置页）\n");
        sb.append("GRAPHICS=").append(id(t)).append('\n');
        sb.append("LINUXDESK_GPU_TIER=").append(id(t)).append('\n');
        for (Map.Entry<String, String> e : env(t, virglSocket).entrySet())
            sb.append("export ").append(e.getKey()).append('=').append(e.getValue()).append('\n');
        return sb.toString();
    }
}
