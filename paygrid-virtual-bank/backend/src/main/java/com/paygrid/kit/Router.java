package com.paygrid.kit;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;

public final class Router {
    @FunctionalInterface public interface Handler { Object handle(Req r) throws Exception; }
    public record Res(int status, Map<String, String> headers, String body) {}
    /** A non-JSON body, for example CSV or Prometheus text. */
    public record Raw(String contentType, String body) {}
    private record Route(String method, String pattern, String[] parts, Handler handler) {}

    private final List<Route> routes = new ArrayList<>();
    private final Set<String> origins;
    private final int perMinute;
    private final Map<String, int[]> hits = new ConcurrentHashMap<>();
    private volatile long window;

    private final Map<String, LongAdder> requests = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> nanos = new ConcurrentHashMap<>();
    private volatile String service = "app";

    public Router(String corsOrigins, int requestsPerMinute) {
        this.origins = new HashSet<>(Arrays.asList(corsOrigins.split("\\s*,\\s*")));
        this.perMinute = requestsPerMinute;
    }

    public Router get(String p, Handler h) { return add("GET", p, h); }
    public Router post(String p, Handler h) { return add("POST", p, h); }
    public Router put(String p, Handler h) { return add("PUT", p, h); }
    public Router delete(String p, Handler h) { return add("DELETE", p, h); }

    private Router add(String method, String path, Handler h) {
        routes.add(new Route(method, path, path.split("/"), h));
        return this;
    }

    /** Every served "METHOD /pattern", including /health. Used to keep the API description honest. */
    public List<String> routes() {
        List<String> out = new ArrayList<>(routes.stream().map(r -> r.method + " " + r.pattern).toList());
        out.add("GET /health");
        return out;
    }

    /** Adds GET /metrics in Prometheus text format. A non-empty token makes it require "Authorization: Bearer token". */
    public Router metrics(String serviceName, String token, Supplier<String> extra) {
        this.service = serviceName;
        return get("/metrics", q -> {
            if (token != null && !token.isBlank() && !Crypto.same("Bearer " + token, q.header("authorization")))
                throw ApiException.unauthorized();
            String more;
            try { more = extra.get(); } catch (RuntimeException e) { more = "# extra metrics unavailable\n"; }
            return new Raw("text/plain; version=0.0.4; charset=utf-8", render() + more);
        });
    }

    private String render() {
        StringBuilder b = new StringBuilder("# HELP http_requests_total HTTP requests handled.\n# TYPE http_requests_total counter\n");
        new TreeMap<>(requests).forEach((k, v) -> {
            String[] p = k.split("\u0000");
            b.append("http_requests_total{service=\"").append(esc(service)).append("\",method=\"").append(p[0])
                    .append("\",route=\"").append(esc(p[1])).append("\",status=\"").append(p[2]).append("\"} ").append(v.sum()).append('\n');
        });
        b.append("# HELP http_request_duration_seconds Time spent handling requests.\n# TYPE http_request_duration_seconds summary\n");
        new TreeMap<>(nanos).forEach((k, v) -> {
            String[] p = k.split("\u0000");
            String labels = "service=\"" + esc(service) + "\",method=\"" + p[0] + "\",route=\"" + esc(p[1]) + "\"";
            b.append("http_request_duration_seconds_sum{").append(labels).append("} ").append(v.sum() / 1e9).append('\n');
            b.append("http_request_duration_seconds_count{").append(labels).append("} ")
                    .append(requests.entrySet().stream().filter(e -> e.getKey().startsWith(p[0] + "\u0000" + p[1] + "\u0000"))
                            .mapToLong(e -> e.getValue().sum()).sum()).append('\n');
        });
        return b.toString();
    }

