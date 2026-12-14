package com.paygrid.platform;

import com.paygrid.kit.*;
import com.paygrid.kit.Db.Row;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;

/** Transactional outbox publisher and signed, retried webhook delivery (at least once). */
final class Webhooks {
    private static final int MAX_ATTEMPTS = 8;
    private final Db db;
    private final Set<String> allowedHosts;
    private final Function<String, String> decrypt;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();

    Webhooks(Db db, String allowedHosts) { this(db, allowedHosts, s -> s); }

    Webhooks(Db db, String allowedHosts, Function<String, String> decrypt) {
        this.db = db;
        this.decrypt = decrypt;
        this.allowedHosts = new HashSet<>(Arrays.asList(allowedHosts.split("\\s*,\\s*")));
    }

    /** SSRF guard: explicit local allowlist, otherwise public HTTPS only. */
    void validate(String url) {
        try {
            URI u = URI.create(url);
            String host = u.getHost();
            if (host == null || u.getUserInfo() != null || !("http".equals(u.getScheme()) || "https".equals(u.getScheme())))
                throw ApiException.invalid("webhook url is not allowed");
            if (allowedHosts.contains(host)) return;
            if (!"https".equals(u.getScheme())) throw ApiException.invalid("webhook url must use https");
            for (InetAddress a : InetAddress.getAllByName(host)) {
                byte[] b = a.getAddress();
                boolean uniqueLocal = b.length == 16 && (b[0] & 0xfe) == 0xfc;
                boolean carrierNat = b.length == 4 && (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 64;
                if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                        || a.isMulticastAddress() || uniqueLocal || carrierNat)
                    throw ApiException.invalid("webhook url resolves to a private address");
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.invalid("webhook url is not valid");
        }
    }

    void publish() {
        db.tx(tx -> {
            for (Row e : tx.query("SELECT id,merchant_id FROM outbox_events WHERE published_at IS NULL "
                    + "ORDER BY created_at LIMIT 100 FOR UPDATE SKIP LOCKED")) {
                tx.exec("INSERT INTO webhook_deliveries(event_id,endpoint_id) SELECT ?, id FROM webhook_endpoints "
                        + "WHERE merchant_id=? ON CONFLICT DO NOTHING", e.str("id"), e.str("merchant_id"));
                tx.exec("UPDATE outbox_events SET published_at=now() WHERE id=?", e.str("id"));
            }
            return null;
        });
    }

    void deliver() {
        // Lease each due row for a minute so two workers do not send it at the same time.
        List<Row> due = db.query("UPDATE webhook_deliveries SET next_attempt_at = now() + interval '1 minute' WHERE id IN "
                + "(SELECT id FROM webhook_deliveries WHERE status='PENDING' AND next_attempt_at <= now() ORDER BY id LIMIT 20 "
                + "FOR UPDATE SKIP LOCKED) RETURNING id, event_id, endpoint_id, attempts");
        for (Row d : due) {
            Row target = db.one("SELECT w.url,w.secret,o.payload FROM webhook_endpoints w, outbox_events o WHERE w.id=? AND o.id=?",
                    d.str("endpoint_id"), d.str("event_id"));
            Integer code = null;
            String error = null;
            try {
                validate(target.str("url"));
                long t = System.currentTimeMillis() / 1000;
                String payload = target.str("payload");
                HttpRequest request = HttpRequest.newBuilder(URI.create(target.str("url"))).timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/json")
                        .header("PayGrid-Signature", "t=" + t + ",v1=" + Crypto.hmac(decrypt.apply(target.str("secret")), t + "." + payload))
                        .POST(HttpRequest.BodyPublishers.ofString(payload)).build();
                code = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
                if (code / 100 != 2) error = "HTTP " + code;
            } catch (Exception e) {
                error = e.getClass().getSimpleName();
            }
            long attempts = d.num("attempts") + 1;
            String status = error == null ? "DELIVERED" : attempts >= MAX_ATTEMPTS ? "DEAD" : "PENDING";
            db.exec("UPDATE webhook_deliveries SET status=?, attempts=?, response_code=?, last_error=?, "
                    + "next_attempt_at = now() + (? * interval '1 second') WHERE id=?",
                    status, (int) attempts, code, error, 1L << Math.min(attempts, 10), d.num("id"));
        }
    }
}
