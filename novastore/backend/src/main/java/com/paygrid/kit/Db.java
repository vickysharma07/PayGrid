package com.paygrid.kit;

import java.sql.*;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;

/** Thin JDBC helper. Every money-changing operation runs inside one explicit transaction. */
public final class Db {
    private final DataSource ds;
    public Db(DataSource ds) { this.ds = ds; }

    @FunctionalInterface public interface Work<T> { T run(Tx tx) throws Exception; }

    public <T> T tx(Work<T> work) {
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false);
            try {
                T out = work.run(new Tx(c));
                c.commit();
                return out;
            } catch (Throwable t) {
                c.rollback();
                throw t;
            } finally {
                c.setAutoCommit(true);
            }
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public List<Row> query(String sql, Object... args) { return tx(t -> t.query(sql, args)); }
    public Row one(String sql, Object... args) { return tx(t -> t.one(sql, args)); }
    public int exec(String sql, Object... args) { return tx(t -> t.exec(sql, args)); }

    public static final class Row extends LinkedHashMap<String, Object> {
        public String str(String k) { Object v = get(k); return v == null ? null : v.toString(); }
        public long num(String k) { Object v = get(k); return v == null ? 0 : ((Number) v).longValue(); }
        public boolean bool(String k) { return Boolean.TRUE.equals(get(k)); }
        public Instant time(String k) { Object v = get(k); return v == null ? null : Instant.parse(v.toString()); }
    }

    public static final class Tx {
        private final Connection c;
        private Tx(Connection c) { this.c = c; }

        private PreparedStatement prepare(String sql, Object[] args) throws SQLException {
            PreparedStatement p = c.prepareStatement(sql);
            for (int i = 0; i < args.length; i++) {
                Object a = args[i];
                if (a instanceof Instant in) a = Timestamp.from(in);
                p.setObject(i + 1, a);
            }
            return p;
        }

        public List<Row> query(String sql, Object... args) throws SQLException {
            try (PreparedStatement p = prepare(sql, args); ResultSet r = p.executeQuery()) {
                ResultSetMetaData m = r.getMetaData();
                List<Row> rows = new ArrayList<>();
                while (r.next()) {
                    Row row = new Row();
                    for (int i = 1; i <= m.getColumnCount(); i++) {
                        Object v = r.getObject(i);
                        if (v instanceof Timestamp ts) v = ts.toInstant().toString();
                        else if (v instanceof UUID u) v = u.toString();
                        else if (v instanceof java.math.BigDecimal d) v = d.longValueExact();
                        row.put(m.getColumnLabel(i), v);
                    }
                    rows.add(row);
                }
                return rows;
            }
        }

        /** First row, or null. */
        public Row one(String sql, Object... args) throws SQLException {
            List<Row> r = query(sql, args);
            return r.isEmpty() ? null : r.get(0);
        }

        public int exec(String sql, Object... args) throws SQLException {
            try (PreparedStatement p = prepare(sql, args)) { return p.executeUpdate(); }
        }
    }
}
