package com.systemdesign.ratelimiter.resolver;

import com.systemdesign.ratelimiter.model.RateLimitContext;
import com.systemdesign.ratelimiter.model.RateLimitRule;
import com.systemdesign.ratelimiter.model.TargetType;
import com.systemdesign.ratelimiter.repository.RateLimitRuleRepository;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

@Component
public class RateLimitRuleResolver {

    private final RateLimitRuleRepository repository;

    public RateLimitRuleResolver(RateLimitRuleRepository repository) {
        this.repository = repository;
    }
    //This file decides:
    //Current request ke liye kaunsa rule match hoga?
    //It uses RateLimitContext and compares it with rules stored in DB.

    public List<RateLimitRule> resolve(RateLimitContext context) {
        return repository.findByActiveTrueOrderByCreatedAtAsc()
                .stream()
                .filter(rule -> matches(rule, context))
                .sorted(Comparator
                        .comparingInt((RateLimitRule rule) -> priority(rule.getTargetType()))
                        .thenComparing(rule -> rule.getEndpoint() == null ? 1 : 0)
                        .thenComparing(RateLimitRule::getId))
                .toList();
    }

    /*
ClientRequestContextResolver identifies the request,
RateLimitContext stores that identity,
TargetType defines rate limit basis,
and RateLimitRuleResolver finds which database rules apply to that request.
    */
    private boolean matches(RateLimitRule rule, RateLimitContext context) {
        if (rule.getEndpoint() != null && !matchesEndpoint(rule.getEndpoint(), context.endpoint())) {
            return false;
        }

        return switch (rule.getTargetType()) {
            case ENDPOINT -> matchesEndpoint(rule.getTargetValue(), context.endpoint());
            case IP -> "*".equals(rule.getTargetValue()) || rule.getTargetValue().equals(context.clientIp());
            case USER -> context.userId() != null && rule.getTargetValue().equals(context.userId());
            case API_KEY -> context.apiKey() != null && rule.getTargetValue().equals(context.apiKey());
        };
    }

    private boolean matchesEndpoint(String configuredEndpoint, String requestEndpoint) {
        return configuredEndpoint.equals(requestEndpoint)
                || requestEndpoint.startsWith(configuredEndpoint + "/");
    }

    private int priority(TargetType targetType) {
        return switch (targetType) {
            case ENDPOINT -> 0;
            case API_KEY -> 1;
            case USER -> 2;
            case IP -> 3;
        };
    }
}

/*
In my rate limiter project, after the request reaches the filter, I first build a RateLimitContext to identify the request. This context contains client IP, user ID, 
API key, endpoint, and HTTP method. The client IP is resolved using ClientIdentifierResolver, which first checks the X-Forwarded-For header for proxy/load-balancer 
scenarios and falls back to request.getRemoteAddr(). Then ClientRequestContextResolver extracts X-User-Id, X-API-Key, authenticated user information, request URI, 
and method to create the context. Based on this context, RateLimitRuleResolver fetches active rules from the database and matches them by target type such as IP, 
USER, API_KEY, or ENDPOINT. It also sorts matching rules by priority, where endpoint-specific rules get higher priority than generic IP rules. This allows the 
system to apply the most relevant rate-limit rule for each request.
*/