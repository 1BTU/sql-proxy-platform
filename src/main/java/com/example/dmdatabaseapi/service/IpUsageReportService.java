package com.example.dmdatabaseapi.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class IpUsageReportService {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    public IpUsageReportService(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc; this.transaction = new TransactionTemplate(manager);
    }
    public record Summary(long total, long success, long failure, long denied, long ipCount) {}
    public record IpRow(String ip, long total, long success, long failure, long denied, String lastCalledAt) {}
    public record Day(String date, long success, long failure, long denied) {}
    public record Report(String start, String end, Summary summary, List<IpRow> ips, List<Day> daily, int page, int pageSize) {}

    public Report report(LocalDate start, LocalDate end, Long tokenId, String ip, int page, int pageSize) {
        LocalDate today = LocalDate.now(TokenUsageService.ZONE);
        LocalDate from = start == null ? today.minusDays(6) : start, to = end == null ? today : end;
        if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) > 365) throw new IllegalArgumentException("请选择起止顺序正确、最多 366 天的日期范围");
        if (page < 1 || page > 1000000 || pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("分页参数无效，每页最多 100 条");
        String address = ip == null || ip.isBlank() ? null : TokenIpPolicy.address(ip.trim()).getHostAddress();
        String filter = " FROM token_ip_usage_daily WHERE day BETWEEN ? AND ? AND (? IS NULL OR token_id = ?) AND (? IS NULL OR ip = ?) ";
        Object[] params = {from.toString(), to.toString(), tokenId, tokenId, address, address};
        return transaction.execute(status -> {
            Summary summary = jdbc.queryForObject("""
                    SELECT COALESCE(SUM(success_count+failure_count),0), COALESCE(SUM(success_count),0),
                    COALESCE(SUM(failure_count),0), COALESCE(SUM(denied_count),0), COUNT(DISTINCT ip)
                    """ + filter, (rs,n) -> new Summary(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getLong(4),rs.getLong(5)), params);
            List<Object> paging = new ArrayList<>(Arrays.asList(params));
            paging.add(pageSize); paging.add((long)(page - 1) * pageSize);
            List<IpRow> ips = jdbc.query("""
                    SELECT ip, SUM(success_count+failure_count) total, SUM(success_count) success,
                    SUM(failure_count) failure, SUM(denied_count) denied, MAX(last_called_at) last_called_at
                    """ + filter + " GROUP BY ip ORDER BY total DESC, ip LIMIT ? OFFSET ?",
                    (rs,n) -> new IpRow(rs.getString(1),rs.getLong(2),rs.getLong(3),rs.getLong(4),rs.getLong(5),rs.getString(6)), paging.toArray());
            Map<String, Day> values = new HashMap<>();
            jdbc.query("SELECT day, SUM(success_count), SUM(failure_count), SUM(denied_count)" + filter + " GROUP BY day",
                    (org.springframework.jdbc.core.RowCallbackHandler) rs -> values.put(rs.getString(1),
                            new Day(rs.getString(1),rs.getLong(2),rs.getLong(3),rs.getLong(4))), params);
            List<Day> daily = from.datesUntil(to.plusDays(1)).map(date -> values.getOrDefault(date.toString(),
                    new Day(date.toString(),0,0,0))).toList();
            return new Report(from.toString(),to.toString(),summary,ips,daily,page,pageSize);
        });
    }
}
