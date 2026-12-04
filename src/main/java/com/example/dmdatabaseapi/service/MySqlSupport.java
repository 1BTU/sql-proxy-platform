package com.example.dmdatabaseapi.service;

import com.example.dmdatabaseapi.entity.ProxyConfig;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class MySqlSupport {
    private MySqlSupport() {}

    public static boolean isMySql(String type) {
        return "mysql".equalsIgnoreCase(type);
    }

    public static String sslMode(String type, String mode) {
        if (!isMySql(type)) return null;
        if (mode == null) return "DISABLED";
        return switch (mode.trim().toUpperCase(Locale.ROOT)) {
            case "DISABLED", "REQUIRED", "VERIFY_CA", "VERIFY_IDENTITY" -> mode.trim().toUpperCase(Locale.ROOT);
            default -> throw new IllegalArgumentException("MySQL TLS 模式无效");
        };
    }

    public static String jdbcUrl(ProxyConfig proxy) {
        String host = proxy.host().trim();
        if (host.matches("[0-9a-fA-F:.]+") && host.contains(":")) host = "[" + host + "]";
        if (!host.matches("[a-zA-Z0-9_.-]+|\\[[0-9a-fA-F:.]+\\]")) {
            throw new IllegalArgumentException("MySQL 主机地址应为域名或 IP，不要填写 JDBC 地址或连接参数");
        }
        String database = URLEncoder.encode(proxy.database(), StandardCharsets.UTF_8).replace("+", "%20");
        return "jdbc:mysql://%s:%d/%s?useUnicode=true&characterEncoding=utf-8&zeroDateTimeBehavior=convertToNull&sslMode=%s"
                .formatted(host, proxy.port(), database, sslMode(proxy.dbType(), proxy.mysqlSslMode()));
    }
}
