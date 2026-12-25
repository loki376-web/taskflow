package com.example.taskflow.common.security;

import com.example.taskflow.common.exception.GlobalExceptionHandler;
import com.example.taskflow.common.tenant.TenantContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Fixed-window Redis rate limiter protecting auth endpoints (by client IP) and API endpoints (by tenant/IP).
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final String KEY_PREFIX = "ratelimit:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final long authRequestsPerMinute;
    private final long apiRequestsPerMinute;

    public RateLimitFilter(StringRedisTemplate redisTemplate,
                           ObjectMapper objectMapper,
                           @Value("${app.rate-limit.enabled:true}") boolean enabled,
                           @Value("${app.rate-limit.auth-requests-per-minute:30}") long authRequestsPerMinute,
                           @Value("${app.rate-limit.api-requests-per-minute:120}") long apiRequestsPerMinute) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.authRequestsPerMinute = authRequestsPerMinute;
        this.apiRequestsPerMinute = apiRequestsPerMinute;
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        if (!enabled) {
            return true;
        }
        String path = request.getRequestURI();
        return !path.startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        boolean isAuthEndpoint = path.startsWith("/api/v1/auth/");
        long limit = isAuthEndpoint ? authRequestsPerMinute : apiRequestsPerMinute;
        long minuteBucket = Instant.now().getEpochSecond() / 60;

        String subject = resolveSubject(isAuthEndpoint, request);
        String key = KEY_PREFIX + (isAuthEndpoint ? "auth:" : "api:") + subject + ":" + minuteBucket;

        try {
            Long count = redisTemplate.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redisTemplate.expire(key, Duration.ofSeconds(65));
            }
            if (count != null && count > limit) {
                response.setHeader("Retry-After", "60");
                response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                ProblemDetail problem = GlobalExceptionHandler.buildProblem(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "RATE_LIMIT_EXCEEDED",
                        "Too many requests. Please try again later.",
                        request
                );
                objectMapper.writeValue(response.getOutputStream(), problem);
                return;
            }
        } catch (RuntimeException ex) {
            // Fail open on transient Redis unavailability so healthy traffic is not black-holed
            log.warn("Rate limiter skipped due to Redis error: {}", ex.getMessage());
        }

        filterChain.doFilter(request, response);
    }

    private String resolveSubject(boolean isAuthEndpoint, HttpServletRequest request) {
        if (!isAuthEndpoint) {
            UUID tenantId = TenantContext.getTenantId();
            if (tenantId != null) {
                return tenantId.toString();
            }
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
