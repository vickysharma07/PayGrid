package com.paygrid.platform;

import com.paygrid.kit.Db.Tx;
import java.sql.SQLException;
import java.util.UUID;

/** Platform-side double-entry postings. UNIQUE(source_type, source_id) stops double posting. */
final class Ledger {
    private Ledger() {}

    record Line(String account, String direction, long amount) {}

    static void post(Tx tx, String merchantId, String type, String sourceId, String currency, Line... lines) throws SQLException {
        String journal = UUID.randomUUID().toString();
        tx.exec("INSERT INTO journals(id,merchant_id,source_type,source_id) VALUES(?::uuid,?,?,?)", journal, merchantId, type, sourceId);
        for (Line l : lines) {
            if (l.amount() == 0) continue;
            tx.exec("INSERT INTO ledger_entries(journal_id,account,direction,amount_minor,currency) VALUES(?::uuid,?,?,?,?)",
                    journal, l.account(), l.direction(), l.amount(), currency);
        }
    }

    static long payable(Tx tx, String merchantId) throws SQLException {
        return tx.one("SELECT COALESCE(SUM(CASE e.direction WHEN 'C' THEN e.amount_minor ELSE -e.amount_minor END),0) AS s "
                + "FROM ledger_entries e JOIN journals j ON j.id=e.journal_id "
                + "WHERE j.merchant_id=? AND e.account='MERCHANT_PAYABLE'", merchantId).num("s");
    }

    /** Payable funds not already promised to in-flight refunds. Call with the merchant row locked. */
    static long available(Tx tx, String merchantId) throws SQLException {
        long reserved = tx.one("SELECT COALESCE(SUM(amount_minor - fee_minor),0) AS s FROM refunds "
                + "WHERE merchant_id=? AND status IN ('PENDING','UNKNOWN')", merchantId).num("s");
        return payable(tx, merchantId) - reserved;
    }
}
