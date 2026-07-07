package com.systemdesign.ratelimiter.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "rate_limit_rules")
public class RateLimitRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TargetType targetType;

    @Column(nullable = false)
    private String targetValue;

    private String endpoint;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RateLimitAlgorithm algorithm;

    @Column(nullable = false)
    private int limitCount;

    @Column(nullable = false)
    private long windowSeconds;

    @Column(precision = 10, scale = 4)
    private BigDecimal refillRate;

    private Integer bucketCapacity;

    @Column(nullable = false)
    private boolean sensitive;

    @Column(nullable = false)
    private boolean active;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    public static RateLimitRule tokenBucket(
            String name,
            TargetType targetType,
            String targetValue,
            String endpoint,
            int limitCount,
            long windowSeconds,
            BigDecimal refillRate,
            int bucketCapacity,
            boolean sensitive,
            boolean active
    ) {
        RateLimitRule rule = baseRule(name, targetType, targetValue, endpoint, RateLimitAlgorithm.TOKEN_BUCKET, limitCount, windowSeconds, sensitive, active);
        rule.refillRate = refillRate;
        rule.bucketCapacity = bucketCapacity;
        return rule;
    }

    public static RateLimitRule slidingWindow(
            String name,
            TargetType targetType,
            String targetValue,
            String endpoint,
            int limitCount,
            long windowSeconds,
            boolean sensitive,
            boolean active
    ) {
        return baseRule(
                name,
                targetType,
                targetValue,
                endpoint,
                RateLimitAlgorithm.SLIDING_WINDOW,
                limitCount,
                windowSeconds,
                sensitive,
                active
        );
    }

    private static RateLimitRule baseRule(
            String name,
            TargetType targetType,
            String targetValue,
            String endpoint,
            RateLimitAlgorithm algorithm,
            int limitCount,
            long windowSeconds,
            boolean sensitive,
            boolean active
    ) {
        RateLimitRule rule = new RateLimitRule();
        rule.name = name;
        rule.targetType = targetType;
        rule.targetValue = targetValue;
        rule.endpoint = endpoint;
        rule.algorithm = algorithm;
        rule.limitCount = limitCount;
        rule.windowSeconds = windowSeconds;
        rule.sensitive = sensitive;
        rule.active = active;
        return rule;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public TargetType getTargetType() {
        return targetType;
    }

    public void setTargetType(TargetType targetType) {
        this.targetType = targetType;
    }

    public String getTargetValue() {
        return targetValue;
    }

    public void setTargetValue(String targetValue) {
        this.targetValue = targetValue;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public RateLimitAlgorithm getAlgorithm() {
        return algorithm;
    }

    public void setAlgorithm(RateLimitAlgorithm algorithm) {
        this.algorithm = algorithm;
    }

    public int getLimitCount() {
        return limitCount;
    }

    public void setLimitCount(int limitCount) {
        this.limitCount = limitCount;
    }

    public long getWindowSeconds() {
        return windowSeconds;
    }

    public void setWindowSeconds(long windowSeconds) {
        this.windowSeconds = windowSeconds;
    }

    public BigDecimal getRefillRate() {
        return refillRate;
    }

    public void setRefillRate(BigDecimal refillRate) {
        this.refillRate = refillRate;
    }

    public Integer getBucketCapacity() {
        return bucketCapacity;
    }

    public void setBucketCapacity(Integer bucketCapacity) {
        this.bucketCapacity = bucketCapacity;
    }

    public boolean isSensitive() {
        return sensitive;
    }

    public void setSensitive(boolean sensitive) {
        this.sensitive = sensitive;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
