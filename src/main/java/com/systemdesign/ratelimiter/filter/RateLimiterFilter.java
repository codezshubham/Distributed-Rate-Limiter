package com.systemdesign.ratelimiter.filter;

import com.systemdesign.ratelimiter.config.RateLimiterProperties;
import com.systemdesign.ratelimiter.dto.RateLimitErrorResponse;
import com.systemdesign.ratelimiter.dto.RateLimitOutcome;
import com.systemdesign.ratelimiter.metrics.RateLimitMetrics;
import com.systemdesign.ratelimiter.model.RateLimitContext;
import com.systemdesign.ratelimiter.resolver.ClientRequestContextResolver;
import com.systemdesign.ratelimiter.service.RateLimiterService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;

@Component
public class RateLimiterFilter extends OncePerRequestFilter {

    private final RateLimiterProperties properties;
    private final ClientRequestContextResolver clientRequestContextResolver;
    private final RateLimiterService rateLimiterService;
    private final RateLimitMetrics rateLimitMetrics;
    private final ObjectMapper objectMapper;

    public RateLimiterFilter(
            RateLimiterProperties properties,
            ClientRequestContextResolver clientRequestContextResolver,
            RateLimiterService rateLimiterService,
            RateLimitMetrics rateLimitMetrics,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.clientRequestContextResolver = clientRequestContextResolver;
        this.rateLimiterService = rateLimiterService;
        this.rateLimitMetrics = rateLimitMetrics;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (!properties.isEnabled()) {
            filterChain.doFilter(request, response);
            return;
        }

        RateLimitContext context = clientRequestContextResolver.resolve(
                request,
                SecurityContextHolder.getContext().getAuthentication()
        );
        rateLimitMetrics.total(context.endpoint());
        RateLimitOutcome outcome = rateLimiterService.evaluate(context);

        if (outcome.matched()) {
            response.setHeader("X-RateLimit-Limit", String.valueOf(outcome.limit()));
            response.setHeader("X-RateLimit-Remaining", String.valueOf(outcome.remaining()));
            response.setHeader("X-RateLimit-Reset", String.valueOf(outcome.resetEpochSeconds()));
            if (outcome.ruleName() != null) {
                response.setHeader("X-RateLimit-Rule", outcome.ruleName());
            }
            if (outcome.failOpenApplied()) {
                response.setHeader("X-RateLimit-Policy", "fail-open");
            }
        }

        if (!outcome.allowed()) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setHeader("Retry-After", String.valueOf(outcome.retryAfterSeconds()));
            objectMapper.writeValue(response.getWriter(), new RateLimitErrorResponse(
                    false,
                    "Too many requests",
                    outcome.retryAfterSeconds()
            ));
            return;
        }

        filterChain.doFilter(request, response);
    }
}
