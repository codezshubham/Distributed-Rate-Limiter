package com.systemdesign.ratelimiter.config;

import com.systemdesign.ratelimiter.model.RateLimitRule;
import com.systemdesign.ratelimiter.model.RateLimitAlgorithm;
import com.systemdesign.ratelimiter.model.TargetType;
import com.systemdesign.ratelimiter.repository.RateLimitRuleRepository;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.core.annotation.Order;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Arrays;

@Configuration
public class DataInitializer {

    //Create/update default rate-limit rules in database.

    @Bean
    @Order(0)
    ApplicationRunner migrateLegacyRateLimitRules(JdbcTemplate jdbcTemplate) {
        return args -> applyLegacyMigrations(jdbcTemplate);
    }

    @Bean
    @Order(1)
    CommandLineRunner seedRateLimitRules(
            RateLimiterProperties properties,
            RateLimitRuleRepository repository,
            JdbcTemplate jdbcTemplate
    ) {
        return args -> {
            applyLegacyMigrations(jdbcTemplate);

            if (!properties.isSeedDefaultRules()) {
                return;
            }

            Map<String, RateLimitRule> existingRules = new LinkedHashMap<>();
            for (RateLimitRule rule : repository.findAll()) {
                existingRules.put(rule.getName(), rule);
            }

            upsertDefaultRule(
                    repository,
                    existingRules,
                    RateLimitRule.tokenBucket(
                            "Global IP Token Bucket",
                            TargetType.IP,
                            "*",
                            null,
                            10,
                            60,
                            new BigDecimal("2.00"),
                            10,
                            false,
                            true
                    )
            );
            upsertDefaultRule(
                    repository,
                    existingRules,
                    RateLimitRule.slidingWindow(
                            "Login Sliding Window",
                            TargetType.ENDPOINT,
                            "/api/auth/login",
                            "/api/auth/login",
                            5,
                            60,
                            true,
                            true
                    ),
                    "Login Token Bucket"
            );
            upsertDefaultRule(
                    repository,
                    existingRules,
                    RateLimitRule.slidingWindow(
                            "Send OTP Sliding Window",
                            TargetType.ENDPOINT,
                            "/api/auth/send-otp",
                            "/api/auth/send-otp",
                            3,
                            60,
                            true,
                            true
                    ),
                    "Send OTP Token Bucket"
            );
            upsertDefaultRule(
                    repository,
                    existingRules,
                    RateLimitRule.tokenBucket(
                            "Search Token Bucket",
                            TargetType.ENDPOINT,
                            "/api/search",
                            "/api/search",
                            10,
                            60,
                            new BigDecimal("2.00"),
                            10,
                            false,
                            true
                    )
            );
            existingRules.values().stream()
                    .filter(rule -> "Admin Rule Management Fixed Window".equals(rule.getName()))
                    .findFirst()
                    .ifPresent(repository::delete);
        };
    }

    private void upsertDefaultRule(
            RateLimitRuleRepository repository,
            Map<String, RateLimitRule> existingRules,
            RateLimitRule desired,
            String... legacyNames
    ) {
        RateLimitRule target = existingRules.get(desired.getName());
        if (target == null) {
            for (String legacyName : legacyNames) {
                target = existingRules.get(legacyName);
                if (target != null) {
                    break;
                }
            }
        }

        if (target == null) {
            RateLimitRule saved = repository.save(desired);
            existingRules.put(saved.getName(), saved);
            return;
        }

        copyRule(target, desired);
        RateLimitRule saved = repository.save(target);
        existingRules.put(saved.getName(), saved);
        Arrays.stream(legacyNames).forEach(existingRules::remove);
    }

    private void copyRule(RateLimitRule target, RateLimitRule source) {
        target.setName(source.getName());
        target.setTargetType(source.getTargetType());
        target.setTargetValue(source.getTargetValue());
        target.setEndpoint(source.getEndpoint());
        target.setAlgorithm(source.getAlgorithm());
        target.setLimitCount(source.getLimitCount());
        target.setWindowSeconds(source.getWindowSeconds());
        target.setRefillRate(source.getAlgorithm() == RateLimitAlgorithm.TOKEN_BUCKET ? source.getRefillRate() : null);
        target.setBucketCapacity(source.getAlgorithm() == RateLimitAlgorithm.TOKEN_BUCKET ? source.getBucketCapacity() : null);
        target.setSensitive(source.isSensitive());
        target.setActive(source.isActive());
    }

