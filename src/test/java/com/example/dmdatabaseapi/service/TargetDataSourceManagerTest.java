package com.example.dmdatabaseapi.service;

import com.example.dmdatabaseapi.entity.ProxyConfig;
import com.mysql.cj.conf.ConnectionUrl;
import org.junit.jupiter.api.Test;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TargetDataSourceManagerTest {
    private final TargetDataSourceManager manager = new TargetDataSourceManager();

    @Test
    void buildsSupportedJdbcUrls() {
        assertEquals("jdbc:mysql://db.local:3306/app?useUnicode=true&characterEncoding=utf-8&zeroDateTimeBehavior=convertToNull&sslMode=DISABLED",
                manager.jdbcUrl(proxy("mysql", 3306, "app", null)));
        assertEquals("jdbc:postgresql://db.local:5432/app", manager.jdbcUrl(proxy("postgresql", 5432, "app", null)));
        assertEquals("jdbc:dm://db.local:5236?schema=REPORT", manager.jdbcUrl(proxy("dm", 5236, "app", "REPORT")));
    }

    @Test
    void mysqlTlsModeIsPassedToConnectorWithoutAllowingUrlParametersInTheDatabaseName() {
        String database = "demo?sslMode=DISABLED&allowMultiQueries=true";
        var proxy = new ProxyConfig(1, "test", "mysql", "db.local", 3306, database, null, "reader", "cipher",
                1000, 30, "DRAFT", 1, null, null, null, null, null, "now", "now", null, "REQUIRED");
        var parsed = ConnectionUrl.getConnectionUrlInstance(manager.jdbcUrl(proxy), new Properties());
        assertEquals(database, parsed.getDatabase());
        assertEquals("REQUIRED", parsed.getMainHost().getHostProperties().get("sslMode"));
        assertEquals(null, parsed.getMainHost().getHostProperties().get("allowMultiQueries"));
        assertThrows(IllegalArgumentException.class, () -> MySqlSupport.sslMode("mysql", "PREFERRED"));
    }

    private ProxyConfig proxy(String type, int port, String database, String schema) {
        return new ProxyConfig(1, "test", type, "db.local", port, database, schema, "reader", "cipher",
                1000, 30, "DRAFT", 1, null, null, null, null, null, "now", "now");
    }
}
