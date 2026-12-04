package com.example.dmdatabaseapi.service;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.net.InetAddress;
import java.util.*;

/** Literal IP/CIDR only: never performs DNS lookup or trusts caller-supplied forwarding headers. */
@Service
public class TokenIpPolicy {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    public TokenIpPolicy(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
    }

    public static String clientIp(HttpServletRequest request) {
        ServletRequest raw = request;
        while (raw instanceof ServletRequestWrapper wrapper) raw = wrapper.getRequest();
        return address(raw.getRemoteAddr()).getHostAddress();
    }

    public static InetAddress address(String literal) {
        if (literal == null || literal.isBlank() || literal.length() > 45) throw invalid();
        if (!literal.contains(":")) {
            String[] parts = literal.split("\\.", -1);
            if (parts.length != 4) throw invalid();
            for (String part : parts) {
                if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part) > 255) throw invalid();
            }
        } else if (!literal.matches("[0-9a-fA-F:.]+")) throw invalid();
        try { return InetAddress.getByName(literal); }
        catch (Exception e) { throw invalid(); }
    }

    private record Network(byte[] bytes, int prefix, String canonical) {
        boolean contains(byte[] candidate) {
            if (candidate.length != bytes.length) return false;
            for (int i = 0; i < bytes.length; i++) {
                int bits = Math.max(0, Math.min(8, prefix - i * 8));
                int mask = bits == 0 ? 0 : (0xff << (8 - bits)) & 0xff;
                if ((candidate[i] & mask) != (bytes[i] & mask)) return false;
            }
            return true;
        }
    }

    private static Network network(String rule) {
        if (rule == null || rule.length() > 64) throw invalid();
        String[] parts = rule.trim().split("/", -1);
        if (parts.length > 2) throw invalid();
        byte[] bytes = address(parts[0]).getAddress();
        int prefix = bytes.length * 8;
        if (parts.length == 2) {
            if (!parts[1].matches("0|[1-9][0-9]{0,2}")) throw invalid();
            prefix = Integer.parseInt(parts[1]);
            // Java normalizes IPv4-mapped IPv6 to IPv4; normalize its prefix as well.
            if (bytes.length == 4 && parts[0].contains(":")) {
                if (prefix < 96 || prefix > 128) throw invalid();
                prefix -= 96;
            }
            if (prefix > bytes.length * 8) throw invalid();
        }
        for (int i = 0; i < bytes.length; i++) {
            int bits = Math.max(0, Math.min(8, prefix - i * 8));
            bytes[i] &= (byte) (bits == 0 ? 0 : 0xff << (8 - bits));
        }
        try {
            String canonical = InetAddress.getByAddress(bytes).getHostAddress() + (parts.length == 2 ? "/" + prefix : "");
            return new Network(bytes, prefix, canonical);
        } catch (Exception e) { throw invalid(); }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("请输入有效的 IPv4、IPv6 或 CIDR 网段，不支持域名、端口和通配符");
    }

    public List<String> rules(long tokenId) {
        return jdbc.queryForList("SELECT network FROM token_ip_allowlist WHERE token_id = ? ORDER BY network", String.class, tokenId);
    }

    public List<String> update(long tokenId, List<String> rules) {
        if (rules == null || rules.size() > 100) throw new IllegalArgumentException("白名单须为数组，最多 100 条；空数组表示允许所有 IP");
        List<String> normalized = rules.stream().map(rule -> network(rule).canonical()).distinct().toList();
        transaction.executeWithoutResult(status -> {
            jdbc.update("DELETE FROM token_ip_allowlist WHERE token_id = ?", tokenId);
            for (String rule : normalized) jdbc.update("INSERT INTO token_ip_allowlist(token_id, network) VALUES (?, ?)", tokenId, rule);
        });
        return normalized;
    }

    public boolean allows(long tokenId, String source) {
        List<String> rules = rules(tokenId);
        if (rules.isEmpty()) return true;
        byte[] candidate = address(source).getAddress();
        return rules.stream().anyMatch(rule -> network(rule).contains(candidate));
    }
}
