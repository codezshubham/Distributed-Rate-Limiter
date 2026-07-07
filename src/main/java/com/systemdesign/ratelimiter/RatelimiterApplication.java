package com.systemdesign.ratelimiter;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class RatelimiterApplication {

	public static void main(String[] args) {
		SpringApplication.run(RatelimiterApplication.class, args);
	}

}


/*
Below is the **complete application flow** of your Spring Boot Rate Limiter project from startup to request handling.

---

# 1. Project purpose

Your application is a **Spring Boot API Rate Limiter**.

It protects APIs from too many requests by applying rules like:

```txt
/api/auth/login      → only 5 requests per 60 seconds
/api/auth/send-otp   → only 3 requests per 60 seconds
/api/search          → Token Bucket limit
All IPs              → global IP-based limit
```

High-level architecture:

```txt
Client / Postman / Browser
        ↓
Spring Boot App
        ↓
Security Filters
        ↓
RateLimiterFilter
        ↓
Rule Resolver
        ↓
RateLimiterService
        ↓
Algorithm Handler
        ↓
Redis / In-memory Store
        ↓
Controller
        ↓
Response
```

---

# 2. Application startup flow

When you run:

```bash
.\mvnw.cmd spring-boot:run
```

this happens:

```txt
Maven Wrapper starts
 ↓
Maven reads pom.xml
 ↓
Dependencies are downloaded/checked
 ↓
Java code is compiled
 ↓
Spring Boot main class starts
 ↓
application.properties is loaded
 ↓
Spring creates beans
 ↓
Database is configured
 ↓
Redis config is loaded
 ↓
Security config is loaded
 ↓
RateLimiterFilter is registered
 ↓
DataInitializer seeds rules
 ↓
Tomcat starts on port 7171
 ↓
Application becomes ready
```

Your app runs on:

```txt
http://localhost:7171
```

because in `application.properties`:

```properties
server.port=7171
```

---

# 3. Configuration loading flow

Spring Boot reads `application.properties`.

Important configs:

```properties
spring.application.name=ratelimiter
server.port=7171
```

This sets app name and port.

Database config:

```properties
spring.datasource.url=${SPRING_DATASOURCE_URL:jdbc:h2:file:./data/ratelimiter;AUTO_SERVER=TRUE}
spring.datasource.username=${SPRING_DATASOURCE_USERNAME:sa}
spring.datasource.password=${SPRING_DATASOURCE_PASSWORD:}
spring.datasource.driver-class-name=${SPRING_DATASOURCE_DRIVER_CLASS_NAME:org.h2.Driver}
```

Meaning:

```txt
If environment variables are provided → use them
Otherwise → use H2 database
```

So by default, it uses H2.

But if you provide MySQL/PostgreSQL env variables, it can use those instead.

Redis config:

```properties
app.ratelimiter.redis-enabled=false
```

Meaning by default:

```txt
Redis disabled
Use in-memory fallback
```

Rate limiter config:

```properties
app.ratelimiter.enabled=true
app.ratelimiter.seed-default-rules=true
app.ratelimiter.default-fail-open=true
```

Meaning:

```txt
Rate limiter is enabled
Default rules will be inserted
If limiter fails on non-sensitive API, request can be allowed
```

---

# 4. Spring creates beans

During startup, Spring scans classes annotated with:

```java
@Component
@Service
@Configuration
@Repository
@RestController
```

It creates objects/beans for files like:

```txt
RateLimiterFilter
DefaultRateLimiterService
RateLimitRuleResolver
TokenBucketRateLimiter
SlidingWindowRateLimiter
RedisRateLimitStateStore
InMemoryRateLimitStateStore
RateLimitMetrics
JwtTokenService
ApiController
```

Important:

```txt
Bean creation happens at startup.
Actual methods run later when request comes.
```

Example:

```txt
ApiController object is created at startup.
But listProducts() runs only when GET /api/products is called.
```

---

# 5. Database setup flow

Your project uses JPA/Hibernate.

Entity:

```txt
RateLimitRule.java
```

becomes database table:

```txt
rate_limit_rules
```

Because of:

```java
@Entity
@Table(name = "rate_limit_rules")
```

The table stores rules like:

```txt
Global IP Token Bucket
Login Sliding Window
Send OTP Sliding Window
Search Token Bucket
```

Hibernate creates or updates this table because:

```properties
spring.jpa.hibernate.ddl-auto=update
```

So startup flow:

```txt
Spring Boot starts
 ↓
Connects to H2/MySQL
 ↓
Hibernate checks RateLimitRule entity
 ↓
Creates/updates rate_limit_rules table
```

---

# 6. DataInitializer startup flow

`DataInitializer.java` runs at startup.

It has two runners:

```java
@Order(0)
ApplicationRunner migrateLegacyRateLimitRules
```

and:

```java
@Order(1)
CommandLineRunner seedRateLimitRules
```

Execution:

```txt
First → legacy migration runs
Second → default rules are inserted/updated
```

## What migration does

It cleans old rules:

```txt
Deletes old admin rules
Converts FIXED_WINDOW to SLIDING_WINDOW
Updates algorithm constraints
Fixes missing token bucket values
```

## What seeding does

It inserts or updates these default rules:

```txt
1. Global IP Token Bucket
2. Login Sliding Window
3. Send OTP Sliding Window
4. Search Token Bucket
```

So after startup, DB has rules like:

```txt
Global IP Token Bucket
IP
*
TOKEN_BUCKET
limit 10
window 60
refillRate 2
bucketCapacity 10
```

```txt
Login Sliding Window
ENDPOINT
/api/auth/login
SLIDING_WINDOW
limit 5
window 60
```

```txt
Send OTP Sliding Window
ENDPOINT
/api/auth/send-otp
SLIDING_WINDOW
limit 3
window 60
```

```txt
Search Token Bucket
ENDPOINT
/api/search
TOKEN_BUCKET
limit 10
window 60
refillRate 2
bucketCapacity 10
```

Important:

```txt
DataInitializer does not run on every request.
It runs only at startup.
```

Its job is to prepare rules.

---

# 7. FilterConfig startup flow

`FilterConfig.java` registers your rate limiter filter.

It says:

```java
registration.addUrlPatterns("/api/*");
registration.setOrder(0);
```

Meaning:

```txt
RateLimiterFilter should run only for /api/* requests.
```

So these APIs are rate-limited:

```txt
/api/products
/api/orders
/api/search
/api/auth/login
/api/auth/send-otp
```

But these are not rate-limited:

```txt
/actuator/health
/actuator/prometheus
/h2-console
```

So startup flow:

```txt
Spring creates RateLimiterFilter
 ↓
FilterConfig registers it
 ↓
Filter applies to /api/*
 ↓
Tomcat starts
```

---

# 8. Security and JWT flow

Your project has `JwtTokenService.java`.

It creates token-like JWTs.

Login flow:

```txt
POST /api/auth/login
 ↓
ApiController.login()
 ↓
Roles assigned
 ↓
JwtTokenService.issueToken()
 ↓
JwtTokenService.serialize()
 ↓
JWT returned to client
```

JWT contains:

```txt
sub   → username
roles → USER / ADMIN
exp   → expiry time
```

Example:

```json
{
  "sub": "shubham",
  "roles": ["USER"],
  "exp": 1720000000
}
```

JWT helps identify users for user-based rate limiting.

Important:

```txt
In your project, login is demo-based.
Password is not verified from DB.
```

For production, you would add:

```txt
User table
PasswordEncoder
AuthenticationManager
JWT authentication filter
```

---

# 9. API Controller flow

`ApiController.java` exposes sample APIs.

APIs:

```txt
GET  /api/products
GET  /api/orders
GET  /api/search?q=...
POST /api/auth/login
POST /api/auth/send-otp
```

These are not the rate limiter logic.

They are APIs used to test the rate limiter.

Flow for `/api/products`:

```txt
Request comes
 ↓
RateLimiterFilter checks limit
 ↓
If allowed
 ↓
ApiController.listProducts()
 ↓
Returns hardcoded product list
```

If blocked:

```txt
Request comes
 ↓
RateLimiterFilter blocks
 ↓
429 Too Many Requests
 ↓
ApiController does not execute
```

---

# 10. Request enters application

Suppose client calls:

```http
GET http://localhost:7171/api/search?q=laptop
```

First request reaches:

```txt
Embedded Tomcat
```

Then goes through:

```txt
Servlet filter chain
```

Because URL matches:

```txt
/api/*
```

your `RateLimiterFilter` runs.

---

# 11. RateLimiterFilter flow

`RateLimiterFilter.java` is the main gatekeeper.

It extends:

```java
OncePerRequestFilter
```

Meaning:

```txt
It runs once per request.
```

Flow:

```txt
Request enters RateLimiterFilter
 ↓
Check if rate limiter is enabled
 ↓
Build RateLimitContext
 ↓
Record total request metric
 ↓
Call RateLimiterService.evaluate()
 ↓
Receive outcome
 ↓
Add rate-limit headers
 ↓
If blocked → return 429
 ↓
If allowed → continue filter chain
```

Important code idea:

```java
RateLimitOutcome outcome = rateLimiterService.evaluate(context);
```

If allowed:

```java
filterChain.doFilter(request, response);
```

If blocked:

```txt
Return 429 Too Many Requests
```

Response example:

```json
{
  "success": false,
  "message": "Too many requests",
  "retryAfterSeconds": 30
}
```

---

# 12. Context creation flow

Before applying any rule, the app needs to know:

```txt
Who is making the request?
Which endpoint is being called?
Which HTTP method is used?
```

That is handled by:

```txt
ClientIdentifierResolver
ClientRequestContextResolver
RateLimitContext
```

## ClientIdentifierResolver

Finds client IP.

It first checks:

```http
X-Forwarded-For
```

If present, uses first IP.

Otherwise uses:

```java
request.getRemoteAddr()
```

Why?

Because in production, request may come through:

```txt
Client
 ↓
Load Balancer / Proxy / NGINX
 ↓
Spring Boot App
```

In such cases, real client IP is often in `X-Forwarded-For`.

## ClientRequestContextResolver

Builds complete context:

```txt
clientIp
userId
apiKey
endpoint
method
```

It checks:

```txt
X-User-Id header
X-API-Key header
Spring Security Authentication
Request URI
HTTP method
```

Example request:

```http
GET /api/search?q=laptop
X-User-Id: shubham
X-API-Key: abc123
X-Forwarded-For: 49.36.10.15
```

Context becomes:

```txt
clientIp = 49.36.10.15
userId   = shubham
apiKey   = abc123
endpoint = /api/search
method   = GET
```

This is stored in:

```txt
RateLimitContext
```

---

# 13. Rule resolving flow

Now the app has context.

Next question:

```txt
Which rate-limit rule applies to this request?
```

This is handled by:

```txt
RateLimitRuleResolver.java
```

Flow:

```txt
Fetch active rules from DB
 ↓
Compare each rule with RateLimitContext
 ↓
Keep matching rules
 ↓
Sort by priority
 ↓
Return matched rules
```

It uses repository:

```txt
RateLimitRuleRepository
```

which has:

```java
findByActiveTrueOrderByCreatedAtAsc()
```

Priority order:

```txt
1. ENDPOINT
2. API_KEY
3. USER
4. IP
```

Why?

Because endpoint-specific rules are more specific than global IP rules.

Example request:

```http
GET /api/search?q=laptop
```

Matched rules:

```txt
Search Token Bucket
Global IP Token Bucket
```

Because:

```txt
Search Token Bucket matches /api/search
Global IP Token Bucket matches all IPs using *
```

Sorted:

```txt
1. Search Token Bucket
2. Global IP Token Bucket
```

---

# 14. Service decision flow

Now `DefaultRateLimiterService.java` evaluates the request.

Flow:

```txt
RateLimiterService.evaluate(context)
 ↓
Check if rate limiter enabled
 ↓
Start latency metric timer
 ↓
Resolve matching rules
 ↓
For each matched rule:
      choose algorithm handler
      evaluate rule
      if blocked → return blocked outcome
 ↓
If all rules allowed → return allowed outcome
 ↓
Stop latency timer
```

Important:

```txt
One request can match multiple rules.
The request must pass all matched rules.
```

Example:

```txt
GET /api/search
```

must pass:

```txt
Search Token Bucket
Global IP Token Bucket
```

If any one blocks, request is blocked.

---

# 15. Algorithm selection flow

Your algorithms implement:

```txt
RateLimitAlgorithmHandler
```

Interface methods:

```java
boolean supports(RateLimitRule rule);
RateLimitOutcome evaluate(RateLimitRule rule, RateLimitContext context);
```

Available handlers:

```txt
TokenBucketRateLimiter
SlidingWindowRateLimiter
```

Selection:

```txt
If rule.algorithm = TOKEN_BUCKET
   → use TokenBucketRateLimiter

If rule.algorithm = SLIDING_WINDOW
   → use SlidingWindowRateLimiter
```

This is Strategy Pattern.

Good because if later you add:

```txt
LEAKY_BUCKET
FIXED_WINDOW
```

you can create new handler class without changing main service much.

---

# 16. Rate limit key building flow

Before storing state, the app creates a unique key using:

```txt
RateLimitKeyBuilder.java
```

Key includes:

```txt
algorithm
rule id
target type
subject
scope
```

Example global IP key:

```txt
rate_limit:token:rule:1:ip:127.0.0.1:all
```

Meaning:

```txt
Token Bucket state
for rule 1
for IP 127.0.0.1
global scope
```

Example search endpoint key:

```txt
rate_limit:token:rule:4:endpoint:_api_search:_api_search
```

This key is used in:

```txt
In-memory map
or Redis
```

to track request state.

---

# 17. Token Bucket flow

Used by:

```txt
Global IP Token Bucket
Search Token Bucket
```

Token Bucket idea:

```txt
Bucket has tokens.
Each request consumes 1 token.
Tokens refill over time.
If token available → allow.
If no token → block.
```

Example:

```txt
capacity = 10
refillRate = 2 tokens/sec
```

Initial state:

```txt
tokens = 10
```

10 quick requests:

```txt
tokens become 0
```

11th request:

```txt
blocked
```

After some time:

```txt
tokens refill
request allowed again
```

Flow:

```txt
TokenBucketRateLimiter.evaluate()
 ↓
Build key
 ↓
Call stateStore.tokenBucket()
 ↓
Read current token state
 ↓
Calculate elapsed time
 ↓
Refill tokens
 ↓
If tokens >= 1:
      consume token
      allow
   else:
      block
 ↓
Return RateLimitOutcome
```

Good for:

```txt
Search APIs
Read APIs
Burst-friendly APIs
```

---

# 18. Sliding Window flow

Used by:

```txt
Login Sliding Window
Send OTP Sliding Window
```

Sliding Window idea:

```txt
Count requests in the last N seconds.
If count < limit → allow.
If count >= limit → block.
```

Example:

```txt
limit = 5
window = 60 seconds
```

At any time, it checks:

```txt
How many requests happened in the last 60 seconds?
```

Flow:

```txt
SlidingWindowRateLimiter.evaluate()
 ↓
Build key
 ↓
Call stateStore.slidingWindow()
 ↓
Remove old timestamps outside window
 ↓
Count current requests in window
 ↓
If count < limit:
      add current timestamp
      allow
   else:
      block
 ↓
Return RateLimitOutcome
```

Good for:

```txt
Login APIs
OTP APIs
Password reset
Sensitive endpoints
```

Because it is stricter than Token Bucket.

---

# 19. State store flow

Important distinction:

```txt
Database stores rules.
State store stores live counters/tokens/timestamps.
```

Your project has:

```txt
RateLimitStateStore interface
InMemoryRateLimitStateStore
RedisRateLimitStateStore
```

## In-memory mode

When:

```properties
app.ratelimiter.redis-enabled=false
```

state is stored inside Java memory.

Token Bucket state:

```txt
Map<String, TokenBucketState>
```

Sliding Window state:

```txt
Map<String, Deque<Long>>
```

Good for:

```txt
Local development
Single app instance
Testing
```

Limitation:

```txt
If app restarts, state is lost.
If multiple instances run, each has separate state.
```

## Redis mode

When:

```properties
app.ratelimiter.redis-enabled=true
```

state is stored in Redis.

Token Bucket uses Redis hash:

```txt
tokens
timestamp
```

Sliding Window uses Redis sorted set:

```txt
timestamp as score
request id as member
```

Redis uses Lua scripts so operations are atomic.

Why atomic?

Because multiple requests can come at the same time.

Without atomic operation:

```txt
Two requests may both see 1 token
Both get allowed
Limit breaks
```

Lua avoids that.

Redis is production-friendly because:

```txt
Multiple app instances share same Redis state.
```

---

# 20. RateLimitOutcome flow

Every algorithm returns:

```txt
RateLimitOutcome
```

It contains:

```txt
matched
allowed
failOpenApplied
ruleName
algorithm
limit
remaining
resetEpochSeconds
retryAfterSeconds
```

Example allowed outcome:

```txt
matched = true
allowed = true
ruleName = Search Token Bucket
algorithm = TOKEN_BUCKET
limit = 10
remaining = 7
resetEpochSeconds = ...
retryAfterSeconds = 0
```

Example blocked outcome:

```txt
matched = true
allowed = false
ruleName = Login Sliding Window
algorithm = SLIDING_WINDOW
limit = 5
remaining = 0
retryAfterSeconds = 45
```

Filter uses this outcome to build headers and response.

---

# 21. Response headers flow

If a rule matches, `RateLimiterFilter` adds headers:

```http
X-RateLimit-Limit: 10
X-RateLimit-Remaining: 7
X-RateLimit-Reset: 1720000000
X-RateLimit-Rule: Search Token Bucket
```

If blocked, it also adds:

```http
Retry-After: 45
```

Then returns:

```http
429 Too Many Requests
```

With body:

```json
{
  "success": false,
  "message": "Too many requests",
  "retryAfterSeconds": 45
}
```

---

# 22. Fail-open / fail-closed flow

Your config:

```properties
app.ratelimiter.default-fail-open=true
```

This means:

```txt
If rate limiter fails internally, allow request for non-sensitive APIs.
```

Example:

```txt
Redis down
/api/search request
rule.sensitive = false
fail-open = true
```

Result:

```txt
Request allowed
Header may show fail-open policy
```

But for sensitive rules:

```txt
/api/auth/login
/api/auth/send-otp
```

If Redis fails:

```txt
Sensitive = true
Request blocked
```

Why?

Because login and OTP should not be opened during limiter failure.

So:

```txt
Non-sensitive API + limiter failure → allow
Sensitive API + limiter failure → block
```

This is a good availability + security tradeoff.

---

# 23. Metrics flow

Your app records metrics using:

```txt
RateLimitMetrics.java
```

It tracks:

```txt
total_requests
allowed_requests
blocked_requests
redis_errors
rate_limiter_latency
```

Flow:

```txt
Request enters filter
 ↓
total_requests incremented
 ↓
Service evaluates request
 ↓
allowed_requests or blocked_requests incremented
 ↓
Redis errors counted if any
 ↓
Latency timer recorded
```

Spring Boot Actuator exposes metrics at:

```txt
/actuator/prometheus
```

Prometheus scrapes:

```txt
http://app:7171/actuator/prometheus
```

Grafana reads Prometheus and shows dashboard.

Monitoring flow:

```txt
Spring Boot App
 ↓
/actuator/prometheus
 ↓
Prometheus
 ↓
Grafana
```

Dashboard shows:

```txt
Total request rate
Allowed vs blocked requests
Rate limiter latency
Redis error rate
Blocked requests by endpoint
```

---

# 24. Full example 1: `/api/search`

Request:

```http
GET /api/search?q=laptop
```

Full flow:

```txt
Client sends GET /api/search
 ↓
Tomcat receives request
 ↓
Spring filter chain starts
 ↓
RateLimiterFilter runs because URL is /api/*
 ↓
Rate limiter enabled? yes
 ↓
ClientRequestContextResolver builds context:
      clientIp = 127.0.0.1
      endpoint = /api/search
      method = GET
 ↓
RateLimitMetrics.total(/api/search)
 ↓
DefaultRateLimiterService.evaluate(context)
 ↓
RateLimitRuleResolver fetches active rules from DB
 ↓
Matched rules:
      Search Token Bucket
      Global IP Token Bucket
 ↓
First rule: Search Token Bucket
 ↓
TokenBucketRateLimiter selected
 ↓
RateLimitKeyBuilder builds key
 ↓
StateStore checks token bucket state
 ↓
If token available:
      consume token
      return allowed
 ↓
Second rule: Global IP Token Bucket
 ↓
TokenBucketRateLimiter selected again
 ↓
StateStore checks global IP bucket
 ↓
If token available:
      consume token
      return allowed
 ↓
All rules allowed
 ↓
Service records allowed metric
 ↓
Filter adds X-RateLimit headers
 ↓
filterChain.doFilter()
 ↓
ApiController.search()
 ↓
SearchResponse returned
 ↓
Jackson converts response to JSON
 ↓
Client receives response
```

If token is not available:

```txt
Filter returns 429
Controller does not execute
```

---

# 25. Full example 2: `/api/auth/login`

Request:

```http
POST /api/auth/login
```

Flow:

```txt
Client sends login request
 ↓
Tomcat receives request
 ↓
RateLimiterFilter runs
 ↓
Context created:
      endpoint = /api/auth/login
      method = POST
      clientIp = 127.0.0.1
 ↓
Rule resolver finds:
      Login Sliding Window
      Global IP Token Bucket
 ↓
Login Sliding Window evaluated first
 ↓
SlidingWindowRateLimiter selected
 ↓
StateStore checks recent login timestamps
 ↓
If less than 5 requests in last 60 seconds:
      add current timestamp
      allow
 ↓
Then Global IP Token Bucket is checked
 ↓
If also allowed
 ↓
Request reaches ApiController.login()
 ↓
Roles assigned:
      admin username → ADMIN, USER
      normal username → USER
 ↓
JwtTokenService.issueToken()
 ↓
JwtTokenService.serialize()
 ↓
AuthResponse returned with token
```

If login request count exceeds 5 in 60 seconds:

```txt
SlidingWindowRateLimiter blocks
 ↓
Service returns blocked outcome
 ↓
Filter returns 429
 ↓
ApiController.login() does not run
```

---

# 26. Full example 3: `/api/auth/send-otp`

Request:

```http
POST /api/auth/send-otp
```

Matched rules:

```txt
Send OTP Sliding Window
Global IP Token Bucket
```

OTP rule:

```txt
3 requests per 60 seconds
```

Flow:

```txt
Request comes
 ↓
RateLimiterFilter
 ↓
Context created
 ↓
Rule resolver finds OTP rule
 ↓
SlidingWindowRateLimiter checks timestamps
 ↓
If count < 3:
      allow
      ApiController.sendOtp()
      return "OTP sent"
 ↓
If count >= 3:
      return 429
```

This protects OTP from spam.

---

# 27. Full example 4: `/api/products`

Request:

```http
GET /api/products
```

Matched rules:

```txt
Global IP Token Bucket
```

Because there is no endpoint-specific products rule by default.

Flow:

```txt
Request comes
 ↓
RateLimiterFilter
 ↓
Context endpoint = /api/products
 ↓
Rule resolver checks DB
 ↓
Global IP Token Bucket matches because targetValue = *
 ↓
TokenBucketRateLimiter checks IP bucket
 ↓
If allowed:
      ApiController.listProducts()
 ↓
If blocked:
      429
```

---

# 28. If no rule matches

Suppose request is:

```http
GET /api/unknown
```

If no rule matches:

```txt
RateLimitRuleResolver returns empty list
 ↓
DefaultRateLimiterService returns allowed outcome
 ↓
Request continues
```

But if no controller exists, then later Spring returns:

```txt
404 Not Found
```

Rate limiter itself does not block if no rule matches.

---

# 29. Docker flow

Your Docker setup can run:

```txt
Spring Boot app
Database
Redis
Prometheus
Grafana
```

Docker flow:

```txt
docker-compose up
 ↓
Redis starts
 ↓
Database starts
 ↓
Spring Boot app starts
 ↓
Prometheus starts
 ↓
Grafana starts
```

Inside Docker network:

```txt
Prometheus uses app:7171
Grafana uses prometheus:9090
Spring app uses redis:6379
```

Not localhost, because containers talk by service names.

---

# 30. Complete end-to-end mental model

Keep this in mind:

```txt
application.properties
    ↓
Loads config: port, DB, Redis, rate limiter settings

DataInitializer
    ↓
Creates default rules in DB

FilterConfig
    ↓
Registers RateLimiterFilter for /api/*

RateLimiterFilter
    ↓
Intercepts API requests

ClientRequestContextResolver
    ↓
Extracts IP/user/API key/endpoint/method

RateLimitRuleResolver
    ↓
Finds matching active DB rules

DefaultRateLimiterService
    ↓
Chooses algorithm and evaluates rules

TokenBucketRateLimiter / SlidingWindowRateLimiter
    ↓
Delegates actual state check to store

InMemoryRateLimitStateStore / RedisRateLimitStateStore
    ↓
Stores live tokens/timestamps

RateLimitOutcome
    ↓
Says allowed or blocked

RateLimiterFilter
    ↓
Adds headers or returns 429

ApiController
    ↓
Executes only if request allowed

RateLimitMetrics
    ↓
Records total/allowed/blocked/latency/Redis errors

Actuator + Prometheus + Grafana
    ↓
Shows monitoring dashboard
```

---

# 31. Interview-ready complete explanation

My project is a Spring Boot based API Rate Limiter. When the application starts, Spring Boot loads configuration from `application.properties`, connects to the database, configures Redis if enabled, creates all required beans, and starts embedded Tomcat on port `7171`. The database stores rate-limit rules through the `RateLimitRule` entity. During startup, `DataInitializer` seeds default rules like Global IP Token Bucket, Login Sliding Window, Send OTP Sliding Window, and Search Token Bucket.

For request processing, `FilterConfig` registers `RateLimiterFilter` only for `/api/*` endpoints. So every API request first passes through this filter before reaching the controller. The filter checks whether rate limiting is enabled, builds a `RateLimitContext` using client IP, user ID, API key, endpoint, and HTTP method, and then calls `DefaultRateLimiterService`.

The service uses `RateLimitRuleResolver` to fetch active rules from the database and find which rules match the current request. Rules are matched by target type such as IP, endpoint, user, or API key, and sorted by priority. Then the service selects the correct algorithm handler based on the rule algorithm. If the rule uses Token Bucket, `TokenBucketRateLimiter` is used. If it uses Sliding Window, `SlidingWindowRateLimiter` is used.

The algorithm handlers build a unique key using `RateLimitKeyBuilder` and then call the state store. The state store can be in-memory for local development or Redis for production. In Token Bucket, the store tracks remaining tokens and last refill time. In Sliding Window, it tracks request timestamps within the current time window. Based on this state, it returns a `RateLimitOutcome` saying whether the request is allowed or blocked.

If the request is allowed, the filter adds rate-limit headers and forwards the request to the controller. If the request exceeds the limit, the filter returns `429 Too Many Requests` with a `Retry-After` header and JSON error response, so the controller does not execute. The project also records metrics like total requests, allowed requests, blocked requests, Redis errors, and rate limiter latency using Micrometer. These metrics are exposed through Spring Boot Actuator and can be scraped by Prometheus and visualized in Grafana.

So the complete flow is: request comes to the filter, context is built, matching rules are resolved from the database, the correct algorithm is applied using Redis or memory state, and then the request is either allowed to reach the controller or blocked with a `429` response.

*/