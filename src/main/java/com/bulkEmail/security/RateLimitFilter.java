package com.bulkEmail.security;

import com.bulkEmail.config.AppProperties;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-client-IP rate limiting (in-memory, per instance). For multi-instance deployments put an
 * API gateway / shared limiter in front; this protects each node from brute-force and abuse.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {
    private static final int MAX_TRACKED_CLIENTS = 50_000;
    private final RateLimiterConfig loginCfg;
    private final RateLimiterConfig apiCfg;
    private final Map<String, RateLimiter> limiters = new ConcurrentHashMap<>();

    public RateLimitFilter(AppProperties props) {
        this.loginCfg = RateLimiterConfig.custom().limitForPeriod(props.rateLimit().loginPerMinute())
                .limitRefreshPeriod(Duration.ofMinutes(1)).timeoutDuration(Duration.ZERO).build();
        this.apiCfg = RateLimiterConfig.custom().limitForPeriod(props.rateLimit().apiPerMinute())
                .limitRefreshPeriod(Duration.ofMinutes(1)).timeoutDuration(Duration.ZERO).build();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean sensitive = request.getRequestURI().startsWith("/api/v1/auth/login")
                || request.getRequestURI().startsWith("/api/v1/auth/forgot-password")
                || request.getRequestURI().startsWith("/api/v1/auth/reset-password");
        String key = (sensitive ? "auth:" : "api:") + request.getRemoteAddr();
        if (limiters.size() > MAX_TRACKED_CLIENTS) {
            limiters.clear();
        }
        RateLimiter limiter = limiters.computeIfAbsent(key, k -> RateLimiter.of(k, sensitive ? loginCfg : apiCfg));
        if (!limiter.acquirePermission()) {
            response.setStatus(429);
            response.setContentType("application/json");
            response.getWriter().write("{\"success\":false,\"message\":\"Too many requests\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
