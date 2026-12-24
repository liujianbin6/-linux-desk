package com.linuxdesk.core;

import java.nio.charset.StandardCharsets;

/**
 * 内置 Mozilla CA 证书束（v1.6 双保险之一）：
 * v1.5 真机四条镜像 https 全部 certificate verify failed——guest 内
 * ca-certificates 配置生成的 /etc/ssl/certs/ca-certificates.crt 不可用
 * （只有注释头、零证书时文件也非空，旧门禁只查非空被骗过）。
 * 修法：随 APK 内置 curl.se 的 Mozilla CA 束，组装阶段由宿主直接种进
 * guest 并按证书计数验门禁，不依赖 guest 内 update-ca-certificates 成功。
 * 来源：https://curl.se/ca/cacert.pem（Mozilla certdata 提取，2026-12-03 版）
 * sha256（2026-12-24 构建机下载实测）：e356a5219f234da64b8589947e3a6f1ed9fc0906358c8d354d804bf3c0ff2f12
 * 113 张根证书，189475 字节。
 */
public final class CaBundle {
    private CaBundle() {}

    public static final String ASSET_NAME = "cacert.pem";
    public static final String SOURCE_URL = "https://curl.se/ca/cacert.pem";
    public static final String EXPECTED_SHA256 =
        "e356a5219f234da64b8589947e3a6f1ed9fc0906358c8d354d804bf3c0ff2f12";
    public static final int EXPECTED_CERTS = 113;
    /** 门禁下限：真实 Mozilla 束 100+ 张；只有注释头的坏束是 0 张。 */
    public static final int MIN_CERTS = 50;
    public static final String GUEST_BUNDLE_PATH = "etc/ssl/certs/ca-certificates.crt";
    /** 本地证书副本：ca-certificates 重跑 update-ca-certificates 时会把本地证书并入束，防覆盖坏。 */
    public static final String GUEST_LOCAL_CERT_PATH =
        "usr/local/share/ca-certificates/linuxdesk-mozilla.crt";

    /** 数 PEM 束里的证书张数（注释头不算）。 */
    public static int countCerts(byte[] pem) {
        if (pem == null) return 0;
        String text = new String(pem, StandardCharsets.US_ASCII);
        int n = 0, idx = 0;
        while ((idx = text.indexOf("-----BEGIN CERTIFICATE-----", idx)) >= 0) {
            n++;
            idx += 27;
        }
        return n;
    }

    /** 束是否可用：张数达门禁下限才算（非空不算数，v1.5 教训）。 */
    public static boolean isUsable(byte[] pem) {
        return countCerts(pem) >= MIN_CERTS;
    }

    /**
     * guest 内 CA 门禁脚本：数证书张数 + openssl 解析束首证书 + 哈希链接重建。
     * 张数不足退出 1。s_client 验链只作日志诊断不设门禁（网络/DNS 失败
     * 不许挡住 http 兜底源）。
     */
    /**
     * 数证书张数的 shell 片段（变量名 ca_n）。
     * 禁止 `grep -c ... || echo 0`：零匹配时 grep -c 已打印 0 且退出 1，
     * 再 echo 一个 0 会让变量变成两行，-lt 比较报错后条件为假、门禁被绕过
     * （构建机模拟实测抓到）。
     */
    public static String countCommand() {
        return "ca_n=$(grep -c 'BEGIN CERTIFICATE' /etc/ssl/certs/ca-certificates.crt 2>/dev/null)\n"
            + "case \"$ca_n\" in ''|*[!0-9]*) ca_n=0;; esac\n";
    }

    /**
     * 哈希链接重建：openssl rehash 不拆多证书束文件（模拟实测 0 个链接），
     * 先用 shell 内置逐行读把束拆成单证书文件再 rehash。幂等：先清旧拆分文件。
     * 禁止 awk：v1.6 真机最小系统 /usr/bin/awk 不存在，guest 脚本只许用
     * bash 内置 + coreutils/grep/openssl 等闭包内工具。
     */
    public static String hashLinkCommand() {
        return "rm -f /etc/ssl/certs/linuxdesk-ca-*.pem\n"
            + "ca_i=0; ca_out=''\n"
            + "while IFS= read -r ca_line || [ -n \"$ca_line\" ]; do\n"
            + "  case \"$ca_line\" in *'BEGIN CERTIFICATE'*) "
            + "ca_i=$((ca_i+1)); ca_out=\"/etc/ssl/certs/linuxdesk-ca-$ca_i.pem\"; "
            + ": > \"$ca_out\";; esac\n"
            + "  if [ \"$ca_i\" -gt 0 ]; then printf '%s\\n' \"$ca_line\" >> \"$ca_out\"; fi\n"
            + "done < /etc/ssl/certs/ca-certificates.crt\n"
            + "openssl rehash /etc/ssl/certs >/dev/null 2>&1 || c_rehash /etc/ssl/certs >/dev/null 2>&1 || true\n";
    }

    public static String guestCheckCommand() {
        return countCommand()
            + "echo \"CA 证书束: $ca_n 张根证书\"\n"
            + "if [ \"$ca_n\" -lt " + MIN_CERTS + " ]; then\n"
            + "  echo 'CA 证书束不可用（证书张数不足），https 验签会失败'\n"
            + "  exit 1\n"
            + "fi\n"
            + hashLinkCommand()
            + "echo \"CA 哈希链接: $(ls /etc/ssl/certs/*.0 2>/dev/null | wc -l) 个\"\n"
            + "echo ca-bundle-ok\n";
    }
}
