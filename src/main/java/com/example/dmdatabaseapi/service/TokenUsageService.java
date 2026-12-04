package com.example.dmdatabaseapi.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.*;
import java.util.*;

/** Daily counters contain identifiers and display names only, never credentials or SQL. */
@Service
public class TokenUsageService {
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final TransactionTemplate transaction;

    public TokenUsageService(JdbcTemplate jdbc, CryptoService crypto, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.transaction = new TransactionTemplate(manager);
    }

    public record Identity(long tokenId, long proxyId, String proxyName, String remark) {}
    public record Counts(long total, long success, long failure) {}
    public record Usage(long total, long success, long failure, long today, String lastCalledAt) {}
    public record TokenUsage(long tokenId, long proxyId, String proxyName, String remark, boolean deleted,
                             Usage usage, Counts period) {}
    public record Day(String date, long success, long failure) {}
    public record Report(String start, String end, String timezone, Counts summary, List<Day> daily,
                         List<TokenUsage> tokens) {}

    public Optional<Identity> identify(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) return Optional.empty();
        String token = authorization.substring(7).trim();
        if (!token.startsWith("dbp_")) return Optional.empty();
        return jdbc.query("""
                SELECT t.id, t.proxy_id, p.name, t.remark FROM proxy_token t
                JOIN proxy_config p ON p.id = t.proxy_id
                WHERE t.token_hash = ? AND p.status = 'PUBLISHED'
                """, (rs, n) -> new Identity(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4)),
                crypto.sha256(token)).stream().findFirst();
    }

    public void record(Identity identity, Instant startedAt, boolean success) {
        record(identity, startedAt, success, null, false);
    }

    public void record(Identity identity, Instant startedAt, boolean success, String ip, boolean denied) {
        String day = startedAt.atZone(ZONE).toLocalDate().toString();
        String at = new java.time.format.DateTimeFormatterBuilder().appendInstant(9).toFormatter().format(startedAt);
        transaction.executeWithoutResult(status -> {
            // First snapshot survives concurrent deletion; live names are preferred when displaying.
            jdbc.update("""
                    INSERT OR IGNORE INTO token_usage_identity(token_id, proxy_id, proxy_name, remark)
                    VALUES (?, ?, ?, ?)
                    """, identity.tokenId(), identity.proxyId(), identity.proxyName(), identity.remark());
            jdbc.update("""
                    INSERT INTO token_usage_daily(token_id, day, success_count, failure_count, last_called_at)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT(token_id, day) DO UPDATE SET
                    success_count = success_count + excluded.success_count,
                    failure_count = failure_count + excluded.failure_count,
                    last_called_at = MAX(last_called_at, excluded.last_called_at)
                    """, identity.tokenId(), day, success ? 1 : 0, success ? 0 : 1,
                    at);
            if (ip != null) jdbc.update("""
                    INSERT INTO token_ip_usage_daily(token_id, ip, day, success_count, failure_count, denied_count, last_called_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(token_id, ip, day) DO UPDATE SET
                    success_count = success_count + excluded.success_count,
                    failure_count = failure_count + excluded.failure_count,
                    denied_count = denied_count + excluded.denied_count,
                    last_called_at = MAX(last_called_at, excluded.last_called_at)
                    """, identity.tokenId(), ip, day, success ? 1 : 0, success ? 0 : 1, denied ? 1 : 0, at);
        });
    }

    /** Preserve the latest labels before hard deletion; no FK to credential tables. */
    public void retainBeforeDelete(long proxyId, Long tokenId) {
        jdbc.update("""
                INSERT INTO token_usage_identity(token_id, proxy_id, proxy_name, remark)
                SELECT t.id, t.proxy_id, p.name, t.remark FROM proxy_token t
                JOIN proxy_config p ON p.id = t.proxy_id WHERE t.proxy_id = ? AND (? IS NULL OR t.id = ?)
                ON CONFLICT(token_id) DO UPDATE SET proxy_name = excluded.proxy_name, remark = excluded.remark
                """, proxyId, tokenId, tokenId);
    }

    public Report report(LocalDate start, LocalDate end, Long tokenId) {
        LocalDate today = LocalDate.now(ZONE);
        if (start == null) start = today.minusDays(6);
        if (end == null) end = today;
        if (start.isAfter(end) || java.time.temporal.ChronoUnit.DAYS.between(start, end) > 365) {
            throw new IllegalArgumentException("请选择起止顺序正确、最多 366 天的日期范围");
        }
        final LocalDate from = start, to = end;
        return transaction.execute(status -> {
            List<TokenUsage> tokens = jdbc.query("""
                    WITH identities AS (
                      SELECT t.id token_id, t.proxy_id, p.name proxy_name, t.remark, 0 deleted
                      FROM proxy_token t JOIN proxy_config p ON p.id = t.proxy_id
                      UNION ALL
                      SELECT h.token_id, h.proxy_id, h.proxy_name, h.remark, 1 deleted
                      FROM token_usage_identity h WHERE NOT EXISTS (SELECT 1 FROM proxy_token t WHERE t.id = h.token_id)
                    ), counts AS (
                      SELECT token_id, SUM(success_count) success, SUM(failure_count) failure,
                        SUM(CASE WHEN day = ? THEN success_count + failure_count ELSE 0 END) today,
                        SUM(CASE WHEN day BETWEEN ? AND ? THEN success_count ELSE 0 END) period_success,
                        SUM(CASE WHEN day BETWEEN ? AND ? THEN failure_count ELSE 0 END) period_failure,
                        MAX(last_called_at) last_called_at
                      FROM token_usage_daily GROUP BY token_id
                    )
                    SELECT i.*, COALESCE(c.success,0) success, COALESCE(c.failure,0) failure,
                      COALESCE(c.today,0) today, COALESCE(c.period_success,0) period_success,
                      COALESCE(c.period_failure,0) period_failure, c.last_called_at
                    FROM identities i LEFT JOIN counts c ON i.token_id = c.token_id
                    WHERE (? IS NULL OR i.token_id = ?) ORDER BY period_success + period_failure DESC, i.token_id
                    """, (rs, n) -> {
                long success = rs.getLong("success"), failure = rs.getLong("failure");
                long ps = rs.getLong("period_success"), pf = rs.getLong("period_failure");
                return new TokenUsage(rs.getLong("token_id"), rs.getLong("proxy_id"), rs.getString("proxy_name"),
                        rs.getString("remark"), rs.getBoolean("deleted"),
                        new Usage(success + failure, success, failure, rs.getLong("today"), rs.getString("last_called_at")),
                        new Counts(ps + pf, ps, pf));
            }, today.toString(), from.toString(), to.toString(), from.toString(), to.toString(), tokenId, tokenId);
            Map<String, Day> existing = new HashMap<>();
            jdbc.query("""
                    SELECT day, SUM(success_count) success, SUM(failure_count) failure FROM token_usage_daily
                    WHERE day BETWEEN ? AND ? AND (? IS NULL OR token_id = ?) GROUP BY day
                    """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> existing.put(rs.getString("day"),
                    new Day(rs.getString("day"), rs.getLong("success"), rs.getLong("failure"))),
                    from.toString(), to.toString(), tokenId, tokenId);
            List<Day> daily = from.datesUntil(to.plusDays(1))
                    .map(date -> existing.getOrDefault(date.toString(), new Day(date.toString(), 0, 0))).toList();
            long success = daily.stream().mapToLong(Day::success).sum();
            long failure = daily.stream().mapToLong(Day::failure).sum();
            return new Report(from.toString(), to.toString(), ZONE.getId(), new Counts(success + failure, success, failure), daily, tokens);
        });
    }
}
