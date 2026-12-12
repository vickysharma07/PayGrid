package com.paygrid.kit;

import java.util.Map;

/** One HTTP request, independent of the web server that received it. Header names are lower-case. */
public final class Req {
    public final String method, path, rawBody, ip;
    public final Map<String, String> query, headers;
    public Map<String, String> params = Map.of();
    private Map<String, Object> json;

    public Req(String method, String path, Map<String, String> query, Map<String, String> headers, String rawBody, String ip) {
        this.method = method;
        this.path = path;
        this.query = query;
        this.headers = headers;
        this.rawBody = rawBody;
        this.ip = ip;
    }

    public String header(String name) { return headers.get(name.toLowerCase()); }
    public String param(String name) { return params.get(name); }

    public String bearer() {
        String h = header("authorization");
        return h != null && h.startsWith("Bearer ") ? h.substring(7).trim() : null;
    }

    public Map<String, Object> body() {
        if (json == null) json = Json.read(rawBody);
        return json;
    }

    public String text(String field) {
        Object v = body().get(field);
        if (!(v instanceof String s) || s.isBlank() || s.length() > 500) throw ApiException.invalid(field + " is required");
        return s.trim();
    }

    public String optText(String field) { return body().get(field) instanceof String s && !s.isBlank() ? s.trim() : null; }

    /** Integer only: decimals, strings and out-of-range values are rejected, so money is never a float. */
    public long integer(String field) {
        Object v = body().get(field);
        if (v instanceof Integer i) return i;
        if (v instanceof Long l) return l;
        throw ApiException.invalid(field + " must be a whole number");
    }

    public long amount(String field) {
        long a = integer(field);
        if (a <= 0 || a > 1_000_000_000L) throw ApiException.invalid(field + " must be between 1 and 1000000000 minor units");
        return a;
    }

    public boolean flag(String field) {
        if (body().get(field) instanceof Boolean b) return b;
        throw ApiException.invalid(field + " must be true or false");
    }

    public int queryInt(String name, int def, int max) {
        try { return Math.max(0, Math.min(max, Integer.parseInt(query.getOrDefault(name, String.valueOf(def))))); }
        catch (NumberFormatException e) { return def; }
    }
}
