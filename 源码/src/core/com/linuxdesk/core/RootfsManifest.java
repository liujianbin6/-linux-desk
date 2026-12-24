package com.linuxdesk.core;

import java.util.*;

/**
 * rootfs 包清单解析（手动导入备选路径的包信息格式；首启默认走清华镜像组装，不再托管下载）。
 * 清单 JSON 形如：
 * {"name":"debian13-xfce","version":"1.0.0","file":"rootfs.tar.xz","size":524288000,
 *  "sha256":"<64位十六进制>","urls":["https://...","https://..."],
 *  "components":[{"name":"proot","version":"5.3.0","sha256":"..."}]}
 * 解析器可远程改道：清单地址本身可由设置覆盖，清单内 urls 决定竞速线路。
 */
public final class RootfsManifest {
    public String name = "debian", version = "0", file = "rootfs.tar.xz", sha256 = "";
    public long size = -1;
    public List<String> urls = new ArrayList<>();
    public List<String[]> components = new ArrayList<>(); // {name, version, sha256}

    public static RootfsManifest parse(String json) {
        Map<String, Object> m = Json.parseObject(json);
        RootfsManifest r = new RootfsManifest();
        r.name = Json.str(m, "name", r.name);
        r.version = Json.str(m, "version", r.version);
        r.file = Json.str(m, "file", r.file);
        r.sha256 = Json.str(m, "sha256", "");
        r.size = Json.lng(m, "size", -1);
        for (Object u : Json.arr(m, "urls")) if (u instanceof String) r.urls.add((String) u);
        String direct = Json.str(m, "url", "");
        if (!direct.isEmpty() && !r.urls.contains(direct)) r.urls.add(direct);
        for (Object c : Json.arr(m, "components")) {
            if (c instanceof Map) {
                @SuppressWarnings("unchecked") Map<String, Object> cm = (Map<String, Object>) c;
                r.components.add(new String[]{Json.str(cm, "name", ""), Json.str(cm, "version", ""), Json.str(cm, "sha256", "")});
            }
        }
        return r;
    }

    /** 清单是否可用于下载：必须有线路、文件名、合法 sha256（必验，不验不下）。 */
    public List<String> problems() {
        List<String> p = new ArrayList<>();
        if (urls.isEmpty()) p.add("清单里没有下载线路");
        if (file == null || file.isEmpty() || file.contains("/") || file.contains("..")) p.add("清单文件名不合法");
        if (sha256 == null || !sha256.matches("[0-9a-fA-F]{64}")) p.add("清单缺少合法的 sha256，不能校验就不下载");
        if (size <= 0) p.add("清单缺少文件大小");
        return p;
    }
    public boolean usable() { return problems().isEmpty(); }

    public List<DownloadPlan.Mirror> mirrors() {
        String direct = urls.isEmpty() ? "" : urls.get(urls.size() - 1);
        return DownloadPlan.merge(urls, direct);
    }

    /** 内置兜底清单：rootfs 包本体已定版（文件名/大小/sha256 为实测值），
     *  但托管未定、urls 为空，故 usable()=false 不假装能自动下载；
     *  首启自动下载需把 rootfs 包与 manifest.json 托管到公开仓库后改
     *  SetupController.MANIFEST_URLS 一处。当前走手动导入 rootfs 包文件本体。 */
    public static RootfsManifest builtinPlaceholder() {
        RootfsManifest r = new RootfsManifest();
        r.name = "debian13-xfce"; r.version = "1.0.0";
        r.file = "linuxdesk-debian13-arm64.tar.zst";
        r.sha256 = "4974e7b4f30876242decdfebdddada399f4ab4717cd5f1d22b4e45aa186f0eda";
        r.size = 635676670L;
        return r;
    }
}
