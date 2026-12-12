package com.dineflex.dineflex.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Component
@org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE + 20)
public class RequestLimits extends OncePerRequestFilter {
    private final Map<String, Integer> buckets = new HashMap<>();
    private long window = minute();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getServletPath();
        boolean post = "POST".equals(request.getMethod());
        boolean login = path.equals("/login") && post;
        boolean publicAction = path.startsWith("/r/") || path.startsWith("/api/public/") || path.equals("/live");
        if ((login || publicAction) && !allow(request.getRemoteAddr(), login ? "login" : post ? "write" : "read",
                login ? 15 : post ? 25 : 180)) {
            response.setHeader("Retry-After", "60");
            response.sendError(429, "Too many requests. Try again shortly.");
            return;
        }
        chain.doFilter(request, response);
    }

    private synchronized boolean allow(String address, String group, int limit) {
        long now = minute();
        if (now != window) {
            window = now;
            buckets.clear();
        }
        String key = address + ":" + group;
        if (!buckets.containsKey(key) && buckets.size() >= 20_000) return false;
        return buckets.merge(key, 1, (previous, increment) -> Math.min(limit + 1, previous + increment)) <= limit;
    }

    private static long minute() { return TimeUnit.NANOSECONDS.toMinutes(System.nanoTime()); }
}
