package com.kaoyan.ragqa.service.security;

import com.kaoyan.ragqa.config.LlmSecurityProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * 出站地址校验（SSRF 防护）。
 *
 * 只做一件事：确认这个 baseUrl 解析出来的每一个 IP 都是公网地址。
 * 关键点：
 * 1. 先解析域名再校验 IP——只查字符串会漏掉「evil.com 指向 127.0.0.1」；
 * 2. 十进制/十六进制/IPv4-mapped IPv6 等变形先归一化，再判断；
 * 3. 每次调用前都校验一次，缓解 DNS rebinding；
 * 4. 重定向在 HTTP 客户端层直接拒绝，避免 302 把请求带进内网。
 */
@Component
public class BaseUrlGuard {

    private final boolean allowPrivateHosts;

    public BaseUrlGuard(LlmSecurityProperties properties) {
        this.allowPrivateHosts = properties.allowPrivateHosts();
    }

    public URI validate(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw badRequest("模型接口地址不能为空");
        }
        URI uri;
        try {
            uri = URI.create(baseUrl.trim());
        }
        catch (IllegalArgumentException e) {
            throw badRequest("模型接口地址格式不正确");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw badRequest("模型接口地址只支持 http/https");
        }
        if (uri.getUserInfo() != null) {
            throw badRequest("模型接口地址不能包含用户名或密码");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw badRequest("模型接口地址不能包含查询参数或锚点");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw badRequest("模型接口地址缺少主机名");
        }
        if (allowPrivateHosts) {
            return uri;
        }
        for (InetAddress address : resolve(host)) {
            if (isBlocked(address)) {
                throw badRequest("模型接口地址指向内网或保留地址，已被拒绝: " + address.getHostAddress());
            }
        }
        return uri;
    }

    private static InetAddress[] resolve(String host) {
        String normalized = normalizeHost(host);
        try {
            return InetAddress.getAllByName(normalized);
        }
        catch (UnknownHostException e) {
            throw badRequest("模型接口地址的域名无法解析: " + host);
        }
    }

    /**
     * 把整数、十六进制、方括号 IPv6 统一成 InetAddress 能识别的形式。
     * 攻击者常用 http://2130706433/ 这种写法绕过字符串匹配。
     */
    private static String normalizeHost(String host) {
        String value = host.trim();
        if (value.startsWith("[") && value.endsWith("]")) {
            return value.substring(1, value.length() - 1);
        }
        if (value.matches("\\d+")) {
            try {
                long numeric = Long.parseLong(value);
                if (numeric >= 0 && numeric <= 0xFFFFFFFFL) {
                    return "%d.%d.%d.%d".formatted(
                            (numeric >>> 24) & 0xFF,
                            (numeric >>> 16) & 0xFF,
                            (numeric >>> 8) & 0xFF,
                            numeric & 0xFF);
                }
            }
            catch (NumberFormatException ignored) {
                // 太长，按域名交给 DNS 解析
            }
        }
        if (value.matches("(?i)0x[0-9a-f]+")) {
            try {
                long numeric = Long.parseLong(value.substring(2), 16);
                if (numeric >= 0 && numeric <= 0xFFFFFFFFL) {
                    return "%d.%d.%d.%d".formatted(
                            (numeric >>> 24) & 0xFF,
                            (numeric >>> 16) & 0xFF,
                            (numeric >>> 8) & 0xFF,
                            numeric & 0xFF);
                }
            }
            catch (NumberFormatException ignored) {
                // 同上
            }
        }
        return value;
    }

    private static boolean isBlocked(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address && bytes.length == 4) {
            int first = bytes[0] & 0xFF;
            int second = bytes[1] & 0xFF;
            int third = bytes[2] & 0xFF;
            // 0.0.0.0/8
            if (first == 0) {
                return true;
            }
            // 100.64.0.0/10 运营商级 NAT
            if (first == 100 && second >= 64 && second <= 127) {
                return true;
            }
            // 198.18.0.0/15 基准测试
            if (first == 198 && (second == 18 || second == 19)) {
                return true;
            }
            // 224.0.0.0/4 组播 + 240.0.0.0/4 保留
            if (first >= 224) {
                return true;
            }
            // 192.0.0.0/24、192.0.2.0/24、198.51.100.0/24、203.0.113.0/24 文档/保留
            if (first == 192 && second == 0 && (third == 0 || third == 2)) {
                return true;
            }
            if (first == 198 && second == 51 && third == 100) {
                return true;
            }
            if (first == 203 && second == 0 && third == 113) {
                return true;
            }
            return false;
        }
        if (address instanceof Inet6Address && bytes.length == 16) {
            // fc00::/7 唯一本地地址
            if ((bytes[0] & 0xFE) == 0xFC) {
                return true;
            }
            // ::ffff:a.b.c.d 形式的 IPv4-mapped，按 IPv4 规则再判一次
            if (isIpv4Mapped(bytes)) {
                byte[] v4 = new byte[]{bytes[12], bytes[13], bytes[14], bytes[15]};
                try {
                    return isBlocked(InetAddress.getByAddress(v4));
                }
                catch (UnknownHostException e) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isIpv4Mapped(byte[] bytes) {
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return (bytes[10] & 0xFF) == 0xFF && (bytes[11] & 0xFF) == 0xFF;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
