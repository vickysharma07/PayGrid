package com.paygrid.platform;

import com.paygrid.kit.Db.Tx;
import java.sql.SQLException;
import java.util.*;

/** Simple explainable rules over synthetic data. No ML. */
final class Risk {
    record Decision(String decision, String reasons) {}

    private final long reviewAmount, blockAmount, newDeviceAmount;
    private final int velocityLimit;

    Risk(long reviewAmount, long blockAmount, long newDeviceAmount, int velocityLimit) {
        this.reviewAmount = reviewAmount;
        this.blockAmount = blockAmount;
        this.newDeviceAmount = newDeviceAmount;
        this.velocityLimit = velocityLimit;
    }

    Decision assess(Tx tx, String merchantId, long amount, String instrumentHash, String device, String country) throws SQLException {
        List<String> review = new ArrayList<>(), block = new ArrayList<>();
        if (amount > blockAmount) block.add("AMOUNT_LIMIT");
        else if (amount > reviewAmount) review.add("HIGH_AMOUNT");
        long recent = tx.one("SELECT COUNT(*) AS n FROM risk_decisions WHERE instrument_hash=? "
                + "AND created_at > now() - interval '10 minutes'", instrumentHash).num("n");
        if (recent >= velocityLimit) block.add("VELOCITY");
        if (amount > newDeviceAmount && tx.one("SELECT 1 AS x FROM risk_decisions WHERE merchant_id=? AND device_id=? "
                + "AND decision='ALLOW' LIMIT 1", merchantId, device) == null) review.add("NEW_DEVICE_HIGH_AMOUNT");
        if (country != null && !country.equalsIgnoreCase("IN")) review.add("UNUSUAL_LOCATION");
        if (!block.isEmpty()) return new Decision("BLOCK", String.join(",", block));
        if (!review.isEmpty()) return new Decision("REVIEW", String.join(",", review));
        return new Decision("ALLOW", "OK");
    }
}