    private void applyLegacyMigrations(JdbcTemplate jdbcTemplate) {
        try {
            jdbcTemplate.update("""
                    DELETE FROM rate_limit_rules
                    WHERE name = 'Admin Rule Management Fixed Window'
                       OR endpoint LIKE '/api/admin/%'
                       OR target_value LIKE '/api/admin/%'
                    """);
            jdbcTemplate.update("""
                    UPDATE rate_limit_rules
                    SET algorithm = 'SLIDING_WINDOW',
                        refill_rate = NULL,
                        bucket_capacity = NULL
                    WHERE algorithm = 'FIXED_WINDOW'
                    """);
            jdbcTemplate.execute("""
                    ALTER TABLE rate_limit_rules
                    DROP CONSTRAINT IF EXISTS rate_limit_rules_algorithm_check
                    """);
            jdbcTemplate.execute("""
                    ALTER TABLE rate_limit_rules
                    ADD CONSTRAINT rate_limit_rules_algorithm_check
                    CHECK (algorithm IN ('TOKEN_BUCKET', 'SLIDING_WINDOW'))
                    """);
            jdbcTemplate.update("""
                    UPDATE rate_limit_rules
                    SET refill_rate = COALESCE(refill_rate, 1.00),
                        bucket_capacity = COALESCE(bucket_capacity, limit_count)
                    WHERE algorithm = 'TOKEN_BUCKET'
                    """);
            jdbcTemplate.update("""
                    UPDATE rate_limit_rules
                    SET refill_rate = 2.00
                    WHERE name IN ('Global IP Token Bucket', 'Search Token Bucket')
                    """);
        } catch (Exception ignored) {
            // Table may not exist on the very first startup.
        }
    }
}


