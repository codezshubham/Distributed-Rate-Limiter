package com.systemdesign.ratelimiter.service.store;

import com.systemdesign.ratelimiter.dto.RateLimitOutcome;
import com.systemdesign.ratelimiter.model.RateLimitRule;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class InMemoryRateLimitStateStore implements RateLimitStateStore {
    /*
        So for every client/rule/endpoint, it stores:
        How many tokens are left?
        When was the bucket last refilled?
    */
    private final Map<String, TokenBucketState> tokenBuckets = new ConcurrentHashMap<>();

    //This stores request timestamps.
    // How many requests came in the current time window?
    private final Map<String, Deque<Long>> slidingWindows = new ConcurrentHashMap<>();

    public void clear() {
        tokenBuckets.clear();
        slidingWindows.clear();
    }

    @Override
    public synchronized RateLimitOutcome tokenBucket(RateLimitRule rule, String key, Instant now) {
        double capacity = rule.getBucketCapacity() == null ? rule.getLimitCount() : rule.getBucketCapacity();
        double refillRate = rule.getRefillRate() == null ? 1.0 : rule.getRefillRate().doubleValue();
        TokenBucketState currentState = tokenBuckets.getOrDefault(key, new TokenBucketState(capacity, now.toEpochMilli()));
        double elapsedSeconds = Math.max((now.toEpochMilli() - currentState.lastRefillAtMillis()) / 1000.0, 0);
        double refilledTokens = Math.min(capacity, currentState.tokens() + (elapsedSeconds * refillRate));
        boolean allowed = refilledTokens >= 1;
        double remainingTokens = allowed ? refilledTokens - 1 : refilledTokens;
        tokenBuckets.put(key, new TokenBucketState(remainingTokens, now.toEpochMilli()));

        long retryAfter = 0;
        if (!allowed && refillRate > 0) {
            retryAfter = Math.max((long) Math.ceil((1 - remainingTokens) / refillRate), 1);
        }

        return new RateLimitOutcome(
                true,
                allowed,
                false,
                rule.getName(),
                rule.getAlgorithm().name(),
                (int) capacity,
                Math.max((int) Math.floor(remainingTokens), 0),
                now.getEpochSecond() + Math.max(rule.getWindowSeconds(), 1),
                allowed ? 0 : retryAfter
        );
    }

    @Override
    public synchronized RateLimitOutcome slidingWindow(RateLimitRule rule, String key, Instant now) {
        long windowMillis = Duration.ofSeconds(Math.max(rule.getWindowSeconds(), 1)).toMillis();
        long nowMillis = now.toEpochMilli();
        long cutoff = nowMillis - windowMillis;
        Deque<Long> requests = slidingWindows.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        while (!requests.isEmpty() && requests.peekFirst() <= cutoff) {
            requests.removeFirst();
        }

        boolean allowed = requests.size() < rule.getLimitCount();
        if (allowed) {
            requests.addLast(nowMillis);
        }

        int currentCount = requests.size();
        long resetEpochSeconds = currentCount == 0
                ? now.getEpochSecond() + Math.max(rule.getWindowSeconds(), 1)
                : ((requests.peekFirst() + windowMillis + 999) / 1000);
        long retryAfter = 0;
        if (!allowed && !requests.isEmpty()) {
            retryAfter = Math.max((long) Math.ceil((requests.peekFirst() + windowMillis - nowMillis) / 1000.0), 1);
        }

        return toOutcome(
                rule,
                allowed,
                Math.max(rule.getLimitCount() - currentCount, 0),
                resetEpochSeconds,
                retryAfter
        );
    }

    private RateLimitOutcome toOutcome(
            RateLimitRule rule,
            boolean allowed,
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
                rule.getLimitCount(),
                remaining,
                resetEpochSeconds,
                allowed ? 0 : retryAfterSeconds
        );
    }

    private record TokenBucketState(double tokens, long lastRefillAtMillis) {
    }
}


