package com.example.dmdatabaseapi.service;

import com.example.dmdatabaseapi.entity.ProxyConfig;
import com.example.dmdatabaseapi.service.SqlLexicalScanner.Token;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Extra read-only commands; the database still owns its SQL grammar and object privileges. */
final class ReadOnlyCommands {
    enum Kind { NATIVE, EXPLAIN, TABLE, VALUES, LIST_SCHEMAS, LIST_TABLES, DESCRIBE }
    record Command(Kind kind, int queryIndex, List<String> names) {}
    record Execution(String sql, List<String> parameters) {}

    private static final Set<String> MYSQL_SHOW = Set.of("TABLES", "DATABASES", "SCHEMAS", "CATALOGS",
            "COLUMNS", "FIELDS", "INDEX", "INDEXES", "KEYS", "PARTITIONS", "ENGINES", "COLLATION",
            "VARIABLES", "STATUS");
    private static final Set<String> PLAN_OPTIONS = Set.of("VERBOSE", "COSTS", "SETTINGS", "SUMMARY",
            "GENERIC_PLAN", "FORMAT");
    private static final Set<String> PLAN_VALUES = Set.of("TRUE", "FALSE", "ON", "OFF", "TEXT", "JSON",
            "XML", "YAML", "TREE", "TRADITIONAL");

    private ReadOnlyCommands() {}

    static Command parse(List<Token> tokens, String type) {
        Token head = tokens.get(0);
        boolean pg = PgSchemaPolicy.isPostgres(type);
        boolean oracle = OracleSupport.isOracle(type);
        boolean mysql = MySqlSupport.isMySql(type);
        boolean dm = "dm".equalsIgnoreCase(type) || "dameng".equalsIgnoreCase(type);
        if (head.word("TABLE") && pg) return command(Kind.TABLE);
        if (head.word("VALUES") && (pg || mysql)) return command(Kind.VALUES);
        if (head.word("SHOW")) {
            if (mysql) {
                int i = 1;
                while (word(tokens, i, "FULL", "EXTENDED", "TEMPORARY", "SESSION", "LOCAL")) i++;
                if (i < tokens.size() && (MYSQL_SHOW.contains(word(tokens.get(i)))
                        || sequence(tokens, i, "TABLE", "STATUS") || sequence(tokens, i, "CHARACTER", "SET")
                        || sequence(tokens, i, "CREATE", "TABLE") || sequence(tokens, i, "CREATE", "VIEW")
                        || sequence(tokens, i, "CREATE", "DATABASE") || sequence(tokens, i, "MATERIALIZED", "VIEWS"))) {
                    return command(Kind.NATIVE);
                }
            }
            if ((pg || oracle || dm) && word(tokens, 1, "TABLES")) {
                if (tokens.size() == 2) return command(Kind.LIST_TABLES);
                if (tokens.size() == 4 && word(tokens, 2, "FROM", "IN")) {
                    return new Command(Kind.LIST_TABLES, -1, names(tokens, 3, oracle || dm));
                }
                throw unsupported();
            }
            if ((pg || oracle || dm) && tokens.size() == 2 && word(tokens, 1, "SCHEMAS")) {
                return command(Kind.LIST_SCHEMAS);
            }
            if (pg) {
                if (tokens.size() == 3 && (sequence(tokens, 1, "SESSION", "AUTHORIZATION")
                        || sequence(tokens, 1, "TIME", "ZONE"))) return command(Kind.NATIVE);
                names(tokens, 1, false, 16);
                return command(Kind.NATIVE);
            }
            throw unsupported();
        }
        if (head.word("DESC") || head.word("DESCRIBE") || head.word("EXPLAIN")) {
            if (oracle && head.word("EXPLAIN")) {
                throw new IllegalArgumentException("Oracle EXPLAIN PLAN 会写入计划表，不能通过只读代理执行");
            }
            if (head.word("EXPLAIN") || mysql) {
                int query = planPrefix(tokens, pg, mysql, dm);
                if (word(tokens, query, "SELECT", "WITH")) return new Command(Kind.EXPLAIN, query, List.of());
                if (head.word("EXPLAIN") && !mysql) throw unsupported();
                if (query != 1) throw unsupported();
            }
            if (mysql) {
                int end = tokens.size();
                if (end > 2 && word(tokens, end - 1, "ALL")) end--; // Doris DESC table ALL
                var object = tokens.subList(0, end);
                // MySQL optionally accepts one column name or pattern after the table.
                int objectEnd = 2;
                while (objectEnd < object.size() && object.get(objectEnd).symbol(".")) objectEnd += 2;
                if (objectEnd > object.size() || object.size() - objectEnd > 1) throw unsupported();
                names(object.subList(0, objectEnd), 1, false, 3);
                if (objectEnd < object.size() && object.get(objectEnd).kind() == SqlLexicalScanner.Kind.SYMBOL) throw unsupported();
                if (word(tokens, 1, "ANALYZE", "ANALYSE", "FOR", "INSERT", "UPDATE", "DELETE", "REPLACE", "MERGE", "EXECUTE")) {
                    throw unsupported();
                }
                return command(Kind.NATIVE);
            }
            if (pg || oracle || dm) return new Command(Kind.DESCRIBE, -1, names(tokens, 1, oracle || dm));
            throw unsupported();
        }
        return null;
    }

