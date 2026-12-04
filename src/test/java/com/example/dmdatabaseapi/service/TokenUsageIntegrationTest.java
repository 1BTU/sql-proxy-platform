package com.example.dmdatabaseapi.service;

import com.example.dmdatabaseapi.entity.ProxyRequest;
import com.example.dmdatabaseapi.repository.ProxyRepository;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:sqlite:target/token-usage-integration.db",
        "app.encryption-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
        "app.admin.username=admin", "app.admin.password=Admin@123456"
})
@AutoConfigureMockMvc
class TokenUsageIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ProxyService proxies;
    @Autowired ProxyRepository repository;
    @Autowired TokenUsageService usage;
    @Autowired CryptoService crypto;
    @Autowired PlatformTransactionManager manager;
    @MockBean ProxyQueryService queries;
    ProxyService.TokenResult token;

    @BeforeEach
    void prepare() throws Exception {
        jdbc.update("DELETE FROM token_usage_daily");
        jdbc.update("DELETE FROM token_usage_identity");
        jdbc.update("DELETE FROM proxy_token");
        jdbc.update("DELETE FROM proxy_config");
        jdbc.update("UPDATE admin_user SET must_change_password = 0");
        var proxy = proxies.create(new ProxyRequest("统计测试", "dm", "127.0.0.1", 5236, "TEST", null,
                "readonly", "secret", 1000, 30));
        repository.markTested(proxy.id(), proxy.configVersion(), "连接成功");
        token = proxies.publish(proxy.id());
        when(queries.execute(any(), anyString())).thenReturn(new ProxyQueryService.QueryResult(
                List.of(Map.of("RESULT", 1)), List.of("RESULT")));
    }

    private void call(String value, String sql, String format, int status) throws Exception {
        mvc.perform(post("/api/v1/query").header("Authorization", "Bearer " + value)
                .contentType("application/json").content(new com.fasterxml.jackson.databind.ObjectMapper()
                        .writeValueAsString(Map.of("sql", sql, "format", format))))
                .andExpect(status().is(status));
    }

    private TokenUsageService.TokenUsage stats(long id) { return usage.report(null, null, id).tokens().get(0); }

    @Test
    void countsHttpSuccessFailureAndMalformedBodiesButNotInvalidAuthentication() throws Exception {
        for (String format : List.of("json", "markdown", "csv", "html")) call(token.token(), "SELECT 1", format, 200);
        when(queries.execute(any(), eq("invalid"))).thenThrow(new IllegalArgumentException("只读限制"));
        when(queries.execute(any(), eq("denied"))).thenThrow(new SecurityException("Schema 不允许"));
        when(queries.execute(any(), eq("timeout"))).thenThrow(new java.sql.SQLTimeoutException("fixture timeout"));
        call(token.token(), "invalid", "json", 400);
        call(token.token(), "denied", "json", 403);
        mvc.perform(post("/api/v1/query").header("Authorization", "Bearer " + token.token())
                .contentType("application/json").content("{broken")).andExpect(status().isBadRequest());
        call(token.token(), "SELECT 1", "invalid-format", 400);
        mvc.perform(post("/api/v1/query").header("Authorization", "Bearer " + token.token())
                .contentType("application/json").content("{\"sql\":\"timeout\"}"))
                .andExpect(result -> assertTrue(result.getResponse().getStatus() >= 400));
        call("dbp_invalid", "SELECT 1", "json", 403);
        mvc.perform(post("/api/v1/query").contentType("application/json").content("{\"sql\":\"SELECT 1\"}"))
                .andExpect(status().isUnauthorized());
        assertEquals(4, stats(token.id()).usage().success());
        assertEquals(5, stats(token.id()).usage().failure());
        assertEquals(9, stats(token.id()).usage().today());
        var second = proxies.createToken(token.proxy().id(), "另一个调用方");
        call(second.token(), "SELECT 1", "json", 200);
        assertEquals(1, stats(second.id()).usage().total());
        assertEquals(9, stats(token.id()).usage().total());
        assertEquals(10, usage.report(null, null, null).summary().total());
    }

    @Test
    void preservesCountsAcrossRotationRevocationAndProxyDeletion() throws Exception {
        call(token.token(), "SELECT 1", "json", 200);
        var rotated = proxies.regenerateToken(token.proxy().id(), token.id());
        call(token.token(), "SELECT 1", "json", 403);
        call(rotated.token(), "SELECT 1", "json", 200);
        proxies.unpublish(token.proxy().id());
        call(rotated.token(), "SELECT 1", "json", 403);
        assertEquals(2, stats(token.id()).usage().total());
        proxies.publish(token.proxy().id());
        proxies.updateTokenRemark(token.proxy().id(), token.id(), "删除前的新备注");
        proxies.revokeToken(token.proxy().id(), token.id());
        call(rotated.token(), "SELECT 1", "json", 403);
        assertTrue(stats(token.id()).deleted());
        assertEquals("删除前的新备注", stats(token.id()).remark());
        assertEquals(2, stats(token.id()).usage().total());
        var another = proxies.createToken(token.proxy().id(), "代理删除测试");
        call(another.token(), "SELECT 1", "json", 200);
        proxies.delete(token.proxy().id());
        assertTrue(stats(another.id()).deleted());
        assertEquals(3, usage.report(null, null, null).summary().total());
        try (var connection = jdbc.getDataSource().getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
        }
        var reopened = new TokenUsageService(new JdbcTemplate(jdbc.getDataSource()), crypto, manager);
        assertEquals(3, reopened.report(null, null, null).summary().total());
    }

    @Test
    void concurrentRequestsDoNotLoseCounts() throws Exception {
        var pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Void>> requests = new ArrayList<>();
            for (int i = 0; i < 80; i++) requests.add(() -> { call(token.token(), "SELECT 1", "json", 200); return null; });
            for (Future<Void> result : pool.invokeAll(requests)) result.get(30, TimeUnit.SECONDS);
        } finally { pool.shutdownNow(); }
        assertEquals(80, stats(token.id()).usage().total());
        assertEquals(80, stats(token.id()).usage().success());
    }

    @Test
    void usesBeijingDatesZeroFillsAndHandlesOutOfOrderCompletions() {
        var identity = usage.identify("Bearer " + token.token()).orElseThrow();
        usage.record(identity, Instant.parse("2026-11-11T15:59:59Z"), true);
        usage.record(identity, Instant.parse("2026-11-11T16:00:00.100Z"), false);
        usage.record(identity, Instant.parse("2026-11-11T16:00:00Z"), true);
        var report = usage.report(LocalDate.parse("2026-11-11"), LocalDate.parse("2026-11-13"), token.id());
        assertEquals(3, report.daily().size());
        assertEquals(new TokenUsageService.Day("2026-11-11", 1, 0), report.daily().get(0));
        assertEquals(new TokenUsageService.Day("2026-11-12", 1, 1), report.daily().get(1));
        assertEquals(new TokenUsageService.Day("2026-11-13", 0, 0), report.daily().get(2));
        assertEquals("2026-11-11T16:00:00.100000000Z", report.tokens().get(0).usage().lastCalledAt());
        assertThrows(IllegalArgumentException.class, () -> usage.report(LocalDate.of(2020, 1, 1), LocalDate.now(), null));
    }

    @Test
    void protectsReportsAndRejectsInvalidDatesWithoutExposingCredentials() throws Exception {
        mvc.perform(get("/api/admin/usage")).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE admin_user SET must_change_password = 1");
        mvc.perform(get("/api/admin/usage").with(user("admin"))).andExpect(status().isForbidden());
        jdbc.update("UPDATE admin_user SET must_change_password = 0");
        mvc.perform(get("/api/admin/usage").with(user("admin")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.tokens[0].usage.total").value(0))
                .andExpect(result -> {
                    String body = result.getResponse().getContentAsString();
                    assertFalse(body.contains(token.token()));
                    assertFalse(body.contains("tokenCipher"));
                    assertFalse(body.contains("tokenHash"));
                });
        for (String query : List.of("?start=bad", "?start=2026-11-12&end=2026-11-11", "?start=2020-01-01&end=2026-11-12")) {
            mvc.perform(get("/api/admin/usage" + query).with(user("admin"))).andExpect(status().isBadRequest());
        }
        assertEquals(0, stats(token.id()).usage().total());
    }
}
