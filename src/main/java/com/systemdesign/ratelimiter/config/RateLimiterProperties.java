package com.systemdesign.ratelimiter.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.ratelimiter")
public class RateLimiterProperties {

    private boolean enabled = true;
    private boolean redisEnabled;
    private boolean seedDefaultRules = true;
    private boolean defaultFailOpen = true;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isRedisEnabled() {
        return redisEnabled;
    }

    public void setRedisEnabled(boolean redisEnabled) {
        this.redisEnabled = redisEnabled;
    }

    public boolean isSeedDefaultRules() {
        return seedDefaultRules;
    }

    public void setSeedDefaultRules(boolean seedDefaultRules) {
        this.seedDefaultRules = seedDefaultRules;
    }

    public boolean isDefaultFailOpen() {
        return defaultFailOpen;
    }

    public void setDefaultFailOpen(boolean defaultFailOpen) {
        this.defaultFailOpen = defaultFailOpen;
    }
}