    private static int planPrefix(List<Token> tokens, boolean pg, boolean mysql, boolean dm) {
        int i = 1;
        if (dm && word(tokens, i, "FOR")) i++;
        if ((pg || mysql) && word(tokens, i, "VERBOSE")) i++;
        if (mysql && word(tokens, i, "FORMAT")) {
            if (i + 2 >= tokens.size() || !tokens.get(i + 1).symbol("=")
                    || !word(tokens, i + 2, "JSON", "TREE", "TRADITIONAL")) throw unsupported();
            i += 3;
        }
        if (pg && i < tokens.size() && tokens.get(i).symbol("(")) {
            i++;
            while (true) {
                if (word(tokens, i, "ANALYZE", "ANALYSE") && word(tokens, i + 1, "FALSE", "OFF")) i += 2;
                else {
                    if (i >= tokens.size() || !PLAN_OPTIONS.contains(word(tokens.get(i++)))) throw unsupported();
                    if (i < tokens.size() && PLAN_VALUES.contains(word(tokens.get(i)))) i++;
                }
                if (i < tokens.size() && tokens.get(i).symbol(",")) { i++; continue; }
                if (i >= tokens.size() || !tokens.get(i).symbol(")")) throw unsupported();
                return i + 1;
            }
        }
        return i;
    }

