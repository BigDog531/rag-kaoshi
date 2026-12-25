package com.kaoyan.ragqa.web;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

/**
 * 可信代理的 IP / CIDR 匹配器。
 *
 * <p>只解析 IP 字面量（IPv4 / IPv6），不做 DNS 查询；非法配置在启动时直接抛错，
 * 避免运行期把攻击者伪造的 X-Forwarded-For 当成真实客户端地址。</p>
 */
final class IpCidr {

    private final byte[] network;
    private final int prefixBits;

    private IpCidr(byte[] network, int prefixBits) {
        this.network = network;
        this.prefixBits = prefixBits;
    }

    static List<IpCidr> parseList(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<IpCidr> result = new ArrayList<>();
        for (String entry : raw) {
            String text = entry == null ? "" : entry.trim();
            if (!text.isEmpty()) {
                result.add(parse(text));
            }
        }
        return List.copyOf(result);
    }

    static IpCidr parse(String text) {
        String trimmed = text == null ? "" : text.trim();
        String[] parts = trimmed.split("/", -1);
        if (parts.length > 2) {
            throw new IllegalArgumentException("非法的可信代理地址（CIDR 格式错误）: " + text);
        }
        byte[] address;
        try {
            address = parseLiteral(parts[0], text);
        }
        catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("非法的可信代理地址: " + text);
        }
        int maxBits = address.length * 8;
        int bits = maxBits;
        if (parts.length == 2) {
            try {
                bits = Integer.parseInt(parts[1].trim());
            }
            catch (NumberFormatException e) {
                throw new IllegalArgumentException("非法的可信代理地址（前缀长度不是数字）: " + text);
            }
        }
        if (bits < 0 || bits > maxBits) {
            throw new IllegalArgumentException("非法的可信代理地址（前缀长度越界）: " + text);
        }
        return new IpCidr(address, bits);
    }

    boolean matches(String ip) {
        if (ip == null || ip.isBlank()) {
            return false;
        }
        byte[] address;
        try {
            address = parseLiteral(ip, ip);
        }
        catch (IllegalArgumentException e) {
            return false;
        }
        if (address.length != network.length) {
            return false;
        }
        int fullBytes = prefixBits / 8;
        for (int i = 0; i < fullBytes; i++) {
            if (address[i] != network[i]) {
                return false;
            }
        }
        int remainingBits = prefixBits % 8;
        if (remainingBits == 0) {
            return true;
        }
        int mask = (0xFF << (8 - remainingBits)) & 0xFF;
        return (address[fullBytes] & mask) == (network[fullBytes] & mask);
    }

    /**
     * 只接受 IP 字面量：先做字符集校验挡住主机名（防止触发 DNS 查询），
     * 再交给 InetAddress 解析。IPv6 允许 [..] 包裹。
     */
    private static byte[] parseLiteral(String raw, String context) {
        String text = raw == null ? "" : raw.trim();
        if (text.startsWith("[") && text.endsWith("]")) {
            text = text.substring(1, text.length() - 1);
        }
        if (text.isEmpty() || !text.matches("[0-9a-fA-F:.]+")) {
            throw new IllegalArgumentException("非法的 IP 地址: " + context);
        }
        try {
            return InetAddress.getByName(text).getAddress();
        }
        catch (UnknownHostException e) {
            throw new IllegalArgumentException("非法的 IP 地址: " + context);
        }
    }
}
