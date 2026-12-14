package com.paygrid.store;

import com.paygrid.kit.*;
import com.paygrid.kit.Db.Row;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;

/** NovaStore: prices come from the catalog, and an order is paid only after server-side verification. */
public final class StoreApp {
    private final Db db;
    private final String paygridUrl, secretKey, publishableKey, webhookSecret, corsOrigins;
    private final LoginGuard guard = new LoginGuard(5, 900_000, 900_000);
    private final String metricsToken;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3)).build();

    public StoreApp(DataSource ds, Function<String, String> env) {
        db = new Db(ds);
        paygridUrl = value(env, "PAYGRID_URL", "http://localhost:8080");
        secretKey = value(env, "SEED_SECRET_KEY", "pg_test_sk_novastore_sandbox_only");
        publishableKey = value(env, "SEED_PUBLISHABLE_KEY", "pg_test_pk_novastore_sandbox_only");
        webhookSecret = value(env, "SEED_WEBHOOK_SECRET", "whsec_sandbox_only_change_me");
        corsOrigins = value(env, "CORS_ORIGINS", "http://localhost:5175");
        metricsToken = value(env, "METRICS_TOKEN", "");
    }

    private static String value(Function<String, String> env, String key, String def) {
        String v = env.apply(key);
        return v == null || v.isBlank() ? def : v;
    }

    public void start() {
        if (db.one("SELECT 1 AS x FROM users WHERE email='shopper@novastore.test'") == null)
            db.exec("INSERT INTO users(id,email,password_hash) VALUES(?::uuid,?,?) ON CONFLICT DO NOTHING",
                    UUID.randomUUID().toString(), "shopper@novastore.test", Crypto.hashPassword("shopper12345"));
    }

    private Object login(String email, String password, String ip) {
        String attempt = email + "|" + ip;
        guard.check(attempt);
        Row u = db.one("SELECT * FROM users WHERE email=?", email);
        if (!Crypto.verify(password, u == null ? null : u.str("password_hash"))) {
            guard.failure(attempt);
            throw new ApiException(401, "bad_credentials", "Wrong email or password");
        }
        guard.success(attempt);
        String token = Crypto.token("st_");
        db.exec("INSERT INTO sessions(token_hash,user_id,expires_at) VALUES(?,?::uuid, now() + interval '8 hours')",
                Crypto.sha256(token), u.str("id"));
        return Json.map("token", token, "email", email);
    }

    private String user(Req q) {
        if (q.bearer() == null) throw ApiException.unauthorized();
        Row s = db.one("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at > now()", Crypto.sha256(q.bearer()));
        if (s == null) throw ApiException.unauthorized();
        return s.str("user_id");
    }

    private Map<String, Object> paygrid(String method, String path, Object body, String idempotencyKey) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(paygridUrl + path)).timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + secretKey).header("Content-Type", "application/json")
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(Json.write(body)));
            if (idempotencyKey != null) b.header("Idempotency-Key", idempotencyKey);
            HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                Object message = Json.read(res.body()).get("error") instanceof Map<?, ?> e ? e.get("message") : "request failed";
                throw new ApiException(502, "paygrid_error", String.valueOf(message));
            }
            return Json.read(res.body());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new ApiException(502, "paygrid_unreachable", "Payment service is unreachable, try again");
        }
    }

    private Row order(String userId, String id) {
        Row o = db.one("SELECT * FROM orders WHERE id=? AND user_id=?::uuid", id, userId);
        if (o == null) throw ApiException.notFound();
        return o;
    }

    /** Marks the order only from PayGrid's server-side record, never from the browser or webhook body. */
    private void sync(Row order) {
        if (order.str("payment_id") == null) return;
        Map<String, Object> p = paygrid("GET", "/v1/payments/" + order.str("payment_id"), null, null);
        boolean matches = order.str("id").equals(p.get("order_id"))
                && order.num("total_minor") == ((Number) p.get("amount_minor")).longValue()
                && order.str("currency").equals(p.get("currency"));
        if (!matches) {
            System.err.println("payment does not match order " + order.str("id"));
            return;
        }
        if (!"SUCCEEDED".equals(p.get("status"))) return;
        long refunded = ((Number) p.get("refunded_minor")).longValue();
        String status = refunded == 0 ? "PAID" : refunded >= order.num("total_minor") ? "REFUNDED" : "PARTIALLY_REFUNDED";
        db.exec("UPDATE orders SET status=?, refunded_minor=? WHERE id=?", status, refunded, order.str("id"));
        if (refunded >= order.num("total_minor"))
            db.exec("UPDATE refund_requests SET status='SUCCEEDED' WHERE order_id=?", order.str("id"));
    }

    private Map<String, Object> detail(Row o) {
        Map<String, Object> out = new LinkedHashMap<>(o);
        out.remove("user_id");
        out.put("items", db.query("SELECT product_id,name,price_minor,quantity FROM order_items WHERE order_id=?", o.str("id")));
        out.put("publishable_key", publishableKey);
        return out;
    }

    private Object webhook(Req q) {
        String header = q.header("paygrid-signature");
        if (header == null || !header.matches("t=\\d{1,12},v1=[0-9a-f]{64}")) throw ApiException.unauthorized();
        String[] parts = header.split(",");
        long t = Long.parseLong(parts[0].substring(2));
        if (Math.abs(System.currentTimeMillis() / 1000 - t) > 300) throw ApiException.unauthorized(); // replay window
        if (!Crypto.same(Crypto.hmac(webhookSecret, t + "." + q.rawBody), parts[1].substring(3))) throw ApiException.unauthorized();
        String id = q.text("id"), type = q.text("type");
        if (db.one("SELECT 1 AS x FROM webhook_inbox WHERE event_id=?", id) != null) return Json.map("duplicate", true);
        if (q.body().get("data") instanceof Map<?, ?> data) {
            Row o = db.one("SELECT * FROM orders WHERE id=? AND payment_id=?", String.valueOf(data.get("order_id")),
                    String.valueOf(data.get("payment_id")));
            // If verification fails this throws, nothing is recorded, and PayGrid retries.
            if (o != null) sync(o);
        }
        db.exec("INSERT INTO webhook_inbox(event_id,type) VALUES(?,?) ON CONFLICT DO NOTHING", id, type);
        return Json.map("received", true);
    }

    public Router router() {
        Router r = new Router(corsOrigins, 600);
        r.metrics("novastore", metricsToken, () -> {
            StringBuilder b = new StringBuilder("# HELP store_orders Orders by status.\n# TYPE store_orders gauge\n");
            for (Row o : db.query("SELECT status, COUNT(*) AS n FROM orders GROUP BY status ORDER BY status"))
                b.append("store_orders{status=\"").append(Router.esc(o.str("status"))).append("\"} ").append(o.num("n")).append('\n');
            return b.toString();
        });
        r.get("/ready", q -> { db.one("SELECT 1 AS ok"); return Json.map("status", "READY"); });
        r.post("/auth/register", q -> {
            String email = q.text("email").toLowerCase(), password = q.text("password");
            if (password.length() < 8) throw ApiException.invalid("password needs at least 8 characters");
            if (db.exec("INSERT INTO users(id,email,password_hash) VALUES(?::uuid,?,?) ON CONFLICT DO NOTHING",
                    UUID.randomUUID().toString(), email, Crypto.hashPassword(password)) == 0)
                throw ApiException.conflict("email already registered");
            return login(email, password, q.ip);
        });
        r.post("/auth/login", q -> login(q.text("email").toLowerCase(), q.text("password"), q.ip));
        r.get("/products", q -> db.query("SELECT * FROM products ORDER BY price_minor"));
        r.get("/cart", q -> db.query("SELECT c.product_id,c.quantity,p.name,p.price_minor,p.icon FROM cart_items c "
                + "JOIN products p ON p.id=c.product_id WHERE c.user_id=?::uuid ORDER BY p.name", user(q)));
        r.put("/cart/{product}", q -> {
            String u = user(q);
            long quantity = q.integer("quantity");
            if (quantity < 1 || quantity > 10) throw ApiException.invalid("quantity must be 1..10");
            if (db.one("SELECT 1 AS x FROM products WHERE id=?", q.param("product")) == null) throw ApiException.notFound();
            db.exec("INSERT INTO cart_items(user_id,product_id,quantity) VALUES(?::uuid,?,?) "
                    + "ON CONFLICT (user_id,product_id) DO UPDATE SET quantity=EXCLUDED.quantity", u, q.param("product"), (int) quantity);
            return Json.map("saved", true);
        });
        r.delete("/cart/{product}", q -> {
            db.exec("DELETE FROM cart_items WHERE user_id=?::uuid AND product_id=?", user(q), q.param("product"));
            return Json.map("removed", true);
        });
        r.post("/orders", q -> {
            String u = user(q), id = "order_" + Crypto.token("").substring(0, 20);
            db.tx(tx -> {
                // Locking the cart stops a double click from creating two orders.
                List<Row> cart = tx.query("SELECT c.product_id,c.quantity,p.name,p.price_minor FROM cart_items c "
                        + "JOIN products p ON p.id=c.product_id WHERE c.user_id=?::uuid FOR UPDATE OF c", u);
                if (cart.isEmpty()) throw ApiException.invalid("cart is empty");
                long total = 0;
                for (Row i : cart) total = Math.addExact(total, Math.multiplyExact(i.num("price_minor"), i.num("quantity")));
                tx.exec("INSERT INTO orders(id,user_id,total_minor,currency,status) VALUES(?,?::uuid,?,'INR','PENDING_PAYMENT')", id, u, total);
                for (Row i : cart)
                    tx.exec("INSERT INTO order_items(order_id,product_id,name,price_minor,quantity) VALUES(?,?,?,?,?)",
                            id, i.str("product_id"), i.str("name"), i.num("price_minor"), (int) i.num("quantity"));
                tx.exec("DELETE FROM cart_items WHERE user_id=?::uuid", u);
                return null;
            });
            return detail(order(u, id));
        });
        r.get("/orders", q -> db.query("SELECT id,total_minor,currency,status,created_at FROM orders WHERE user_id=?::uuid "
                + "ORDER BY created_at DESC LIMIT 100", user(q)));
        r.get("/orders/{id}", q -> {
            String u = user(q);
            Row o = order(u, q.param("id"));
            if (!o.str("status").equals("REFUNDED")) {
                try { sync(o); } catch (ApiException e) { System.err.println("sync skipped: " + e.getMessage()); }
            }
            return detail(order(u, q.param("id")));
        });
        r.post("/orders/{id}/checkout", q -> {
            String u = user(q);
            Row o = order(u, q.param("id"));
            if (!o.str("status").equals("PENDING_PAYMENT")) throw ApiException.conflict("order is not awaiting payment");
            long attempt = o.num("attempt");
            if (o.str("payment_id") != null) {
                Object status = paygrid("GET", "/v1/payments/" + o.str("payment_id"), null, null).get("status");
                if ("FAILED".equals(status) || "BLOCKED".equals(status) || "CANCELLED".equals(status)) attempt++;
                else if (!"CREATED".equals(status)) {
                    sync(o);
                    throw ApiException.conflict("payment is " + status + "; wait for it to finish");
                }
            }
            Map<String, Object> p = paygrid("POST", "/v1/payments", Json.map("amount_minor", o.num("total_minor"),
                    "currency", o.str("currency"), "order_id", o.str("id"), "payment_method", "mock_bank"),
                    o.str("id") + ":" + attempt);
            db.exec("UPDATE orders SET payment_id=?, session_id=?, attempt=? WHERE id=?",
                    p.get("payment_id"), p.get("session_id"), (int) attempt, o.str("id"));
            return Json.map("payment_session_id", p.get("session_id"), "publishable_key", publishableKey);
        });
        r.post("/orders/{id}/refund", q -> {
            String u = user(q);
            Row o = order(u, q.param("id"));
            if (!o.str("status").equals("PAID")) throw ApiException.conflict("only paid orders can be refunded");
            Map<String, Object> refund = paygrid("POST", "/v1/refunds",
                    Json.map("payment_id", o.str("payment_id"), "amount_minor", o.num("total_minor")), o.str("id") + ":refund");
            db.exec("INSERT INTO refund_requests(order_id,refund_id,status) VALUES(?,?,?) "
                    + "ON CONFLICT (order_id) DO UPDATE SET status=EXCLUDED.status",
                    o.str("id"), refund.get("refund_id"), refund.get("status"));
            sync(o);
            return Json.map("refund_id", refund.get("refund_id"), "status", refund.get("status"));
        });
        r.post("/webhooks/paygrid", this::webhook);
        return r;
    }
}