    /** Escapes a Prometheus label value. */
    public static String esc(String s) { return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n"); }

    private static Map<String, String> match(String[] pattern, String[] path) {
        if (pattern.length != path.length) return null;
        Map<String, String> params = new HashMap<>();
        for (int i = 0; i < pattern.length; i++) {
            if (pattern[i].startsWith("{")) params.put(pattern[i].substring(1, pattern[i].length() - 1), path[i]);
            else if (!pattern[i].equals(path[i])) return null;
        }
        return params;
    }

    private boolean limited(String ip) {
        long now = System.currentTimeMillis() / 60_000;
        if (now != window) { window = now; hits.clear(); }
        int[] n = hits.computeIfAbsent(ip, k -> new int[1]);
        synchronized (n) { return ++n[0] > perMinute; }
    }

    public Res handle(Req r) {
        long started = System.nanoTime();
        String correlation = Optional.ofNullable(r.header("x-correlation-id"))
                .filter(s -> s.matches("[A-Za-z0-9-]{8,64}")).orElse(UUID.randomUUID().toString());
        String[] route = {"unmatched"};
        Res res = dispatch(r, correlation, route);
        long took = System.nanoTime() - started;
        requests.computeIfAbsent(r.method + "\u0000" + route[0] + "\u0000" + res.status(), k -> new LongAdder()).increment();
        nanos.computeIfAbsent(r.method + "\u0000" + route[0], k -> new LongAdder()).add(took);
        if (!Set.of("/health", "/ready", "/metrics").contains(route[0]))
            System.out.println(Json.write(Json.map("ts", Instant.now().toString(), "level", res.status() >= 500 ? "error" : "info",
                    "service", service, "correlation_id", correlation, "method", r.method, "route", route[0],
                    "status", res.status(), "ms", took / 1_000_000)));
        return res;
    }

    private Res dispatch(Req r, String correlation, String[] routeName) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/json");
        h.put("X-Correlation-Id", correlation);
        h.put("X-Sandbox-Mode", "test");
        h.put("Cache-Control", "no-store");
        h.put("X-Content-Type-Options", "nosniff");
        h.put("Referrer-Policy", "no-referrer");
        h.put("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
        String origin = r.header("origin");
        if (origin != null && origins.contains(origin)) {
            h.put("Access-Control-Allow-Origin", origin);
            h.put("Access-Control-Allow-Headers", "Authorization, Content-Type, Idempotency-Key, X-Checkout-Token");
            h.put("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
            h.put("Vary", "Origin");
        }
        try {
            if (r.method.equals("OPTIONS")) { routeName[0] = "preflight"; return new Res(204, h, ""); }
            if (r.method.equals("GET") && r.path.equals("/health")) { routeName[0] = "/health"; return new Res(200, h, "{\"status\":\"UP\"}"); }
            if (limited(r.ip)) { routeName[0] = "rate_limited"; throw new ApiException(429, "rate_limited", "Too many requests"); }
            if (r.rawBody != null && r.rawBody.length() > 100_000) throw new ApiException(413, "too_large", "Body too large");
            String[] path = r.path.split("/");
            for (Route route : routes) {
                if (!route.method.equals(r.method)) continue;
                Map<String, String> params = match(route.parts, path);
                if (params == null) continue;
                routeName[0] = route.pattern;
                r.params = params;
                Object out = route.handler.handle(r);
                if (out instanceof Raw raw) {
                    h.put("Content-Type", raw.contentType());
                    return new Res(200, h, raw.body());
                }
                return new Res(200, h, Json.write(out));
            }
            throw ApiException.notFound();
        } catch (ApiException e) {
            return error(e.status, h, e.code, e.getMessage(), correlation);
        } catch (Exception e) {
            // Log type and message only; request bodies and headers may contain secrets.
            System.err.println("ERROR correlation=" + correlation + " " + r.method + " " + r.path + " " + e);
            return error(500, h, "internal_error", "Unexpected error", correlation);
        }
    }

    private Res error(int status, Map<String, String> h, String code, String message, String correlation) {
        return new Res(status, h, Json.write(Json.map("error",
                Json.map("code", code, "message", message, "correlation_id", correlation))));
    }
}
