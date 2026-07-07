# Rate Limiter System Design Project

Spring Boot rate limiter demo with:

- filter-based request interception
- token bucket and sliding window algorithms
- Redis-backed atomic operations with Lua scripts
- seeded rules stored in PostgreSQL or H2
- `429 Too Many Requests` responses with rate limit headers
- Redis fail-open or fail-closed behavior based on rule sensitivity
- Actuator, Prometheus, Grafana, Docker Compose, and k6

## Architecture

```txt
Client
  -> RateLimiterFilter
  -> Rule Resolver
  -> Algorithm Engine
  -> Redis Lua / In-Memory Store
  -> Controller
  -> RateLimit Headers / 429
```

## What Is Implemented

Current APIs:

- `GET /api/products`
- `GET /api/orders`
- `GET /api/search?q=...`
- `POST /api/auth/login`
- `POST /api/auth/send-otp`

Current seeded rules:

- global IP token bucket: capacity `10`, refill `2 tokens/second`
- login sliding window: `5` requests per `60` seconds
- send OTP sliding window: `3` requests per `60` seconds
- search endpoint token bucket: capacity `10`, refill `2 tokens/second`

## Run Locally

### 1. Start with simple local mode

This uses H2 and in-memory limiter state.

```powershell
$env:JAVA_HOME="C:\Program Files\Java\jdk-22"
.\mvnw.cmd spring-boot:run
```

App URL:

- `http://localhost:7171`

Useful local pages:

- H2 console: `http://localhost:7171/h2-console`
- Actuator health: `http://localhost:7171/actuator/health`
- Prometheus scrape endpoint: `http://localhost:7171/actuator/prometheus`

### 2. Start the full stack

This uses PostgreSQL, Redis, Prometheus, and Grafana.

```bash
docker compose up --build
```

Useful full-stack URLs:

- App: `http://localhost:7171`
- Prometheus: `http://localhost:9090`
- Grafana: `http://localhost:3000`

Grafana login:

- username: `admin`
- password: `admin`

## Postman Testing

Import the collection from:

- `postman/RateLimiter.postman_collection.json`

Collection variable:

- `baseUrl = http://localhost:7171`

### Recommended test flow

1. Run `Products`
2. Run `Search`
3. Run `Send OTP` four times

Expected:

- first 3 OTP requests: `200 OK`
- fourth OTP request: `429 Too Many Requests`

### Important Postman note for IP-based rules

The app supports `X-Forwarded-For`, so you can simulate different client IPs directly from Postman.

Examples used in the collection:

- `203.0.113.10`
- `203.0.113.30`
- `203.0.113.40`

### Manual Postman examples

#### Login example

`POST {{baseUrl}}/api/auth/login`

```json
{
  "username": "admin-user",
  "password": "secret"
}
```

#### Trigger OTP sliding window

`POST {{baseUrl}}/api/auth/send-otp`

Headers:

- `Content-Type: application/json`
- `X-Forwarded-For: 203.0.113.30`

Body:

```json
{
  "destination": "demo@example.com"
}
```

Run it 4 times inside one minute.

Expected:

- first 3 requests: `200 OK`
- fourth request: `429 Too Many Requests`

### Rate limit headers to check in Postman

Allowed requests return headers like:

```http
X-RateLimit-Limit: 100
X-RateLimit-Remaining: 72
X-RateLimit-Reset: 1783074300
X-RateLimit-Rule: Global IP Limit
```

Blocked requests return:

```http
429 Too Many Requests
Retry-After: 30
```

Response body:

```json
{
  "success": false,
  "message": "Too many requests",
  "retryAfterSeconds": 30
}
```

## Redis Mode

Local default:

- `app.ratelimiter.redis-enabled=false`

Docker Compose default:

- `APP_RATELIMITER_REDIS_ENABLED=true`

When Redis mode is enabled:

- token bucket uses atomic Lua refill + consume

## Redis Failure Strategy

Implemented policy:

- non-sensitive rules: fail open
- sensitive rules: fail closed

Sensitive seeded rules:

- `/api/auth/login`
- `/api/auth/send-otp`

## Monitoring

Exposed metrics include:

- `total_requests`
- `allowed_requests`
- `blocked_requests`
- `redis_errors`
- `rate_limiter_latency`

Grafana dashboard is pre-provisioned from:

- `monitoring/grafana/dashboards/rate-limiter-dashboard.json`

## Load Testing

Install k6, then run:

```bash
k6 run load-tests/rate-limit-smoke.js
```

The script hammers `POST /api/auth/send-otp` with the same forwarded IP so you can see `200` and `429` responses in one short run.

## Tests

Run the automated tests with:

```powershell
$env:JAVA_HOME="C:\Program Files\Java\jdk-22"
.\mvnw.cmd test
```

## Notes

- Local mode is best for quick controller and Postman testing.
- Docker mode is best for Redis, Lua, Prometheus, and Grafana demo screenshots.
