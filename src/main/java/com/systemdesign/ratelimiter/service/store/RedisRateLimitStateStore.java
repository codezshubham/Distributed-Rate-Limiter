package com.systemdesign.ratelimiter.service.store;

import com.systemdesign.ratelimiter.config.RateLimiterProperties;
import com.systemdesign.ratelimiter.dto.RateLimitOutcome;
import com.systemdesign.ratelimiter.model.RateLimitRule;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
@Primary
public class RedisRateLimitStateStore implements RateLimitStateStore {

    private static final DefaultRedisScript<List> TOKEN_BUCKET_SCRIPT = new DefaultRedisScript<>(
            """
            local capacity = tonumber(ARGV[1])
            local refillRate = tonumber(ARGV[2])
            local now = tonumber(ARGV[3])
            local requested = tonumber(ARGV[4])
            local refillWindow = tonumber(ARGV[5])

            local storedTokens = redis.call('HGET', KEYS[1], 'tokens')
            local storedTimestamp = redis.call('HGET', KEYS[1], 'timestamp')

            local tokens = storedTokens and tonumber(storedTokens) or capacity
            local timestamp = storedTimestamp and tonumber(storedTimestamp) or now

            local elapsed = math.max(now - timestamp, 0) / 1000
            tokens = math.min(capacity, tokens + (elapsed * refillRate))

            local allowed = 0
            local retry = 0
            if tokens >= requested then
              tokens = tokens - requested
              allowed = 1
            else
              retry = math.max(math.ceil((requested - tokens) / refillRate), 1)
            end

            redis.call('HSET', KEYS[1], 'tokens', tokens, 'timestamp', now)
            redis.call('EXPIRE', KEYS[1], refillWindow)
            return {allowed, math.floor(tokens), retry}
            """,
            List.class
    );
    private static final DefaultRedisScript<List> SLIDING_WINDOW_SCRIPT = new DefaultRedisScript<>(
            """
            local windowMillis = tonumber(ARGV[1])
            local limit = tonumber(ARGV[2])
            local now = tonumber(ARGV[3])
            local member = ARGV[4]
            local ttl = tonumber(ARGV[5])
            local cutoff = now - windowMillis

            redis.call('ZREMRANGEBYSCORE', KEYS[1], 0, cutoff)

            local count = redis.call('ZCARD', KEYS[1])
            local allowed = 0
            if count < limit then
              redis.call('ZADD', KEYS[1], now, member)
              count = count + 1
              allowed = 1
            end

            local oldest = redis.call('ZRANGE', KEYS[1], 0, 0, 'WITHSCORES')
            local resetAt = now + windowMillis
            if oldest[2] ~= nil then
              resetAt = tonumber(oldest[2]) + windowMillis
            end

            local retry = 0
            if allowed == 0 then
              retry = math.max(math.ceil((resetAt - now) / 1000), 1)
            end

            redis.call('EXPIRE', KEYS[1], ttl)
            local remaining = math.max(limit - count, 0)
            return {allowed, remaining, retry, resetAt}
            """,
            List.class
    );

    private final RateLimiterProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final InMemoryRateLimitStateStore inMemoryFallback;

    public RedisRateLimitStateStore(
            RateLimiterProperties properties,
            StringRedisTemplate redisTemplate,
            InMemoryRateLimitStateStore inMemoryFallback
    ) {
        this.properties = properties;
        this.redisTemplate = redisTemplate;
        this.inMemoryFallback = inMemoryFallback;
    }

