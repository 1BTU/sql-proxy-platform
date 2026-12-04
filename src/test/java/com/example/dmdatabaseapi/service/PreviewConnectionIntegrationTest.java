package com.example.dmdatabaseapi.service;

import com.example.dmdatabaseapi.entity.ProxyRequest;
import com.example.dmdatabaseapi.repository.ProxyRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import java.sql.*;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:sqlite:target/preview-integration.db",
        "app.encryption-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
})
@AutoConfigureMockMvc
class PreviewConnectionIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ProxyService proxies;
    @Autowired ProxyRepository repository;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @MockBean TargetDataSourceManager pools;
    HikariDataSource source;

    @BeforeEach
    void prepare() throws Exception {
        jdbc.update("DELETE FROM proxy_token");
        jdbc.update("DELETE FROM proxy_config");
        jdbc.update("UPDATE admin_user SET must_change_password = 0");
        source = mock(HikariDataSource.class);
        var connection = mock(Connection.class);
        when(pools.createForTest(any(), anyString())).thenReturn(source);
        when(source.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(mock(Statement.class));
    }

    private ProxyRequest config(String host, String password) {
        return new ProxyRequest("表单测试", "dm", host, 5236, "TEST", null, "reader", password, 1000, 30);
    }

    private void preview(MockHttpSession session, Long id, ProxyRequest request, int expectedStatus) throws Exception {
        var body = new java.util.HashMap<String, Object>();
        body.put("proxyId", id); body.put("config", request);
        mvc.perform(post("/api/admin/proxies/test-preview").session(session).with(user("admin")).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(body))).andExpect(status().is(expectedStatus));
    }

    @Test
    void testsBeforeCreateWithoutPersistingAndCarriesMatchingResultIntoSave() throws Exception {
        var session = new MockHttpSession();
        var request = config("127.0.0.1", "secret");
        preview(session, null, request, 200);
        assertTrue(proxies.list().isEmpty());
        verify(source).close();
        mvc.perform(post("/api/admin/proxies").session(session).with(user("admin")).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(request)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("TESTED"));
        assertNotNull(proxies.publish(proxies.list().get(0).id()).token());
    }

    @Test
    void editedDraftUsesSavedPasswordAndLeavesPublishedConfigurationUntouched() throws Exception {
        var original = proxies.create(config("127.0.0.1", "secret"));
        repository.markTested(original.id(), original.configVersion(), "连接成功");
        var token = proxies.publish(original.id());
        var session = new MockHttpSession();
        var edited = config("127.0.0.2", "");
        preview(session, original.id(), edited, 200);
        assertEquals("127.0.0.1", proxies.get(original.id()).host());
        assertEquals("PUBLISHED", proxies.get(original.id()).status());
        assertNotNull(proxies.findPublishedByToken(token.token()));
        verify(pools).createForTest(argThat(p -> p.host().equals("127.0.0.2")), eq("secret"));
        mvc.perform(put("/api/admin/proxies/" + original.id()).session(session).with(user("admin")).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(edited)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("TESTED"));
        assertThrows(SecurityException.class, () -> proxies.findPublishedByToken(token.token()));
        assertEquals(token.token(), proxies.publish(original.id()).token());
    }

    @Test
    void changedFieldsOrConfigurationVersionCannotReusePreview() throws Exception {
        var session = new MockHttpSession();
        preview(session, null, config("127.0.0.1", "secret"), 200);
        mvc.perform(post("/api/admin/proxies").session(session).with(user("admin")).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(config("127.0.0.2", "secret"))))
                .andExpect(jsonPath("$.data.status").value("DRAFT"));
        var proxy = proxies.list().get(0);
        preview(session, proxy.id(), config("127.0.0.2", ""), 200);
        proxies.update(proxy.id(), config("127.0.0.3", "new-secret"));
        mvc.perform(put("/api/admin/proxies/" + proxy.id()).session(session).with(user("admin")).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(config("127.0.0.2", ""))))
                .andExpect(jsonPath("$.data.status").value("DRAFT"));
    }

    @Test
    void failureDoesNotUnpublishAndApiRequiresAuthenticationAndCsrf() throws Exception {
        var original = proxies.create(config("127.0.0.1", "secret"));
        repository.markTested(original.id(), original.configVersion(), "连接成功");
        var token = proxies.publish(original.id());
        when(source.getConnection()).thenThrow(new SQLException("fixture connection failed"));
        preview(new MockHttpSession(), original.id(), config("127.0.0.2", ""), 400);
        assertEquals("PUBLISHED", proxies.get(original.id()).status());
        assertNotNull(proxies.findPublishedByToken(token.token()));
        String body = json.writeValueAsString(Map.of("config", config("127.0.0.1", "secret")));
        mvc.perform(post("/api/admin/proxies/test-preview").with(csrf()).contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/admin/proxies/test-preview").with(user("admin")).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
    }
}
