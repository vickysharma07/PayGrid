package com.paygrid.kit;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class Router {
    @FunctionalInterface public interface Handler { Object handle(Req r) throws Exception; }
    public record Res(int status, Map<String, String> headers, String body) {}
    private record Route(String method, String[] parts, Handler handler) {}

    private final List<Route> routes = new ArrayList<>();
    private final Set<String> origins;
    private final int perMinute;
    private final Map<String, int[]> hits = new ConcurrentHashMap<>();
    private volatile long window;

    public Router(String corsOrigins, int requestsPerMinute) {
        this.origins = new HashSet<>(Arrays.asList(corsOrigins.split("\\s*,\\s*")));
        this.perMinute = requestsPerMinute;
    }

    public Router get(String p, Handler h) { return add("GET", p, h); }
    public Router post(String p, Handler h) { return add("POST", p, h); }
    public Router put(String p, Handler h) { return add("PUT", p, h); }
    public Router delete(String p, Handler h) { return add("DELETE", p, h); }

    private Router add(String method, String path, Handler h) {
        routes.add(new Route(method, path.split("/"), h));
        return this;
    }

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
        String correlation = Optional.ofNullable(r.header("x-correlation-id"))
                .filter(s -> s.matches("[A-Za-z0-9-]{8,64}")).orElse(UUID.randomUUID().toString());
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/json");
        h.put("X-Correlation-Id", correlation);
        h.put("X-Sandbox-Mode", "test");
        h.put("Cache-Control", "no-store");
        String origin = r.header("origin");
        if (origin != null && origins.contains(origin)) {
            h.put("Access-Control-Allow-Origin", origin);
            h.put("Access-Control-Allow-Headers", "Authorization, Content-Type, Idempotency-Key, X-Checkout-Token");
            h.put("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
            h.put("Vary", "Origin");
        }
        try {
            if (r.method.equals("OPTIONS")) return new Res(204, h, "");
            if (r.method.equals("GET") && r.path.equals("/health")) return new Res(200, h, "{\"status\":\"UP\"}");
            if (limited(r.ip)) throw new ApiException(429, "rate_limited", "Too many requests");
            if (r.rawBody != null && r.rawBody.length() > 100_000) throw new ApiException(413, "too_large", "Body too large");
            String[] path = r.path.split("/");
            for (Route route : routes) {
                if (!route.method.equals(r.method)) continue;
                Map<String, String> params = match(route.parts, path);
                if (params == null) continue;
                r.params = params;
                return new Res(200, h, Json.write(route.handler.handle(r)));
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
