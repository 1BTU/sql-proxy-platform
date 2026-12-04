package com.example.dmdatabaseapi.util;

import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLHandshakeException;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;

class MySqlTlsErrorTest {
    @Test
    void recognizesClearPasswordRequirementInsidePoolWrapperWithoutExposingDriverText() {
        var driver = new SQLException("SSL connection required for plugin \"mysql_clear_password\". jdbc:mysql://private-host");
        var error = QueryErrorClassifier.classifyMySqlTls(new RuntimeException("Pool init failed", driver), "test-id");
        assertNotNull(error);
        assertTrue(error.message().contains("强制 TLS"));
        assertTrue(error.message().contains("test-id"));
        assertFalse(error.message().contains("private-host"));
    }

    @Test
    void distinguishesServerPolicyAndCertificateFailures() {
        var wrapper = new SQLException("Wrapper");
        wrapper.setNextException(new SQLException("TLS required", "HY000", 3159));
        assertTrue(QueryErrorClassifier.classifyMySqlTls(wrapper, "id").message().contains("服务端要求加密"));
        assertTrue(QueryErrorClassifier.classifyMySqlTls(new SSLHandshakeException("certificate"), "id")
                .message().contains("CA 证书"));
        assertNull(QueryErrorClassifier.classifyMySqlTls(new SQLException("Access denied", "28000", 1045), "id"));
    }
}