    @Override
    public RateLimitOutcome tokenBucket(RateLimitRule rule, String key, Instant now) {
        if (!properties.isRedisEnabled()) {
            return inMemoryFallback.tokenBucket(rule, key, now);
        }

        double refillRate = rule.getRefillRate() == null ? 1.0 : rule.getRefillRate().doubleValue();
        int capacity = rule.getBucketCapacity() == null ? rule.getLimitCount() : rule.getBucketCapacity();
        List<?> result = execute(
                TOKEN_BUCKET_SCRIPT,
                List.of(key),
                toScriptArgs(capacity, refillRate, now.toEpochMilli(), 1, Math.max(rule.getWindowSeconds(), 1))
        );
        boolean allowed = asLong(result.get(0)) == 1;
        int remaining = (int) asLong(result.get(1));
        long retryAfter = asLong(result.get(2));
        return toOutcome(
                rule,
                allowed,
                capacity,
                remaining,
                now.getEpochSecond() + Math.max(rule.getWindowSeconds(), 1),
                retryAfter
        );
    }

    @Override
    public RateLimitOutcome slidingWindow(RateLimitRule rule, String key, Instant now) {
        if (!properties.isRedisEnabled()) {
            return inMemoryFallback.slidingWindow(rule, key, now);
        }

        long windowMillis = Duration.ofSeconds(Math.max(rule.getWindowSeconds(), 1)).toMillis();
        List<?> result = execute(
                SLIDING_WINDOW_SCRIPT,
                List.of(key),
                toScriptArgs(
                        windowMillis,
                        rule.getLimitCount(),
                        now.toEpochMilli(),
                        now.toEpochMilli() + "-" + UUID.randomUUID(),
                        Math.max(rule.getWindowSeconds(), 1)
                )
        );
        boolean allowed = asLong(result.get(0)) == 1;
        int remaining = (int) asLong(result.get(1));
        long retryAfter = asLong(result.get(2));
        long resetEpochSeconds = toEpochSecondsCeil(asLong(result.get(3)));
        return toOutcome(
                rule,
                allowed,
                rule.getLimitCount(),
                remaining,
                resetEpochSeconds,
                retryAfter
        );
    }

    private List<?> execute(DefaultRedisScript<List> script, List<String> keys, List<?> args) throws DataAccessException {
        return redisTemplate.execute(script, keys, args.toArray());
    }

    static List<String> toScriptArgs(Object... args) {
        return java.util.Arrays.stream(args)
                .map(String::valueOf)
                .toList();
    }

    private RateLimitOutcome toOutcome(
            RateLimitRule rule,
            boolean allowed,
            int limit,
            int remaining,
            long resetEpochSeconds,
            long retryAfterSeconds
    ) {
        return new RateLimitOutcome(
                true,
                allowed,
                false,
                rule.getName(),
                rule.getAlgorithm().name(),
                limit,
                remaining,
                resetEpochSeconds,
                allowed ? 0 : retryAfterSeconds
        );
    }

    private long toEpochSecondsCeil(long epochMillis) {
        return (epochMillis + 999) / 1000;
    }

    private long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(String.valueOf(value));
    }
}


/*

## Token Bucket Algorithm Steps

1. Receive the rate-limit rule, unique key, and current time.

2. Check whether Redis is enabled.

3. If Redis is disabled, use the in-memory Token Bucket logic.

4. Get the bucket capacity from the rule.

5. Get the refill rate from the rule.

6. Using the unique key, read the previous bucket state.

7. If no previous state exists, start with a full bucket.

8. Read the last stored token count.

9. Read the last refill timestamp.

10. Calculate how much time has passed since the last refill.

11. Add new tokens based on elapsed time and refill rate.

12. Make sure total tokens do not exceed bucket capacity.

13. Check whether at least one token is available.

14. If one token is available, allow the request.

15. If allowed, consume one token from the bucket.

16. If no token is available, block the request.

17. If blocked, calculate how many seconds are needed until the next token becomes available.

18. Store the updated token count and current timestamp.

19. Set expiry/TTL for the key so old unused bucket data is removed automatically.

20. Return the final result: allowed or blocked, remaining tokens, reset time, and retry-after time.

---

## Sliding Window Algorithm Steps

1. Receive the rate-limit rule, unique key, and current time.

2. Check whether Redis is enabled.

3. If Redis is disabled, use the in-memory Sliding Window logic.

4. Get the window size from the rule.

5. Get the request limit from the rule.

6. Convert the window size into milliseconds.

7. Calculate the cutoff time.

8. The cutoff time means requests older than this should not be counted.

9. Using the unique key, read the existing request timestamps.

10. Remove all timestamps that are older than the current window.

11. Count how many request timestamps are still present in the current window.

12. Compare the current count with the allowed limit.

13. If the current count is less than the limit, allow the request.

14. If allowed, add the current request timestamp.

15. If the current count is already equal to or greater than the limit, block the request.

16. If blocked, do not add the current request timestamp.

17. Find the oldest request timestamp still inside the window.

18. Calculate reset time based on when the oldest request will expire.

19. If blocked, calculate retry-after time based on when the next request slot becomes available.

20. Set expiry/TTL for the key so old inactive window data is removed automatically.

21. Return the final result: allowed or blocked, remaining requests, reset time, and retry-after time.

---

## One-line difference

```txt
Token Bucket checks remaining tokens and refills them over time.
Sliding Window counts requests that happened in the last fixed time window.
```

*/