    static Execution prepare(String sql, List<Token> tokens, Command command, ProxyConfig proxy) {
        if (command == null) return direct(PgSchemaPolicy.apply(sql, proxy));
        boolean pg = PgSchemaPolicy.isPostgres(proxy.dbType());
        boolean oracle = OracleSupport.isOracle(proxy.dbType());
        return switch (command.kind()) {
            case NATIVE -> direct(sql);
            case LIST_SCHEMAS -> direct(pg
                    ? "SELECT schema_name FROM information_schema.schemata ORDER BY schema_name"
                    : "SELECT DISTINCT owner AS schema_name FROM SYS.ALL_OBJECTS ORDER BY owner");
            case EXPLAIN -> {
                int start = tokens.get(command.queryIndex()).start();
                yield pg ? direct(sql.substring(0, start) + PgSchemaPolicy.apply(sql.substring(start), proxy)) : direct(sql);
            }
            case TABLE -> PgSchemaPolicy.configuredSchema(proxy.dbType(), proxy.schema()) == null ? direct(sql)
                    : direct(PgSchemaPolicy.apply("SELECT * FROM " + sql.substring(tokens.get(0).end()), proxy));
            case VALUES -> {
                if (!pg || PgSchemaPolicy.configuredSchema(proxy.dbType(), proxy.schema()) == null) yield direct(sql);
                String values = sql.substring(0, tokens.get(tokens.size() - 1).end());
                yield direct(PgSchemaPolicy.apply("SELECT * FROM (" + values + ") AS proxy_values", proxy));
            }
            case LIST_TABLES, DESCRIBE -> {
                boolean list = command.kind() == Kind.LIST_TABLES;
                var names = command.names();
                String configured = oracle ? OracleSupport.configuredSchema(proxy.dbType(), proxy.schema())
                        : PgSchemaPolicy.configuredSchema(proxy.dbType(), proxy.schema());
                String owner = names.size() == (list ? 1 : 2) ? names.get(0) : null;
                if (owner != null && configured != null && !configured.equals(owner)) {
                    throw new SecurityException("仅允许查询配置的 Schema");
                }
                if (owner == null) owner = configured;
                String current = pg ? "pg_catalog.current_schema()" : "SYS_CONTEXT('USERENV','CURRENT_SCHEMA')";
                String ownerCondition = owner == null ? current : "?";
                var args = new ArrayList<String>();
                if (owner != null) args.add(owner);
                if (!list) args.add(names.get(names.size() - 1));
                String statement = pg
                        ? (list ? "SELECT table_name, table_type FROM information_schema.tables WHERE table_schema = "
                            : "SELECT column_name, data_type, is_nullable, column_default FROM information_schema.columns WHERE table_schema = ")
                        : (list ? "SELECT table_name FROM SYS.ALL_TABLES WHERE owner = "
                            : "SELECT column_name, data_type, data_length, data_precision, data_scale, nullable FROM SYS.ALL_TAB_COLUMNS WHERE owner = ");
                yield new Execution(statement + ownerCondition + (list ? " ORDER BY table_name"
                        : " AND table_name = ? ORDER BY " + (pg ? "ordinal_position" : "column_id")), List.copyOf(args));
            }
        };
    }

    private static List<String> names(List<Token> tokens, int i, boolean uppercase) {
        return names(tokens, i, uppercase, 2);
    }

    private static List<String> names(List<Token> tokens, int i, boolean uppercase, int maxParts) {
        var names = new ArrayList<String>();
        while (i < tokens.size()) {
            var token = tokens.get(i++);
            if (token.kind() == SqlLexicalScanner.Kind.WORD) {
                names.add(uppercase ? token.text().toUpperCase(Locale.ROOT) : token.text().toLowerCase(Locale.ROOT));
            } else if (token.kind() == SqlLexicalScanner.Kind.IDENTIFIER) {
                String quote = token.text().substring(0, 1);
                names.add(token.text().substring(1, token.text().length() - 1).replace(quote + quote, quote));
            } else throw unsupported();
            if (i == tokens.size()) return List.copyOf(names);
            if (names.size() >= maxParts || !tokens.get(i++).symbol(".") || i == tokens.size()) throw unsupported();
        }
        throw unsupported();
    }

    private static Command command(Kind kind) { return new Command(kind, -1, List.of()); }
    private static Execution direct(String sql) { return new Execution(sql, List.of()); }
    private static String word(Token token) {
        return token.kind() == SqlLexicalScanner.Kind.WORD ? token.text().toUpperCase(Locale.ROOT) : "";
    }
    private static boolean word(List<Token> tokens, int index, String... choices) {
        if (index >= tokens.size()) return false;
        for (String choice : choices) if (tokens.get(index).word(choice)) return true;
        return false;
    }
    private static boolean sequence(List<Token> tokens, int index, String first, String second) {
        return word(tokens, index, first) && word(tokens, index + 1, second);
    }
    private static IllegalArgumentException unsupported() {
        return new IllegalArgumentException("不支持此只读命令或语法；允许单条只读查询、表/列元数据查询及不执行写入的查询计划");
    }
}