/*
This class is responsible for **storing live rate-limit state in memory**.

It is used when Redis is disabled or when you want local testing.

```txt
Database stores rules/config.
This class stores live request state.
```

Example:

```txt
Database rule:
Login API → 5 requests per 60 seconds

This class stores:
This user/IP already made 4 requests in current 60 seconds
```

---

# 1. Class declaration

```java
@Component
public class InMemoryRateLimitStateStore implements RateLimitStateStore {
```

`@Component` means Spring will create an object of this class automatically.

`implements RateLimitStateStore` means this class provides implementation for:

```java
tokenBucket(...)
slidingWindow(...)
```

So this class supports both algorithms:

```txt
Token Bucket
Sliding Window
```

---

# 2. Two maps for storing state

```java
private final Map<String, TokenBucketState> tokenBuckets = new ConcurrentHashMap<>();
private final Map<String, Deque<Long>> slidingWindows = new ConcurrentHashMap<>();
```

There are two separate storages.

---

## First map: Token Bucket state

```java
Map<String, TokenBucketState> tokenBuckets
```

This stores Token Bucket state.

Example:

```txt
key = rate_limit:token:rule:4:endpoint:/api/search

value =
tokens = 7.5
lastRefillAtMillis = 1720000000000
```

So for every client/rule/endpoint, it stores:

```txt
How many tokens are left?
When was the bucket last refilled?
```

---

## Second map: Sliding Window state

```java
Map<String, Deque<Long>> slidingWindows
```

This stores request timestamps.

Example:

```txt
key = rate_limit:sliding:rule:2:endpoint:/api/auth/login

value =
[
  1720000000000,
  1720000005000,
  1720000010000
]
```

Each number represents request time in milliseconds.

So this tells:

```txt
How many requests came in the current time window?
```

---

# 3. `clear()` method

```java
public void clear() {
    tokenBuckets.clear();
    slidingWindows.clear();
}
```

This removes all stored in-memory rate-limit data.

Useful for:

```txt
testing
resetting limiter state
fresh start
```

Example:

```txt
Before clear:
IP has 0 tokens left

After clear:
No state exists, so next request starts fresh
```

---

# 4. Token Bucket method

```java
@Override
public synchronized RateLimitOutcome tokenBucket(RateLimitRule rule, String key, Instant now) {
```

This method applies **Token Bucket algorithm**.

It receives:

```txt
rule → rate-limit rule from database
key  → unique key for client/rule/endpoint
now  → current time
```

`synchronized` means only one thread can execute this method at a time.

Why?

Because multiple requests can come together. Without synchronization, two requests may update the same token count incorrectly.

---

## Step 1: Get bucket capacity

```java
double capacity = rule.getBucketCapacity() == null ? rule.getLimitCount() : rule.getBucketCapacity();
```

This decides maximum bucket size.

Meaning:

```txt
If bucketCapacity is available → use bucketCapacity
Otherwise → use limitCount
```

Example:

```txt
bucketCapacity = 10
capacity = 10
```

Capacity means:

```txt
Maximum number of tokens the bucket can hold.
```

---

## Step 2: Get refill rate

```java
double refillRate = rule.getRefillRate() == null ? 1.0 : rule.getRefillRate().doubleValue();
```

This decides how fast tokens are added back.

Example:

```txt
refillRate = 2.0
```

Meaning:

```txt
2 tokens are added per second.
```

If refill rate is missing, default is:

```txt
1 token per second
```

---

## Step 3: Get current bucket state

```java
TokenBucketState currentState = tokenBuckets.getOrDefault(
        key,
        new TokenBucketState(capacity, now.toEpochMilli())
);
```

This checks whether this client/rule already has a bucket.

If state exists:

```txt
Use old token count and old refill time.
```

If state does not exist:

```txt
Create a new full bucket.
```

Example first request:

```txt
tokens = 10
lastRefillAtMillis = current time
```

So first request starts with a full bucket.

---

## Step 4: Calculate elapsed time

```java
double elapsedSeconds = Math.max((now.toEpochMilli() - currentState.lastRefillAtMillis()) / 1000.0, 0);
```

This calculates:

```txt
How many seconds passed since last refill?
```

Example:

```txt
last refill = 12:00:00
now = 12:00:03

elapsedSeconds = 3
```

---

## Step 5: Refill tokens

```java
double refilledTokens = Math.min(
        capacity,
        currentState.tokens() + (elapsedSeconds * refillRate)
);
```

Formula:

```txt
new tokens = old tokens + elapsedSeconds × refillRate
```

But tokens cannot go above capacity.

Example:

```txt
capacity = 10
old tokens = 4
elapsedSeconds = 2
refillRate = 2

new tokens = 4 + 2 × 2 = 8
```

Another example:

```txt
capacity = 10
old tokens = 9
elapsedSeconds = 2
refillRate = 2

calculated tokens = 13
actual tokens = 10
```

Because bucket max capacity is 10.

---

## Step 6: Allow or block request

```java
boolean allowed = refilledTokens >= 1;
```

Each request needs 1 token.

So:

```txt
If tokens >= 1 → allow request
If tokens < 1  → block request
```

---

## Step 7: Consume token

```java
double remainingTokens = allowed ? refilledTokens - 1 : refilledTokens;
```

If request is allowed, consume 1 token.

Example:

```txt
refilledTokens = 8
request allowed
remainingTokens = 7
```

If request is blocked, token count stays same.

Example:

```txt
refilledTokens = 0.4
request blocked
remainingTokens = 0.4
```

---

## Step 8: Save updated state

```java
tokenBuckets.put(key, new TokenBucketState(remainingTokens, now.toEpochMilli()));
```

This saves the latest state back into memory.

Now next request will use this updated token count.

---

## Step 9: Calculate retry-after

```java
long retryAfter = 0;
if (!allowed && refillRate > 0) {
    retryAfter = Math.max((long) Math.ceil((1 - remainingTokens) / refillRate), 1);
}
```

If request is blocked, this calculates:

```txt
How many seconds until 1 token becomes available?
```

Example:

```txt
remainingTokens = 0
refillRate = 2 tokens/sec

retryAfter = ceil((1 - 0) / 2)
retryAfter = 1 second
```

Another example:

```txt
remainingTokens = 0.2
refillRate = 0.5 tokens/sec

retryAfter = ceil((1 - 0.2) / 0.5)
retryAfter = ceil(1.6)
retryAfter = 2 seconds
```

---

## Step 10: Return result

```java
return new RateLimitOutcome(
        true,
        allowed,
        false,
        rule.getName(),
        rule.getAlgorithm().name(),
        (int) capacity,
        Math.max((int) Math.floor(remainingTokens), 0),
        now.getEpochSecond() + Math.max(rule.getWindowSeconds(), 1),
        allowed ? 0 : retryAfter
);
```

This returns the final rate-limit decision.

Field meaning:

```txt
true                         → rule matched
allowed                      → request allowed or blocked
false                        → fail-open not applied
rule.getName()               → rule name
rule.getAlgorithm().name()   → TOKEN_BUCKET
(int) capacity               → max limit
remainingTokens              → remaining tokens
reset time                   → approximate reset timestamp
retryAfter                   → wait time if blocked
```

---

# 5. Token Bucket dry run

Suppose:

```txt
capacity = 10
refillRate = 2 tokens/sec
```

First request:

```txt
No old state
Bucket starts with 10 tokens
Request consumes 1 token
Remaining = 9
Allowed = true
```

Second request immediately:

```txt
Old tokens = 9
Elapsed time = 0
Refilled tokens = 9
Consume 1
Remaining = 8
Allowed = true
```

After 1 second:

```txt
Old tokens = 8
Elapsed time = 1 sec
Refill = 2 tokens
Refilled tokens = 10
Consume 1
Remaining = 9
Allowed = true
```

If bucket is empty:

```txt
Tokens = 0
Request comes
Allowed = false
Retry after = 1 second
```

---

# 6. Sliding Window method

```java
@Override
public synchronized RateLimitOutcome slidingWindow(RateLimitRule rule, String key, Instant now) {
```

This method applies **Sliding Window algorithm**.

Sliding Window is mostly used for sensitive APIs like:

```txt
login
OTP
password reset
```

It checks:

```txt
How many requests came in the last N seconds?
```

---

## Step 1: Convert window seconds to milliseconds

```java
long windowMillis = Duration.ofSeconds(Math.max(rule.getWindowSeconds(), 1)).toMillis();
```

Example:

```txt
windowSeconds = 60
windowMillis = 60000
```

`Math.max(..., 1)` ensures minimum window is 1 second.

---

## Step 2: Get current time

```java
long nowMillis = now.toEpochMilli();
```

This gives current time in milliseconds.

---

## Step 3: Calculate cutoff time

```java
long cutoff = nowMillis - windowMillis;
```

Cutoff means:

```txt
Requests older than this time should not be counted.
```

Example:

```txt
now = 12:01:30
window = 60 seconds

cutoff = 12:00:30
```

Only requests after `12:00:30` are counted.

---

## Step 4: Get request timestamp queue

```java
Deque<Long> requests = slidingWindows.computeIfAbsent(key, ignored -> new ArrayDeque<>());
```

This gets the request timestamp queue for this key.

If key does not exist, create a new empty queue.

Example queue:

```txt
[
  12:00:40,
  12:01:00,
  12:01:20
]
```

---

## Step 5: Remove old timestamps

```java
while (!requests.isEmpty() && requests.peekFirst() <= cutoff) {
    requests.removeFirst();
}
```

This removes requests outside the current window.

Example:

```txt
now = 12:01:30
window = 60 seconds
cutoff = 12:00:30
```

Before:

```txt
12:00:20
12:00:40
12:01:10
```

After removing old timestamp:

```txt
12:00:40
12:01:10
```

Because `12:00:20` is older than cutoff.

---

## Step 6: Check allowed or blocked

```java
boolean allowed = requests.size() < rule.getLimitCount();
```

Example:

```txt
limit = 5
current requests in window = 4

allowed = true
```

If:

```txt
limit = 5
current requests in window = 5

allowed = false
```

---

## Step 7: Add current timestamp if allowed

```java
if (allowed) {
    requests.addLast(nowMillis);
}
```

If request is allowed, add current request time.

Example:

Before:

```txt
12:00:40
12:01:10
```

Current request at:

```txt
12:01:30
```

After:

```txt
12:00:40
12:01:10
12:01:30
```

If request is blocked, current timestamp is not added.

---

## Step 8: Count current requests

```java
int currentCount = requests.size();
```

This is the number of valid requests in the current sliding window.

---

## Step 9: Calculate reset time

```java
long resetEpochSeconds = currentCount == 0
        ? now.getEpochSecond() + Math.max(rule.getWindowSeconds(), 1)
        : ((requests.peekFirst() + windowMillis + 999) / 1000);
```

Reset time means:

```txt
When will the oldest request expire?
```

Example:

```txt
oldest request = 12:00:40
window = 60 sec

reset time = 12:01:40
```

After this time, one request slot becomes available.

`+999` is used to round milliseconds up to the next second.

---

## Step 10: Calculate retry-after

```java
long retryAfter = 0;
if (!allowed && !requests.isEmpty()) {
    retryAfter = Math.max((long) Math.ceil((requests.peekFirst() + windowMillis - nowMillis) / 1000.0), 1);
}
```

If blocked, this calculates:

```txt
How many seconds should the client wait?
```

Example:

```txt
oldest request = 12:00:40
window = 60 sec
now = 12:01:30

oldest expires at = 12:01:40

retryAfter = 10 seconds
```

---

## Step 11: Return outcome

```java
return toOutcome(
        rule,
        allowed,
        Math.max(rule.getLimitCount() - currentCount, 0),
        resetEpochSeconds,
        retryAfter
);
```

Remaining requests:

```txt
remaining = limit - currentCount
```

Example:

```txt
limit = 5
currentCount = 3
remaining = 2
```

If blocked:

```txt
limit = 5
currentCount = 5
remaining = 0
```

---

# 7. Helper method `toOutcome()`

```java
private RateLimitOutcome toOutcome(
        RateLimitRule rule,
        boolean allowed,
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
            rule.getLimitCount(),
            remaining,
            resetEpochSeconds,
            allowed ? 0 : retryAfterSeconds
    );
}
```

This method creates the `RateLimitOutcome` object for Sliding Window.

It avoids repeating the same object creation code again and again.

It returns:

```txt
matched = true
allowed = true/false
failOpenApplied = false
ruleName = rule.getName()
algorithm = rule.getAlgorithm().name()
limit = rule.getLimitCount()
remaining = remaining requests
resetEpochSeconds = reset time
retryAfterSeconds = 0 if allowed, otherwise retryAfter
```

---

# 8. TokenBucketState record

```java
private record TokenBucketState(double tokens, long lastRefillAtMillis) {
}
```

This is a small immutable data holder.

It stores:

```txt
tokens
lastRefillAtMillis
```

Example:

```txt
tokens = 6.5
lastRefillAtMillis = 1720000000000
```

Why `double tokens`?

Because tokens can be fractional.

Example:

```txt
refillRate = 0.5 tokens/sec
```

After 1 second:

```txt
tokens = 0.5
```

After 2 seconds:

```txt
tokens = 1.0
```

So `double` makes sense.

---

# 9. Complete flow summary

For Token Bucket:

```txt
Request comes
 ↓
Get bucket state using key
 ↓
Calculate elapsed time
 ↓
Refill tokens
 ↓
If tokens >= 1:
      allow request
      consume 1 token
   else:
      block request
      calculate retryAfter
 ↓
Save updated bucket state
 ↓
Return RateLimitOutcome
```

For Sliding Window:

```txt
Request comes
 ↓
Get timestamp queue using key
 ↓
Remove old timestamps outside window
 ↓
Check current request count
 ↓
If count < limit:
      allow request
      add current timestamp
   else:
      block request
      calculate retryAfter
 ↓
Return RateLimitOutcome
```

---

# 10. Important limitation

This is **in-memory** storage.

So:

```txt
If application restarts → all state is lost.
If multiple instances run → each instance has separate state.
```

That is why this is good for:

```txt
local development
testing
single instance deployment
```

But for production/distributed systems, Redis is better:

```txt
multiple app instances
        ↓
shared Redis state
        ↓
consistent rate limiting
```

---

# Interview-ready explanation

`InMemoryRateLimitStateStore` stores live rate-limit state inside Java memory. It supports both Token Bucket and Sliding Window algorithms. For Token Bucket, it stores remaining tokens and last refill time in a `ConcurrentHashMap`. When a request comes, it calculates elapsed time, refills tokens based on the refill rate, checks whether at least one token is available, consumes one token if allowed, and returns a `RateLimitOutcome`.

For Sliding Window, it stores request timestamps in a queue. On every request, it removes old timestamps outside the configured time window, checks the current request count, and allows the request only if the count is less than the configured limit. If the limit is exceeded, it calculates retry-after time based on when the oldest request will expire.

This implementation is simple and useful for local development, but it is not suitable for distributed production systems because each application instance has its own memory. For production, Redis is better because all instances can share the same rate-limit state.

*/