package com.paygrid.kit;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Temporary lockout after repeated failed sign-ins. In memory, so it is per process and resets on restart.
 * Callers key it by "email|ip": one client cannot lock a victim out from another address.
 */
public final class LoginGuard {
    private record State(int fails, long firstAt, long lockedUntil) {}

    private final int maxFailures;
    private final long windowMillis, lockMillis;
    private final Map<String, State> states = new ConcurrentHashMap<>();

    public LoginGuard(int maxFailures, long windowMillis, long lockMillis) {
        this.maxFailures = maxFailures;
        this.windowMillis = windowMillis;
        this.lockMillis = lockMillis;
    }

    /** Throws 429 while the key is locked. */
    public void check(String key) {
        State s = states.get(key);
        if (s == null || s.lockedUntil == 0) return;
        long left = s.lockedUntil - System.currentTimeMillis();
        if (left > 0) throw new ApiException(429, "too_many_attempts",
                "Too many failed attempts. Try again in " + Math.max(1, (left + 59_999) / 60_000) + " minute(s).");
        states.remove(key, s);
    }

    public void failure(String key) {
        long now = System.currentTimeMillis();
        if (states.size() > 10_000) states.values().removeIf(s -> now - s.firstAt > windowMillis && s.lockedUntil < now);
        states.compute(key, (k, s) -> {
            if (s == null || now - s.firstAt > windowMillis) return new State(1, now, 0);
            int fails = s.fails + 1;
            return new State(fails, s.firstAt, fails >= maxFailures ? now + lockMillis : 0);
        });
    }

    public void success(String key) { states.remove(key); }
}
