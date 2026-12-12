package com.paygrid.platform;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;
import org.postgresql.ds.PGSimpleDataSource;

/** A throwaway schema with the real migration applied. Needs TEST_DB_URL (any empty PostgreSQL database). */
final class TestDb {
    private TestDb() {}

    static PGSimpleDataSource create() throws Exception {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(System.getenv("TEST_DB_URL"));
        ds.setUser(System.getenv().getOrDefault("TEST_DB_USER", "postgres"));
        ds.setPassword(System.getenv().getOrDefault("TEST_DB_PASSWORD", "postgres"));
        String schema = "t_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE SCHEMA " + schema);
        }
        ds.setCurrentSchema(schema);
        try (Connection c = ds.getConnection(); Statement s = c.createStatement();
             var in = TestDb.class.getResourceAsStream("/db/migration/V1__init.sql")) {
            s.execute(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        return ds;
    }
}
