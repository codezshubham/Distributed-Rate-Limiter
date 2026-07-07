package com.systemdesign.ratelimiter.service;

import com.systemdesign.ratelimiter.config.RateLimiterProperties;
import com.systemdesign.ratelimiter.dto.RateLimitOutcome;
import com.systemdesign.ratelimiter.metrics.RateLimitMetrics;
import com.systemdesign.ratelimiter.model.RateLimitContext;
import com.systemdesign.ratelimiter.model.RateLimitRule;
import com.systemdesign.ratelimiter.resolver.RateLimitRuleResolver;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class DefaultRateLimiterService implements RateLimiterService {

    private final RateLimiterProperties properties;
    private final RateLimitRuleResolver ruleResolver;
    private final List<RateLimitAlgorithmHandler> algorithmHandlers;
    private final RateLimitMetrics metrics;

    public DefaultRateLimiterService(
            RateLimiterProperties properties,
            RateLimitRuleResolver ruleResolver,
            List<RateLimitAlgorithmHandler> algorithmHandlers,
            RateLimitMetrics metrics
    ) {
        this.properties = properties;
        this.ruleResolver = ruleResolver;
        this.algorithmHandlers = algorithmHandlers;
        this.metrics = metrics;
    }

    @Override
    public RateLimitOutcome evaluate(RateLimitContext context) {
        if (!properties.isEnabled()) {
            return new RateLimitOutcome(false, true, false, null, null, 0, 0, 0, 0);
        }

        var sample = metrics.startSample();
        try {
            List<RateLimitRule> rules = ruleResolver.resolve(context);
            if (rules.isEmpty()) {
                return new RateLimitOutcome(false, true, false, null, null, 0, 0, 0, 0);
            }

            RateLimitOutcome primaryAllowed = null;
            for (RateLimitRule rule : rules) {
                RateLimitOutcome outcome;
                try {
                    outcome = algorithmFor(rule).evaluate(rule, context);
                } catch (DataAccessException exception) {
                    metrics.redisError(context.endpoint());
                    boolean allow = !rule.isSensitive() && properties.isDefaultFailOpen();
                    return new RateLimitOutcome(
                            true,
                            allow,
                            allow,
                            rule.getName(),
                            rule.getAlgorithm().name(),
                            rule.getLimitCount(),
                            0,
                            0,
                            allow ? 0 : 60
                    );
                }
                if (!outcome.allowed()) {
                    metrics.blocked(context.endpoint(), rule.getName());
                    return outcome;
                }
                if (primaryAllowed == null) {
                    primaryAllowed = outcome;
                }
            }

            metrics.allowed(context.endpoint(), primaryAllowed.ruleName());
            return primaryAllowed;
        } finally {
            metrics.stopSample(sample, context.endpoint());
        }
    }

    private RateLimitAlgorithmHandler algorithmFor(RateLimitRule rule) {
        return algorithmHandlers.stream()
                .filter(handler -> handler.supports(rule))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No handler for " + rule.getAlgorithm()));
    }
}
