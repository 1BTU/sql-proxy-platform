package com.example.dmdatabaseapi.service;

import com.example.dmdatabaseapi.entity.ProxyRequest;
import com.example.dmdatabaseapi.repository.ProxyRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:sqlite:target/token-ip-integration.db", "spring.profiles.active=prod",
        "app.encryption-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
})
@AutoConfigureMockMvc
class TokenIpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired ProxyService proxies;
    @Autowired ProxyRepository repository;
    @Autowired TokenUsageService usage;
    @Autowired IpUsageReportService reports;
    @SpyBean TokenIpPolicy policy;
    @MockBean ProxyQueryService queries;
    ProxyService.TokenResult token;

    @BeforeEach
    void prepare() throws Exception {
        for (String table : List.of("token_ip_allowlist", "token_ip_usage_daily", "token_usage_daily", "token_usage_identity", "proxy_token", "proxy_config")) jdbc.update("DELETE FROM " + table);
        jdbc.update("UPDATE admin_user SET must_change_password=0");
        var proxy = proxies.create(new ProxyRequest("IP 测试", "dm", "127.0.0.1", 5236, "TEST", null, "reader", "secret", 1000, 30));
        repository.markTested(proxy.id(),proxy.configVersion(),"ok");
        token = proxies.publish(proxy.id());
        when(queries.execute(any(), anyString())).thenReturn(new ProxyQueryService.QueryResult(List.of(Map.of("RESULT",1)),List.of("RESULT")));
    }

    private String path() { return "/api/admin/proxies/" + token.proxy().id() + "/tokens/" + token.id() + "/ip-whitelist"; }
    private void update(List<String> rules) throws Exception {
        mvc.perform(put(path()).with(user("admin")).with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("allowedIps",rules))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.allowedIps").isArray());
    }
    private void call(String value, String ip, int expected) throws Exception {
        mvc.perform(post("/api/v1/query").with(r -> {r.setRemoteAddr(ip); return r;})
                .header("Authorization","Bearer " + value).contentType("application/json")
                .content("{\"sql\":\"SELECT 1\",\"format\":\"json\"}"))
                .andExpect(status().is(expected));
    }

    @Test
    void defaultIsUnrestrictedAndTheSameTokenAndRequestWorkAfterAllowlisting() throws Exception {
        assertTrue(proxies.listTokens(token.proxy().id()).get(0).allowedIps().isEmpty());
        call(token.token(),"192.0.2.10",200);
        update(List.of("192.0.2.10"));
        call(token.token(),"192.0.2.10",200);
        call(token.token(),"192.0.2.11",403);
        assertEquals("PUBLISHED",proxies.get(token.proxy().id()).status());
        assertEquals(token.token(),proxies.revealToken(token.proxy().id(),token.id()).token());
        update(List.of());
        call(token.token(),"192.0.2.11",200);
        assertEquals(4,usage.report(null,null,token.id()).summary().total());
        assertEquals(1,reports.report(null,null,token.id(),null,1,10).summary().denied());
    }

    @Test
    void forwardingHeadersCannotBypassOrSpoofStatsAndDeniedQueriesNeverExecute() throws Exception {
        update(List.of("192.0.2.10"));
        mvc.perform(post("/api/v1/query").with(r -> {r.setRemoteAddr("198.51.100.5"); return r;})
                .header("Authorization","Bearer " + token.token())
                .header("X-Forwarded-For","192.0.2.10").header("X-Real-IP","192.0.2.10")
                .header("Forwarded","for=192.0.2.10;proto=https")
                .contentType("application/json").content("{\"sql\":\"SELECT 1\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.message").value("当前来源 IP 不在此 Token 的白名单中"));
        verifyNoInteractions(queries);
        var row = reports.report(null,null,token.id(),null,1,10).ips().get(0);
        assertEquals("198.51.100.5",row.ip());
        assertEquals(1,row.total()); assertEquals(1,row.failure()); assertEquals(1,row.denied());
        var raw = new MockHttpServletRequest(); raw.setRemoteAddr("198.51.100.5");
        assertEquals("198.51.100.5",TokenIpPolicy.clientIp(new HttpServletRequestWrapper(raw) {
            @Override public String getRemoteAddr() { return "192.0.2.10"; }
        }));
    }

    @Test
    void supportsIpv4Ipv6CidrsAndMappedAddressesWithoutDnsOrAmbiguousInputs() {
        policy.update(token.id(),List.of("192.0.2.23/24","2001:db8::1/64","::ffff:198.51.100.0/120"));
        assertTrue(policy.allows(token.id(),"192.0.2.255"));
        assertFalse(policy.allows(token.id(),"192.0.3.1"));
        assertTrue(policy.allows(token.id(),"2001:DB8::1234"));
        assertFalse(policy.allows(token.id(),"2001:db8:1::1"));
        assertTrue(policy.allows(token.id(),"::ffff:192.0.2.20"));
        assertTrue(policy.allows(token.id(),"198.51.100.23"));
        for (String bad : List.of("localhost","127.1","012.1.2.3","192.0.2.300","192.0.2.1:3001","*","", "192.0.2.1/33", "::1/129","::1%eth0","::ffff:192.0.2.1/80","192.0.2.1/-1")) {
            assertThrows(IllegalArgumentException.class,() -> policy.update(token.id(),List.of(bad)),bad);
        }
        assertTrue(policy.allows(token.id(),"192.0.2.1")); // invalid saves did not clear existing rules
        policy.update(token.id(),List.of("0.0.0.0/0"));
        assertTrue(policy.allows(token.id(),"203.0.113.1"));
        assertFalse(policy.allows(token.id(),"::1"));
        policy.update(token.id(),List.of("::/0"));
        assertTrue(policy.allows(token.id(),"::1"));
        assertFalse(policy.allows(token.id(),"192.0.2.1"));
    }

    @Test
    void rotationRetainsRulesAndDeletionRetainsIpHistoryWithoutAttributingInvalidTokens() throws Exception {
        update(List.of("192.0.2.1"));
        var next = proxies.regenerateToken(token.proxy().id(),token.id());
        call(next.token(),"192.0.2.1",200);
        call(next.token(),"192.0.2.2",403);
        call(token.token(),"192.0.2.1",403);
        assertEquals(List.of("192.0.2.1"),policy.rules(token.id()));
        proxies.revokeToken(token.proxy().id(),token.id());
        call(next.token(),"192.0.2.1",403);
        assertTrue(policy.rules(token.id()).isEmpty());
        var report = reports.report(null,null,token.id(),null,1,10);
        assertEquals(2,report.summary().total());
        assertEquals(2,report.summary().ipCount());
        assertEquals(1,report.summary().denied());
        assertTrue(usage.report(null,null,token.id()).tokens().get(0).deleted());
    }

    @Test
    void concurrentAllowedAndDeniedRequestsCountExactlyOnce() throws Exception {
        update(List.of("192.0.2.10"));
        var pool=Executors.newFixedThreadPool(8);
        try {
            List<Callable<Void>> requests=new ArrayList<>();
            for(int i=0;i<80;i++) { boolean allow=i%2==0; requests.add(() -> {call(token.token(),allow?"192.0.2.10":"192.0.2.11",allow?200:403); return null;}); }
            for(var task:pool.invokeAll(requests)) task.get(30,TimeUnit.SECONDS);
        } finally {pool.shutdownNow();}
        var result=reports.report(null,null,token.id(),null,1,10).summary();
        assertEquals(new IpUsageReportService.Summary(80,40,40,40,2),result);
        assertEquals(80,usage.report(null,null,token.id()).summary().total());
        verify(queries,times(40)).execute(any(),anyString());
    }

    @Test
    void reportsPaginateFilterAndKeepLegacyTotalsWithoutInventingOldIps() throws Exception {
        var identity=usage.identify("Bearer "+token.token()).orElseThrow();
        usage.record(identity,Instant.parse("2026-11-12T16:00:00Z"),true); // legacy no-IP record
        for(int i=1;i<=14;i++) usage.record(identity,Instant.parse("2026-11-12T16:00:00Z"),i%2==0,"192.0.2."+i,i%2!=0);
        var from=LocalDate.parse("2026-11-13");
        var report=reports.report(from,from,token.id(),null,2,10);
        assertEquals(4,report.ips().size()); assertEquals(14,report.summary().total());
        assertEquals(1,reports.report(from,from,token.id(),"192.0.2.2",1,10).summary().success());
        assertEquals(0,reports.report(from.minusDays(1),from.minusDays(1),token.id(),null,1,10).summary().total());
        assertEquals(15,usage.report(from,from,token.id()).summary().total());
        mvc.perform(get("/api/admin/usage/ips?start=2026-11-13&end=2026-11-13&ip=192.0.2.2").with(user("admin")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.summary.total").value(1));
    }

    @Test
    void adminRequiresAuthCsrfAndPasswordChangeAndAccessChecksFailClosed() throws Exception {
        String body="{\"allowedIps\":[\"192.0.2.10\"]}";
        mvc.perform(put(path()).with(csrf()).contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(put(path()).with(user("admin")).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/usage/ips")).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE admin_user SET must_change_password=1");
        mvc.perform(put(path()).with(user("admin")).with(csrf()).contentType("application/json").content(body)).andExpect(status().isForbidden());
        jdbc.update("UPDATE admin_user SET must_change_password=0");
        doThrow(new IllegalStateException("fixture failure")).when(policy).allows(anyLong(),anyString());
        call(token.token(),"192.0.2.1",503);
        verifyNoInteractions(queries);
    }
}