/*
This class is the **Redis-based state store** for your rate limiter.

Simple meaning:

```txt
RedisRateLimitStateStore stores live rate-limit state in Redis.
```

It handles both algorithms:

```txt
1. Token Bucket
2. Sliding Window
```

And it is used mainly for **production/distributed systems**, where multiple backend instances need to share the same rate-limit state.

---

# 1. Class declaration

```java
@Component
@Primary
public class RedisRateLimitStateStore implements RateLimitStateStore {
```

## `@Component`

Spring will create this class object automatically.

## `@Primary`

This is very important.

You have two implementations of `RateLimitStateStore`:

```txt
InMemoryRateLimitStateStore
RedisRateLimitStateStore
```

Because this class has `@Primary`, Spring will prefer this class when injecting `RateLimitStateStore`.

So when this is injected:

```java
private final RateLimitStateStore stateStore;
```

Spring chooses:

```txt
RedisRateLimitStateStore
```

But this class can still fallback to in-memory if Redis is disabled.

---

# 2. Main dependencies

```java
private final RateLimiterProperties properties;
private final StringRedisTemplate redisTemplate;
private final InMemoryRateLimitStateStore inMemoryFallback;
```

## `RateLimiterProperties`

Used to check:

```java
properties.isRedisEnabled()
```

Meaning:

```txt
Should we use Redis or fallback to in-memory?
```

From config:

```properties
app.ratelimiter.redis-enabled=true
```

or:

```properties
app.ratelimiter.redis-enabled=false
```

---

## `StringRedisTemplate`

```java
private final StringRedisTemplate redisTemplate;
```

This is used to communicate with Redis.

It runs Redis commands and Lua scripts.

---

## `InMemoryRateLimitStateStore`

```java
private final InMemoryRateLimitStateStore inMemoryFallback;
```

If Redis is disabled, this class delegates to the in-memory implementation.

So your flow becomes:

```txt
Redis enabled = true
   ↓
Use Redis Lua script

Redis enabled = false
   ↓
Use InMemoryRateLimitStateStore
```

---

# 3. Constructor

```java
public RedisRateLimitStateStore(
        RateLimiterProperties properties,
        StringRedisTemplate redisTemplate,
        InMemoryRateLimitStateStore inMemoryFallback
) {
    this.properties = properties;
    this.redisTemplate = redisTemplate;
    this.inMemoryFallback = inMemoryFallback;
}
```

This is constructor injection.

Spring automatically gives this class:

```txt
RateLimiterProperties object
StringRedisTemplate object
InMemoryRateLimitStateStore object
```

---

# 4. Why Redis Lua scripts are used

Rate limiting needs multiple operations.

For Token Bucket:

```txt
Read tokens
Read timestamp
Calculate refill
Consume token
Save updated tokens
Set expiry
```

For Sliding Window:

```txt
Remove old timestamps
Count current requests
Add new request timestamp
Set expiry
```

If these steps run as separate Redis commands, race condition can happen.

Example:

```txt
Only 1 token is left.

Request A reads 1 token.
Request B also reads 1 token.
Both are allowed.
Limit breaks.
```

Lua script solves this because Redis executes the whole script atomically.

Meaning:

```txt
No other request can interrupt the script in the middle.
```

---

# 5. Token Bucket Lua script

```java
private static final DefaultRedisScript<List> TOKEN_BUCKET_SCRIPT = new DefaultRedisScript<>(
```

This script applies Token Bucket inside Redis.

---

## Token Bucket script arguments

```lua
local capacity = tonumber(ARGV[1])
local refillRate = tonumber(ARGV[2])
local now = tonumber(ARGV[3])
local requested = tonumber(ARGV[4])
local refillWindow = tonumber(ARGV[5])
```

These values come from Java.

| Argument       | Meaning                                       |
| -------------- | --------------------------------------------- |
| `capacity`     | Maximum bucket size                           |
| `refillRate`   | Tokens added per second                       |
| `now`          | Current time in milliseconds                  |
| `requested`    | Tokens required for this request, usually `1` |
| `refillWindow` | Redis key expiry time in seconds              |

Example:

```txt
capacity = 10
refillRate = 2
now = 1720000000000
requested = 1
refillWindow = 60
```

---

## Redis key structure

The key comes from `RateLimitKeyBuilder`.

Example:

```txt
rate_limit:token:rule:4:endpoint:_api_search:_api_search
```

This key stores Token Bucket state for a specific rule/client/endpoint.

---

## Read old state from Redis

```lua
local storedTokens = redis.call('HGET', KEYS[1], 'tokens')
local storedTimestamp = redis.call('HGET', KEYS[1], 'timestamp')
```

Redis stores Token Bucket state as a **hash**.

Example Redis data:

```txt
key = rate_limit:token:rule:4:endpoint:_api_search:_api_search

tokens = 7
timestamp = 1720000000000
```

So the script reads:

```txt
How many tokens are left?
When was bucket last updated?
```

---

## If no state exists, start full bucket

```lua
local tokens = storedTokens and tonumber(storedTokens) or capacity
local timestamp = storedTimestamp and tonumber(storedTimestamp) or now
```

Meaning:

```txt
If old tokens exist → use old tokens.
If not → start with full capacity.

If old timestamp exists → use it.
If not → use current time.
```

So first request starts with a full bucket.

---

## Calculate elapsed time

```lua
local elapsed = math.max(now - timestamp, 0) / 1000
```

This calculates seconds passed since last update.

Example:

```txt
now = 12:00:05
timestamp = 12:00:02

elapsed = 3 seconds
```

---

## Refill tokens

```lua
tokens = math.min(capacity, tokens + (elapsed * refillRate))
```

Formula:

```txt
newTokens = oldTokens + elapsedSeconds × refillRate
```

But tokens cannot exceed capacity.

Example:

```txt
capacity = 10
oldTokens = 4
elapsed = 2 sec
refillRate = 2/sec

newTokens = 4 + 2 × 2 = 8
```

If calculated tokens become 13:

```txt
actual tokens = 10
```

because capacity is 10.

---

## Allow or block

```lua
local allowed = 0
local retry = 0
if tokens >= requested then
  tokens = tokens - requested
  allowed = 1
else
  retry = math.max(math.ceil((requested - tokens) / refillRate), 1)
end
```

If enough tokens exist:

```txt
allow request
consume requested tokens
```

Usually:

```txt
requested = 1
```

So each request consumes one token.

If tokens are not enough:

```txt
block request
calculate retry time
```

Example:

```txt
tokens = 0
requested = 1
refillRate = 2/sec

retry = ceil((1 - 0) / 2)
retry = 1 second
```

---

## Save updated state

```lua
redis.call('HSET', KEYS[1], 'tokens', tokens, 'timestamp', now)
```

This stores updated tokens and timestamp back in Redis.

---

## Set expiry

```lua
redis.call('EXPIRE', KEYS[1], refillWindow)
```

This automatically deletes old inactive rate-limit keys.

Why useful?

```txt
If a user stops sending requests, their Redis key should not stay forever.
```

---

## Return result

```lua
return {allowed, math.floor(tokens), retry}
```

The script returns:

```txt
allowed
remaining tokens
retry after seconds
```

Example:

```txt
{1, 7, 0}
```

Meaning:

```txt
allowed = true
remaining = 7
retryAfter = 0
```

Or:

```txt
{0, 0, 5}
```

Meaning:

```txt
allowed = false
remaining = 0
retryAfter = 5 seconds
```

---

# 6. Sliding Window Lua script

```java
private static final DefaultRedisScript<List> SLIDING_WINDOW_SCRIPT = new DefaultRedisScript<>(
```

This script applies Sliding Window inside Redis.

Sliding Window is used for:

```txt
Login
OTP
Sensitive APIs
```

---

## Sliding Window script arguments

```lua
local windowMillis = tonumber(ARGV[1])
local limit = tonumber(ARGV[2])
local now = tonumber(ARGV[3])
local member = ARGV[4]
local ttl = tonumber(ARGV[5])
local cutoff = now - windowMillis
```

| Argument       | Meaning                      |
| -------------- | ---------------------------- |
| `windowMillis` | Time window in milliseconds  |
| `limit`        | Max allowed requests         |
| `now`          | Current time in milliseconds |
| `member`       | Unique request ID            |
| `ttl`          | Redis key expiry seconds     |
| `cutoff`       | Oldest valid timestamp       |

Example:

```txt
windowMillis = 60000
limit = 5
now = 1720000000000
ttl = 60
cutoff = now - 60000
```

---

## Redis data structure: Sorted Set

Sliding Window uses Redis sorted set.

Conceptually:

```txt
key = rate_limit:sliding:rule:2:endpoint:_api_auth_login:_api_auth_login
```

Value:

```txt
score = request timestamp
member = unique request id
```

Example:

```txt
score: 1720000000000, member: 1720000000000-uuid1
score: 1720000005000, member: 1720000005000-uuid2
score: 1720000010000, member: 1720000010000-uuid3
```

Sorted set is useful because you can easily remove old timestamps and count current ones.

---

## Remove old requests

```lua
redis.call('ZREMRANGEBYSCORE', KEYS[1], 0, cutoff)
```

This removes requests older than current window.

Example:

```txt
window = 60 sec
now = 12:01:30
cutoff = 12:00:30
```

Requests before `12:00:30` are removed.

---

## Count current requests

```lua
local count = redis.call('ZCARD', KEYS[1])
```

This counts how many requests are currently inside the sliding window.

Example:

```txt
count = 4
limit = 5
```

---

## Allow if count is below limit

```lua
local allowed = 0
if count < limit then
  redis.call('ZADD', KEYS[1], now, member)
  count = count + 1
  allowed = 1
end
```

If current count is less than limit:

```txt
Add current request timestamp.
Allow request.
```

If count is already equal to limit:

```txt
Do not add current request.
Block request.
```

Example:

```txt
limit = 5
count = 4

allow and add request
new count = 5
```

But:

```txt
limit = 5
count = 5

block request
```

---

## Find oldest request

```lua
local oldest = redis.call('ZRANGE', KEYS[1], 0, 0, 'WITHSCORES')
```

This gets the oldest timestamp inside the current window.

Why needed?

Because reset time depends on when oldest request expires.

---

## Calculate reset time

```lua
local resetAt = now + windowMillis
if oldest[2] ~= nil then
  resetAt = tonumber(oldest[2]) + windowMillis
end
```

If oldest request exists:

```txt
resetAt = oldest request timestamp + window size
```

Example:

```txt
oldest request = 12:00:40
window = 60 sec

resetAt = 12:01:40
```

At this time, one slot becomes free.

---

## Calculate retry time

```lua
local retry = 0
if allowed == 0 then
  retry = math.max(math.ceil((resetAt - now) / 1000), 1)
end
```

If blocked:

```txt
retryAfter = time until oldest request expires
```

Example:

```txt
resetAt = 12:01:40
now = 12:01:30

retryAfter = 10 seconds
```

---

## Set expiry

```lua
redis.call('EXPIRE', KEYS[1], ttl)
```

Deletes inactive sliding window keys automatically after TTL.

---

## Calculate remaining

```lua
local remaining = math.max(limit - count, 0)
```

Example:

```txt
limit = 5
count = 3
remaining = 2
```

If blocked:

```txt
limit = 5
count = 5
remaining = 0
```

---

## Return result

```lua
return {allowed, remaining, retry, resetAt}
```

Script returns:

```txt
allowed
remaining
retry after
reset time in milliseconds
```

Example:

```txt
{1, 2, 0, 1720000060000}
```

or:

```txt
{0, 0, 10, 1720000060000}
```

---

# 7. `tokenBucket()` Java method

```java
@Override
public RateLimitOutcome tokenBucket(RateLimitRule rule, String key, Instant now) {
```

This method is called by:

```txt
TokenBucketRateLimiter
```

---

## Step 1: Check Redis enabled

```java
if (!properties.isRedisEnabled()) {
    return inMemoryFallback.tokenBucket(rule, key, now);
}
```

If Redis is disabled:

```txt
Do not use Redis.
Use in-memory fallback.
```

So local development works without Redis.

---

## Step 2: Prepare values

```java
double refillRate = rule.getRefillRate() == null ? 1.0 : rule.getRefillRate().doubleValue();
int capacity = rule.getBucketCapacity() == null ? rule.getLimitCount() : rule.getBucketCapacity();
```

This gets:

```txt
refillRate
capacity
```

from the rule.

If missing, defaults are used.

---

## Step 3: Execute Lua script

```java
List<?> result = execute(
        TOKEN_BUCKET_SCRIPT,
        List.of(key),
        toScriptArgs(capacity, refillRate, now.toEpochMilli(), 1, Math.max(rule.getWindowSeconds(), 1))
);
```

This sends to Redis:

```txt
Script: TOKEN_BUCKET_SCRIPT
Key: current rate-limit key
Args:
  capacity
  refillRate
  current time in ms
  requested tokens = 1
  expiry seconds
```

Important:

```java
1
```

means each request consumes one token.

---

## Step 4: Read script result

```java
boolean allowed = asLong(result.get(0)) == 1;
int remaining = (int) asLong(result.get(1));
long retryAfter = asLong(result.get(2));
```

Lua script returned:

```txt
allowed
remaining
retryAfter
```

This converts values into Java types.

---

## Step 5: Return outcome

```java
return toOutcome(
        rule,
        allowed,
        capacity,
        remaining,
        now.getEpochSecond() + Math.max(rule.getWindowSeconds(), 1),
        retryAfter
);
```

This creates `RateLimitOutcome`.

This outcome goes back to:

```txt
TokenBucketRateLimiter
 ↓
DefaultRateLimiterService
 ↓
RateLimiterFilter
```

---

# 8. `slidingWindow()` Java method

```java
@Override
public RateLimitOutcome slidingWindow(RateLimitRule rule, String key, Instant now) {
```

This method is called by:

```txt
SlidingWindowRateLimiter
```

---

## Step 1: Check Redis enabled

```java
if (!properties.isRedisEnabled()) {
    return inMemoryFallback.slidingWindow(rule, key, now);
}
```

If Redis is disabled:

```txt
Use in-memory sliding window.
```

---

## Step 2: Calculate window

```java
long windowMillis = Duration.ofSeconds(Math.max(rule.getWindowSeconds(), 1)).toMillis();
```

Example:

```txt
windowSeconds = 60
windowMillis = 60000
```

---

## Step 3: Execute Lua script

```java
List<?> result = execute(
        SLIDING_WINDOW_SCRIPT,
        List.of(key),
        toScriptArgs(
                windowMillis,
                rule.getLimitCount(),
                now.toEpochMilli(),
                now.toEpochMilli() + "-" + UUID.randomUUID(),
                Math.max(rule.getWindowSeconds(), 1)
        )
);
```

This passes:

```txt
windowMillis
limit count
current time
unique member ID
TTL
```

Why unique member?

```java
now.toEpochMilli() + "-" + UUID.randomUUID()
```

Because Redis sorted set members must be unique.

If two requests come at the same millisecond, UUID prevents one from overwriting the other.

---

## Step 4: Read script result

```java
boolean allowed = asLong(result.get(0)) == 1;
int remaining = (int) asLong(result.get(1));
long retryAfter = asLong(result.get(2));
long resetEpochSeconds = toEpochSecondsCeil(asLong(result.get(3)));
```

Lua returns:

```txt
allowed
remaining
retryAfter
resetAt in milliseconds
```

Java converts reset time from milliseconds to seconds.

---

## Step 5: Return outcome

```java
return toOutcome(
        rule,
        allowed,
        rule.getLimitCount(),
        remaining,
        resetEpochSeconds,
        retryAfter
);
```

This returns final decision.

---

# 9. `execute()` method

```java
private List<?> execute(DefaultRedisScript<List> script, List<String> keys, List<?> args) throws DataAccessException {
    return redisTemplate.execute(script, keys, args.toArray());
}
```

This method runs the Lua script in Redis.

It receives:

```txt
script
keys
args
```

Then executes:

```java
redisTemplate.execute(...)
```

If Redis is down or has connection issue, this may throw:

```java
DataAccessException
```

That exception is handled higher in your service layer, where fail-open/fail-closed logic is applied.

---

# 10. `toScriptArgs()` method

```java
static List<String> toScriptArgs(Object... args) {
    return java.util.Arrays.stream(args)
            .map(String::valueOf)
            .toList();
}
```

Redis scripts receive arguments as strings.

This method converts Java objects into strings.

Example:

```java
toScriptArgs(10, 2.0, 1720000000000L, 1, 60)
```

becomes:

```txt
["10", "2.0", "1720000000000", "1", "60"]
```

---

# 11. `toOutcome()` method

```java
private RateLimitOutcome toOutcome(
        RateLimitRule rule,
        boolean allowed,
        int limit,
        int remaining,
        long resetEpochSeconds,
        long retryAfterSeconds
) {
    return new RateLimitOutcome(
            true,
            allowed,
            false,
            rule.getName(),
            rule.getAlgorithm().name(),
            limit,
            remaining,
            resetEpochSeconds,
            allowed ? 0 : retryAfterSeconds
    );
}
```

This creates the final `RateLimitOutcome`.

Fields:

```txt
matched = true
allowed = true/false
failOpenApplied = false
ruleName = rule.getName()
algorithm = rule.getAlgorithm().name()
limit = limit
remaining = remaining
resetEpochSeconds = reset time
retryAfterSeconds = 0 if allowed, otherwise retryAfter
```

This object is used by filter to add response headers or return 429.

---

# 12. `toEpochSecondsCeil()` method

```java
private long toEpochSecondsCeil(long epochMillis) {
    return (epochMillis + 999) / 1000;
}
```

This converts milliseconds to seconds and rounds up.

Example:

```txt
61001 ms
```

Normal division:

```txt
61 sec
```

Ceil division:

```txt
62 sec
```

Why useful?

Because retry/reset headers use seconds.

---

# 13. `asLong()` method

```java
private long asLong(Object value) {
    if (value instanceof Number number) {
        return number.longValue();
    }
    return Long.parseLong(String.valueOf(value));
}
```

Redis script result values may come as:

```txt
Integer
Long
String
```

This method safely converts them into `long`.

---

# 14. Full Token Bucket flow with Redis

Request:

```http
GET /api/search?q=java
```

Flow:

```txt
RateLimiterFilter
 ↓
DefaultRateLimiterService
 ↓
TokenBucketRateLimiter
 ↓
RedisRateLimitStateStore.tokenBucket()
 ↓
Redis enabled? yes
 ↓
Prepare capacity/refillRate/currentTime
 ↓
Run TOKEN_BUCKET_SCRIPT in Redis
 ↓
Script reads tokens and timestamp
 ↓
Script refills tokens
 ↓
Script allows or blocks request
 ↓
Script saves updated state
 ↓
Java converts script result
 ↓
RateLimitOutcome returned
```

If allowed:

```txt
Request goes to controller.
```

If blocked:

```txt
Filter returns 429 Too Many Requests.
```

---

# 15. Full Sliding Window flow with Redis

Request:

```http
POST /api/auth/login
```

Flow:

```txt
RateLimiterFilter
 ↓
DefaultRateLimiterService
 ↓
SlidingWindowRateLimiter
 ↓
RedisRateLimitStateStore.slidingWindow()
 ↓
Redis enabled? yes
 ↓
Prepare window/limit/currentTime/member/ttl
 ↓
Run SLIDING_WINDOW_SCRIPT in Redis
 ↓
Script removes old timestamps
 ↓
Script counts current requests
 ↓
If count < limit:
      add current timestamp
      allow
   else:
      block
 ↓
Script calculates resetAt and retryAfter
 ↓
Java converts script result
 ↓
RateLimitOutcome returned
```

---

# 16. Why this is better than in-memory

In-memory state:

```txt
App instance 1 has separate state.
App instance 2 has separate state.
```

Problem:

```txt
User can hit instance 1 and instance 2 separately and bypass limit.
```

Redis state:

```txt
App instance 1
   ↓
Redis shared state
   ↑
App instance 2
```

All instances use the same counter/token state.

So Redis gives:

```txt
distributed rate limiting
consistent limits
atomic updates using Lua
TTL-based cleanup
better production readiness
```

---

# 17. Important small risk in this code

In the Token Bucket Lua script:

```lua
retry = math.max(math.ceil((requested - tokens) / refillRate), 1)
```

This assumes:

```txt
refillRate > 0
```

If `refillRate` becomes `0`, division problem can happen.

In your Java code, default refill rate is `1.0`, so it is fine if rule is missing refill rate. But you should avoid saving `0` refill rate in database.

Production improvement:

```txt
Validate refillRate must be greater than 0 for Token Bucket rules.
```

---

# Interview-ready explanation

`RedisRateLimitStateStore` is the Redis-based implementation of my rate limiter state store. It is marked as `@Primary`, so Spring prefers it over the in-memory store. However, it first checks the `redis-enabled` property. If Redis is disabled, it delegates to `InMemoryRateLimitStateStore`, which makes local development easier.

When Redis is enabled, this class stores live rate-limit state in Redis. For Token Bucket, it uses a Redis hash to store remaining tokens and timestamp. It executes a Lua script that reads the old state, calculates elapsed time, refills tokens, consumes one token if available, updates Redis, sets expiry, and returns whether the request is allowed.

For Sliding Window, it uses a Redis sorted set where request timestamps are stored as scores. The Lua script removes old timestamps outside the window, counts current requests, adds the current request if the limit is not reached, calculates reset time and retry-after time, and returns the final result.

The biggest reason for using Lua scripts is atomicity. Rate limiting needs multiple read-update-write operations, and if they are not atomic, concurrent requests can bypass the limit. Redis Lua scripts execute as a single atomic operation, so race conditions are avoided. This makes the rate limiter suitable for distributed production environments where multiple application instances share the same Redis state.

*/