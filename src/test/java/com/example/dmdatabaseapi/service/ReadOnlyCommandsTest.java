package com.example.dmdatabaseapi.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static com.example.dmdatabaseapi.service.ReadQueryCompatibilityTest.proxy;
import static org.junit.jupiter.api.Assertions.*;

class ReadOnlyCommandsTest {
    private final SqlSafetyValidator validator = new SqlSafetyValidator();

    @Test
    void forwardsNativeMySqlAndDorisMetadataWithoutRewriting() {
        for (String sql : List.of("show tables from dianxin", "SHOW FULL TABLES IN `dianxin` LIKE 'x;delete'",
                "SHOW DATABASES", "SHOW SCHEMAS", "SHOW COLUMNS FROM dianxin.report",
                "SHOW INDEX FROM dianxin.report", "DESC internal.dianxin.report ALL",
                "EXPLAIN FORMAT=JSON SELECT * FROM dianxin.report",
                "SHOW CREATE TABLE dianxin.report", "SHOW PARTITIONS FROM dianxin.report")) {
            var execution = validator.prepare(sql, proxy("mysql", null));
            assertEquals(sql, execution.sql());
            assertTrue(execution.parameters().isEmpty());
        }
    }

    @Test
    void schemaNamesAreNotFilteredButMetadataAndDataRespectConfiguredScope() {
        for (String type : List.of("postgresql", "oracle", "dm")) {
            var config = proxy(type, "dianxin");
            var schemas = validator.prepare("SHOW SCHEMAS", config);
            assertTrue(schemas.sql().contains("schema") || schemas.sql().contains("ALL_OBJECTS"));
            assertTrue(schemas.parameters().isEmpty());
            assertFalse(schemas.sql().contains("dianxin"));
            boolean pg = type.equals("postgresql");
            assertEquals(List.of(pg ? "dianxin" : "DIANXIN"),
                    validator.prepare("SHOW TABLES FROM dianxin", config).parameters());
            var describe = validator.prepare("DESC dianxin.\"quoted''name\"", config);
            assertTrue(describe.sql().contains("table_name = ?"));
            assertEquals("quoted''name", describe.parameters().get(1));
            assertFalse(describe.sql().contains("quoted"));
            if (!type.equals("dm")) {
                assertThrows(SecurityException.class, () -> validator.prepare("SHOW TABLES FROM other", config));
                assertThrows(SecurityException.class, () -> validator.prepare("DESCRIBE other.t", config));
            }
        }
    }

    @Test
    void postgresPlansAndTableShortcutsPreserveScope() {
        var pg = proxy("postgresql", "dianxin");
        assertEquals("SHOW search_path", validator.prepare("SHOW search_path", pg).sql());
        assertEquals("SHOW ALL", validator.prepare("SHOW ALL", pg).sql());
        assertTrue(validator.prepare("TABLE report", pg).sql().contains("\"dianxin\".report"));
        assertTrue(validator.prepare("EXPLAIN (ANALYZE FALSE, FORMAT JSON) SELECT * FROM report", pg)
                .sql().contains("\"dianxin\".report"));
        assertTrue(validator.prepare("VALUES (1), (2);", pg).sql().contains("VALUES"));
        assertThrows(SecurityException.class, () -> validator.prepare("TABLE other.report", pg));
        assertThrows(SecurityException.class, () -> validator.prepare("EXPLAIN SELECT * FROM other.report", pg));
        assertThrows(SecurityException.class, () -> validator.prepare("VALUES ((SELECT n FROM other.report))", pg));
    }

    @Test
    void rejectsWritesAndTricksInAdditionalCommands() {
        var mysql = proxy("mysql", null);
        var pg = proxy("postgresql", null);
        assertEquals("EXPLAIN FOR SELECT * FROM report",
                validator.prepare("EXPLAIN FOR SELECT * FROM report", proxy("dm", null)).sql());
        for (String sql : List.of("SHOW TABLES; DROP TABLE t", "SHOW TABLES /*!; DELETE FROM t */",
                "EXPLAIN ANALYZE SELECT * FROM t", "EXPLAIN UPDATE t SET a=1",
                "DESC t; ALTER TABLE t DROP a", "SHOW TABLES WHERE GET_LOCK('lock', 0)",
                "SHOW PROCESSLIST", "SHOW ENGINE INNODB STATUS", "SHOW TABLES INTO OUTFILE '/tmp/x'")) {
            assertThrows(IllegalArgumentException.class, () -> validator.prepare(sql, mysql), sql);
        }
        for (String sql : List.of("EXPLAIN ANALYZE SELECT * FROM t", "EXPLAIN (ANALYZE true) SELECT 1",
                "EXPLAIN (ANALYZE FALSE, ANALYZE) SELECT 1", "EXPLAIN DELETE FROM t",
                "EXPLAIN WITH x AS (DELETE FROM t RETURNING id) SELECT * FROM x",
                "VALUES (pg_catalog.nextval('seq'))", "VALUES (pg_catalog.\"set_config\"('search_path','other',false))",
                "SELECT * FROM t FOR UPDATE")) {
            assertThrows(IllegalArgumentException.class, () -> validator.prepare(sql, pg), sql);
        }
        assertThrows(IllegalArgumentException.class,
                () -> validator.prepare("EXPLAIN PLAN FOR SELECT * FROM t", proxy("oracle", null)));
        assertThrows(IllegalArgumentException.class,
                () -> validator.prepare("SELECT seq.NEXTVAL FROM DUAL", proxy("oracle", null)));
        assertThrows(IllegalArgumentException.class,
                () -> validator.prepare("DESC t@remote", proxy("oracle", null)));
    }
}
