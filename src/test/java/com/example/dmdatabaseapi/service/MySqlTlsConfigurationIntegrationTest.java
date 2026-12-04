package com.example.dmdatabaseapi.service;

import com.example.dmdatabaseapi.entity.ProxyRequest;
import com.example.dmdatabaseapi.repository.ProxyRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:sqlite:target/mysql-tls-configuration.db",
        "app.encryption-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
})
class MySqlTlsConfigurationIntegrationTest {
    @Autowired private ProxyService proxies;
    @Autowired private ProxyRepository repository;

    @Test
    void tlsIsPerProxyAndExistingTokensSurviveRetestAndPublish() {
        String name = "MySQL " + UUID.randomUUID();
        var created = proxies.create(request(name, "secret", null));
        assertEquals("DISABLED", created.mysqlSslMode());
        repository.markTested(created.id(), created.configVersion(), "test fixture");
        var token = proxies.publish(created.id());

        var updated = proxies.update(created.id(), request(name, "", "REQUIRED"));
        assertEquals("REQUIRED", updated.mysqlSslMode());
        assertEquals("DRAFT", updated.status());
        assertThrows(SecurityException.class, () -> proxies.findPublishedByToken(token.token()));
        assertEquals("secret", proxies.decryptPassword(repository.findById(created.id()).orElseThrow()));

        // An older client that does not submit the field must not disable TLS.
        var olderClient = proxies.update(created.id(), request(name, "", null));
        assertEquals("REQUIRED", olderClient.mysqlSslMode());
        repository.markTested(created.id(), olderClient.configVersion(), "test fixture");
        assertEquals(token.token(), proxies.publish(created.id()).token());
        assertEquals("REQUIRED", proxies.findPublishedByToken(token.token()).mysqlSslMode());
    }

    private ProxyRequest request(String name, String password, String mode) {
        return new ProxyRequest(name, "mysql", "db.local", 3306, "reports", null,
                "reader", password, 1000, 30, null, mode);
    }
}
