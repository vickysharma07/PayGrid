package com.paygrid.platform;

import com.paygrid.kit.Json;
import java.util.*;

/** Weighted provider ranking plus a per-provider circuit breaker. Metrics are in memory. */
final class ProviderRouter {
    static final List<String> PROVIDERS = List.of("ATLAS", "NOVA", "VERTEX");
    /** Simulated fees in basis points. These are not real provider prices. */
    static final Map<String, Integer> FEES = Map.of("NOVA", 120, "VERTEX", 100, "ATLAS", 140);
    private static final int WINDOW = 20, MIN_SAMPLES = 5, TRIP_AFTER = 3;
    private final long openMillis;

    ProviderRouter(long openMillis) { this.openMillis = openMillis; }

    private static final class Stats {
        final Deque<long[]> samples = new ArrayDeque<>();
        int consecutiveFailures;
        long openedAt;
        boolean probing;
    }

    private final Map<String, Stats> stats = new HashMap<>();

    private Stats of(String p) { return stats.computeIfAbsent(p, k -> new Stats()); }

    private String state(Stats s) {
        if (s.openedAt == 0) return "CLOSED";
        return System.currentTimeMillis() - s.openedAt < openMillis ? "OPEN" : "HALF_OPEN";
    }

    /** True if a call may be made now. In HALF_OPEN only a single probe is let through. */
    synchronized boolean acquire(String provider) {
        Stats s = of(provider);
        String state = state(s);
        if (state.equals("CLOSED")) return true;
        if (state.equals("OPEN") || s.probing) return false;
        s.probing = true;
        return true;
    }

    synchronized void record(String provider, boolean healthy, long latencyMillis) {
        Stats s = of(provider);
        s.probing = false;
        s.samples.addLast(new long[] {healthy ? 1 : 0, latencyMillis});
        if (s.samples.size() > WINDOW) s.samples.removeFirst();
        if (healthy) { s.consecutiveFailures = 0; s.openedAt = 0; }
        else if (++s.consecutiveFailures >= TRIP_AFTER) s.openedAt = System.currentTimeMillis();
    }

    private double success(Stats s) {
        return s.samples.size() < MIN_SAMPLES ? 1.0 : s.samples.stream().mapToLong(x -> x[0]).average().orElse(1.0);
    }

    private double latency(Stats s) { return s.samples.stream().mapToLong(x -> x[1]).average().orElse(0); }

    /**
     * Only accounts on the shared RAIL can be routed to any bank. A bank-specific account has exactly
     * one eligible provider, so there is no failover for it.
     */
    static List<String> eligible(String account, Collection<String> enabled) {
        String home = account.startsWith("NOVA-") ? "NOVA" : account.startsWith("VRTX-") ? "VERTEX"
                : account.startsWith("ATLS-") ? "ATLAS" : null;
        return PROVIDERS.stream().filter(enabled::contains)
                .filter(p -> account.startsWith("RAIL-") || p.equals(home)).toList();
    }

    synchronized List<String> rank(List<String> candidates, long wSuccess, long wFee, long wLatency) {
        Map<String, Double> score = new HashMap<>();
        int maxFee = Collections.max(FEES.values());
        for (String p : candidates) {
            Stats s = of(p);
            score.put(p, wSuccess * success(s) + wFee * (1 - (double) FEES.get(p) / maxFee)
                    + wLatency * (1 - Math.min(latency(s), 5000) / 5000));
        }
        return candidates.stream().filter(p -> !state(of(p)).equals("OPEN"))
                .sorted(Comparator.<String>comparingDouble(p -> -score.get(p)).thenComparing(p -> p)).toList();
    }

    synchronized List<Map<String, Object>> snapshot() {
        return PROVIDERS.stream().map(p -> {
            Stats s = of(p);
            return Json.map("provider", p, "circuit", state(s), "samples", s.samples.size(),
                    "success_rate", s.samples.isEmpty() ? null : s.samples.stream().mapToLong(x -> x[0]).average().orElse(0),
                    "avg_latency_ms", s.samples.isEmpty() ? null : Math.round(latency(s)), "simulated_fee_bps", FEES.get(p));
        }).toList();
    }
}
