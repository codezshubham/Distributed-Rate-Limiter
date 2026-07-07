package com.systemdesign.ratelimiter.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

@Component
public class RateLimitMetrics {

    private final MeterRegistry meterRegistry;

    public RateLimitMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    public void total(String endpoint) {
        meterRegistry.counter("total_requests", "endpoint", endpoint).increment();
    }

    public void allowed(String endpoint, String ruleName) {
        meterRegistry.counter("allowed_requests", "endpoint", endpoint, "rule", ruleName).increment();
    }

    public void blocked(String endpoint, String ruleName) {
        meterRegistry.counter("blocked_requests", "endpoint", endpoint, "rule", ruleName).increment();
    }

    public void redisError(String endpoint) {
        meterRegistry.counter("redis_errors", "endpoint", endpoint).increment();
    }

    public Timer.Sample startSample() {
        return Timer.start(meterRegistry);
    }

    public void stopSample(Timer.Sample sample, String endpoint) {
        sample.stop(meterRegistry.timer("rate_limiter_latency", "endpoint", endpoint));
    }
}
