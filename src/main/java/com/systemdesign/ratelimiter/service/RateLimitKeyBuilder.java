package com.systemdesign.ratelimiter.service;

import com.systemdesign.ratelimiter.model.RateLimitContext;
import com.systemdesign.ratelimiter.model.RateLimitRule;
import org.springframework.stereotype.Component;

@Component
public class RateLimitKeyBuilder {

    /*
    This file builds the unique key used for storing rate-limit state.
It creates keys like:
rate_limit:token_bucket:rule:4:endpoint:_api_search:_api_search
    */
    public String build(String algorithmKey, RateLimitRule rule, RateLimitContext context) {
        String ruleId = rule.getId() == null ? sanitize(rule.getName()) : String.valueOf(rule.getId());
        String scope = rule.getEndpoint() == null ? "all" : rule.getEndpoint();
        return "rate_limit:%s:rule:%s:%s:%s:%s".formatted(
                algorithmKey,
                sanitize(ruleId),
                rule.getTargetType().name().toLowerCase(),
                sanitize(resolveSubject(rule, context)),
                sanitize(scope)
        );
    }

    private String resolveSubject(RateLimitRule rule, RateLimitContext context) {
        return switch (rule.getTargetType()) {
            case IP -> context.clientIp();
            case USER -> context.userId();
            case API_KEY -> context.apiKey();
            case ENDPOINT -> context.endpoint();
        };
    }

    private String sanitize(String value) {
        return value == null ? "unknown" : value.replace(":", "_");
    }
}
