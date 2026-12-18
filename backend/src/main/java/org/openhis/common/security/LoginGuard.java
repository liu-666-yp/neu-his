// Codex 辅助实现。教学单进程限流，先预留额度，避免并发登录同时越过上限。
package org.openhis.common.security;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

final class LoginGuard {
    private static final int MAX_KEYS = 2048;
    private static final int WINDOW_SECONDS = 60;
    private final Map<String, Window> windows = new HashMap<>();

    private record Window(Instant end, int count) {}

    synchronized void reserve(String account, String address, Instant now) {
        windows.values().removeIf(window -> !now.isBefore(window.end()));
        increment("ip:" + address, now, 30);
        increment("user:" + account, now, 5);
    }

    private void increment(String key, Instant now, int limit) {
        Window window = windows.get(key);
        if (window == null && windows.size() < MAX_KEYS) {
            window = new Window(now.plusSeconds(WINDOW_SECONDS), 0);
        }
        if (window == null || window.count() >= limit) {
            throw new ApiProblem(429, "LOGIN_LIMIT", "操作过于频繁，请稍后再试");
        }
        windows.put(key, new Window(window.end(), window.count() + 1));
    }

    synchronized void success(String account, String address) {
        windows.remove("user:" + account);
        String key = "ip:" + address;
        windows.computeIfPresent(key, (ignored, window) -> new Window(window.end(), window.count() - 1));
    }
}