/**
 `DataInitializer.java` is a **startup configuration file**.

Its main job is:

```txt
When Spring Boot application starts,
prepare default rate-limit rules in the database.
```

It creates or updates rules like:

```txt
Global IP Token Bucket
Login Sliding Window
Send OTP Sliding Window
Search Token Bucket
```

These rules are later used by `RateLimitRuleResolver` and `DefaultRateLimiterService` during request rate limiting.

---

# 1. Why this file exists

Your rate limiter needs rules such as:

```txt
/api/auth/login → 5 requests per 60 seconds
/api/auth/send-otp → 3 requests per 60 seconds
/api/search → Token Bucket limit
All IPs → Global IP limit
```

Instead of manually inserting these rules into H2/MySQL every time, this file automatically inserts or updates them when the application starts.

So this file makes sure:

```txt
Database always has default rate-limit rules.
```

---

# 2. Class annotation

```java
@Configuration
public class DataInitializer {
```

`@Configuration` means:

```txt
Spring will load this class during application startup.
```

This class creates Spring beans that run startup logic.

---

# 3. First startup runner: migration

```java
@Bean
@Order(0)
ApplicationRunner migrateLegacyRateLimitRules(JdbcTemplate jdbcTemplate) {
    return args -> applyLegacyMigrations(jdbcTemplate);
}
```

This runs first because of:

```java
@Order(0)
```

It calls:

```java
applyLegacyMigrations(jdbcTemplate);
```

Meaning:

```txt
Before inserting default rules,
clean old/legacy database rules.
```

For example, it removes old admin rules and converts old `FIXED_WINDOW` algorithm rules into `SLIDING_WINDOW`.

---

# 4. Second startup runner: default rule seeding

```java
@Bean
@Order(1)
CommandLineRunner seedRateLimitRules(...)
```

This runs second because of:

```java
@Order(1)
```

This method is responsible for inserting/updating default rules.

Flow:

```txt
App starts
 ↓
Run migration
 ↓
Check whether default rule seeding is enabled
 ↓
Fetch existing rules from database
 ↓
Insert/update default rules
```

---

# 5. Check whether default rules should be inserted

```java
if (!properties.isSeedDefaultRules()) {
    return;
}
```

This checks the property:

```properties
app.ratelimiter.seed-default-rules=true
```

If it is `true`, default rules are inserted or updated.

If it is `false`, this file will not seed default rules.

So:

```txt
true  → insert/update default rules
false → skip default rules
```

---

# 6. Fetching existing rules

```java
Map<String, RateLimitRule> existingRules = new LinkedHashMap<>();
for (RateLimitRule rule : repository.findAll()) {
    existingRules.put(rule.getName(), rule);
}
```

This loads all existing rules from the database and stores them in a map.

Example:

```txt
"Global IP Token Bucket" → rule object
"Login Sliding Window" → rule object
"Search Token Bucket" → rule object
```

Why?

So the code can check:

```txt
Does this rule already exist?
If yes → update it
If no → insert it
```

This prevents duplicate rules on every restart.

---

# 7. Default Rule 1: Global IP Token Bucket

```java
RateLimitRule.tokenBucket(
        "Global IP Token Bucket",
        TargetType.IP,
        "*",
        null,
        10,
        60,
        new BigDecimal("2.00"),
        10,
        false,
        true
)
```

This creates a global IP-based rule.

Meaning:

```txt
Apply this rule to all IP addresses.
Use Token Bucket algorithm.
Bucket capacity = 10
Window = 60 seconds
Refill rate = 2.00
Rule is active.
```

Important values:

```txt
TargetType.IP → limit based on IP
targetValue "*" → all IPs
endpoint null → global rule, not endpoint-specific
algorithm TOKEN_BUCKET
```

So this rule protects the whole API globally by IP.

---

# 8. Default Rule 2: Login Sliding Window

```java
RateLimitRule.slidingWindow(
        "Login Sliding Window",
        TargetType.ENDPOINT,
        "/api/auth/login",
        "/api/auth/login",
        5,
        60,
        true,
        true
)
```

This rule applies to:

```txt
POST /api/auth/login
```

Meaning:

```txt
Only 5 login requests are allowed in 60 seconds.
```

This endpoint is marked sensitive:

```java
true
```

Why?

Because login APIs can be abused for brute-force attacks.

---

# 9. Default Rule 3: Send OTP Sliding Window

```java
RateLimitRule.slidingWindow(
        "Send OTP Sliding Window",
        TargetType.ENDPOINT,
        "/api/auth/send-otp",
        "/api/auth/send-otp",
        3,
        60,
        true,
        true
)
```

This rule applies to:

```txt
POST /api/auth/send-otp
```

Meaning:

```txt
Only 3 OTP requests are allowed in 60 seconds.
```

This prevents OTP spam.

---

# 10. Default Rule 4: Search Token Bucket

```java
RateLimitRule.tokenBucket(
        "Search Token Bucket",
        TargetType.ENDPOINT,
        "/api/search",
        "/api/search",
        10,
        60,
        new BigDecimal("2.00"),
        10,
        false,
        true
)
```

This rule applies to:

```txt
GET /api/search
```

Meaning:

```txt
Search API uses Token Bucket.
Bucket capacity = 10
Refill rate = 2.00
Window = 60 seconds
```

Search APIs usually allow some burst traffic, so Token Bucket is a good fit here.

---

# 11. What is `upsertDefaultRule()`?

```java
private void upsertDefaultRule(...)
```

`upsert` means:

```txt
update + insert
```

This method does:

```txt
If rule does not exist → insert it
If rule already exists → update it
If old legacy rule exists → convert it into new rule
```

Example:

```java
upsertDefaultRule(
        repository,
        existingRules,
        RateLimitRule.slidingWindow(...),
        "Login Token Bucket"
);
```

This means:

```txt
Try to find "Login Sliding Window".
If not found, try old name "Login Token Bucket".
If old one exists, update it into "Login Sliding Window".
If nothing exists, create a new rule.
```

So this supports smooth migration from old rules to new rules.

---

# 12. What is `copyRule()`?

```java
private void copyRule(RateLimitRule target, RateLimitRule source)
```

This copies the desired rule values into an existing database rule.

Example:

```java
target.setName(source.getName());
target.setTargetType(source.getTargetType());
target.setTargetValue(source.getTargetValue());
target.setEndpoint(source.getEndpoint());
target.setAlgorithm(source.getAlgorithm());
target.setLimitCount(source.getLimitCount());
target.setWindowSeconds(source.getWindowSeconds());
```

This means:

```txt
Update existing DB rule with latest code-defined values.
```

Important part:

```java
target.setRefillRate(source.getAlgorithm() == RateLimitAlgorithm.TOKEN_BUCKET ? source.getRefillRate() : null);
target.setBucketCapacity(source.getAlgorithm() == RateLimitAlgorithm.TOKEN_BUCKET ? source.getBucketCapacity() : null);
```

Meaning:

```txt
If algorithm is TOKEN_BUCKET:
    keep refillRate and bucketCapacity

If algorithm is SLIDING_WINDOW:
    set refillRate and bucketCapacity to null
```

Why?

Because Sliding Window does not need bucket capacity or refill rate.

---

# 13. What is `applyLegacyMigrations()`?

```java
private void applyLegacyMigrations(JdbcTemplate jdbcTemplate)
```

This method directly runs SQL on the database.

It is used to clean old data or fix old schema/rules.

---

## Migration 1: Delete old admin rules

```sql
DELETE FROM rate_limit_rules
WHERE name = 'Admin Rule Management Fixed Window'
   OR endpoint LIKE '/api/admin/%'
   OR target_value LIKE '/api/admin/%'
```

This removes old admin-related rules.

---

## Migration 2: Convert Fixed Window to Sliding Window

```sql
UPDATE rate_limit_rules
SET algorithm = 'SLIDING_WINDOW',
    refill_rate = NULL,
    bucket_capacity = NULL
WHERE algorithm = 'FIXED_WINDOW'
```

Your project currently supports:

```txt
TOKEN_BUCKET
SLIDING_WINDOW
```

So if old DB has:

```txt
FIXED_WINDOW
```

it converts it into:

```txt
SLIDING_WINDOW
```

This prevents enum mismatch errors.

---

## Migration 3: Update algorithm constraint

```sql
ALTER TABLE rate_limit_rules
DROP CONSTRAINT IF EXISTS rate_limit_rules_algorithm_check
```

Then:

```sql
ALTER TABLE rate_limit_rules
ADD CONSTRAINT rate_limit_rules_algorithm_check
CHECK (algorithm IN ('TOKEN_BUCKET', 'SLIDING_WINDOW'))
```

This means the database should only allow these algorithm values:

```txt
TOKEN_BUCKET
SLIDING_WINDOW
```

Important: this syntax works better with H2. If you use MySQL, this constraint part may need MySQL-specific syntax.

---

## Migration 4: Fix missing Token Bucket values

```sql
UPDATE rate_limit_rules
SET refill_rate = COALESCE(refill_rate, 1.00),
    bucket_capacity = COALESCE(bucket_capacity, limit_count)
WHERE algorithm = 'TOKEN_BUCKET'
```

If token bucket rules have null values, this fills them.

Example:

```txt
refill_rate null → 1.00
bucket_capacity null → limit_count
```

---

## Migration 5: Set refill rate for default token bucket rules

```sql
UPDATE rate_limit_rules
SET refill_rate = 2.00
WHERE name IN ('Global IP Token Bucket', 'Search Token Bucket')
```

This ensures these two rules always use refill rate `2.00`.

---

# 14. Why try-catch is used?

```java
} catch (Exception ignored) {
    // Table may not exist on the very first startup.
}
```

On the very first startup, the table may not exist yet.

So this method may fail.

Instead of crashing the application, it ignores the error.

Meaning:

```txt
If table does not exist yet, ignore and continue startup.
```

---

# 15. Very important impact

Because this file runs on every startup, it can overwrite manual changes to default rules.

Example:

If you manually change login limit in DB:

```txt
Login Sliding Window limit = 20
```

After restarting the app, `DataInitializer` may update it back to:

```txt
Login Sliding Window limit = 5
```

because the value is hardcoded in this file.

To stop that behavior:

```properties
app.ratelimiter.seed-default-rules=false
```

---

# 16. Full startup flow

```txt
Spring Boot starts
 ↓
Hibernate creates/updates rate_limit_rules table
 ↓
DataInitializer runs
 ↓
applyLegacyMigrations() cleans old rules
 ↓
Check seedDefaultRules property
 ↓
Fetch all existing rules
 ↓
Insert/update Global IP Token Bucket
 ↓
Insert/update Login Sliding Window
 ↓
Insert/update Send OTP Sliding Window
 ↓
Insert/update Search Token Bucket
 ↓
Application becomes ready
```

---

# 17. How this affects request flow

This file does not execute during requests.

But it affects requests indirectly.

Example:

```txt
POST /api/auth/login
```

Because `DataInitializer` inserted:

```txt
Login Sliding Window
limit = 5
window = 60 seconds
```

Later request flow becomes:

```txt
Request comes
 ↓
RateLimiterFilter
 ↓
RateLimitRuleResolver finds Login Sliding Window rule
 ↓
SlidingWindowRateLimiter applies 5 requests / 60 seconds
 ↓
Allowed or blocked
```

So `DataInitializer` prepares the rules.
The filter/service uses those rules later.

---

# Interview answer

`DataInitializer.java` is a startup configuration class that prepares the default rate-limit rules in the database. It uses `ApplicationRunner` and `CommandLineRunner` to run logic when the Spring Boot application starts. First, it applies legacy migrations, such as deleting old admin rules and converting old `FIXED_WINDOW` rules into `SLIDING_WINDOW`. Then, if default rule seeding is enabled, it inserts or updates default rules like Global IP Token Bucket, Login Sliding Window, Send OTP Sliding Window, and Search Token Bucket. It uses an upsert approach to avoid duplicate rules on every restart. The file does not apply rate limiting directly, but it ensures that the database has the correct rules which are later used by the rate limiter service during request processing.

 */