# Distributed Rate Limiter

A production-style distributed rate limiter built with Spring Boot and Redis.
It supports multiple algorithms, scoped rules, and centralized enforcement for multi-instance deployments.

## Features

- Multiple algorithms:
	- `FIXED_WINDOW`
	- `SLIDING_WINDOW_LOG`
	- `SLIDING_WINDOW_COUNTER`
	- `TOKEN_BUCKET`
- Rule scopes:
	- `GLOBAL`
	- `USER`
	- `IP`
	- `ENDPOINT`
- Redis-backed storage for:
	- rate limit counters/state
	- rule persistence
- REST API for:
	- rule CRUD
	- request limit checks
- Validation and structured error responses
- Unit, controller, strategy, and integration tests
- Next.js web console for policy management, request simulation, and health monitoring

## Tech Stack

- Java 21
- Spring Boot 3.3.x
- Redis 7.x
- Maven
- Testcontainers (integration tests)
- Next.js 15 + React 19, TypeScript, Tailwind CSS v4, pnpm (console)

## Project Structure

```text
src/main/java/com/neurobyte/ratelimiter
	controller/     # REST controllers
	dto/            # Request/response DTOs
	exception/      # Global exception handling
	model/          # Domain models and enums
	repository/     # Rule repository (Redis implementation)
	service/        # Business services
	strategy/       # Rate limiting strategies and factory
	util/           # Key generation and DTO mapping
frontend/            # Next.js console (App Router, Tailwind, same-origin API proxy)
```

## Prerequisites

Choose one run mode:

1. Docker mode (recommended):
	 - Docker Desktop
2. Local mode:
	 - Java 21
	 - Maven 3.9+
	 - Redis 7+
	 - Node.js 22+ and pnpm 10+ (for the console)

## Quick Start (Docker Compose)

From the project root:

```bash
docker compose up --build
```

Local demo services (bound to loopback only):

- Console: `http://localhost:3000`
- App: `http://localhost:8080`
- Redis: `localhost:6379`

Stop services:

```bash
docker compose down
```

To also remove persisted Redis volume:

```bash
docker compose down -v
```

## Web Console

The console is a Next.js app in `frontend/`. It covers rule CRUD and live limit checks,
including single-request evaluation breakdowns and burst tests.

When running the app without Docker:

```bash
cd frontend
pnpm install
pnpm dev
```

Open `http://localhost:3000`. The console proxies `/api/*` to `BACKEND_URL`
(default `http://localhost:8080`) from the Next.js server, so no backend CORS
configuration is required. Set `BACKEND_URL` in `frontend/.env.local` to point at a
different backend, and restart the dev server.

See [`frontend/README.md`](frontend/README.md) for console features, scripts, and the
Docker build.

## Local Run (Without Docker for App)

1. Start Redis:

```bash
docker run --name distributed-rl-redis -p 6379:6379 redis:7.2-alpine
```

2. Run application:

```bash
mvn spring-boot:run
```

Or build and run jar:

```bash
mvn clean package
java -jar target/distributed-rate-limiter-1.0.0.jar
```

## Configuration

Environment variables:

- `SERVER_PORT` (default: `8080`)
- `REDIS_HOST` (default: `localhost`)
- `REDIS_PORT` (default: `6379`)
- `BACKEND_URL` (console only, default: `http://localhost:8080`)

Example:

```bash
REDIS_HOST=localhost REDIS_PORT=6379 SERVER_PORT=8080 mvn spring-boot:run
```

Windows PowerShell example:

```powershell
$env:REDIS_HOST="localhost"
$env:REDIS_PORT="6379"
$env:SERVER_PORT="8080"
mvn spring-boot:run
```

## API Reference

Base URL: `http://localhost:8080`

### 1) Create Rule

`POST /api/rules`

Example (fixed window, user-scoped):

```bash
curl -X POST http://localhost:8080/api/rules \
	-H "Content-Type: application/json" \
	-d '{
		"algorithmType": "FIXED_WINDOW",
		"limit": 5,
		"windowSizeSeconds": 60,
		"scopeType": "USER",
		"identifierValue": "user-123",
		"endpointPattern": "/api/payments",
		"enabled": true
	}'
```

Example (token bucket):

```bash
curl -X POST http://localhost:8080/api/rules \
	-H "Content-Type: application/json" \
	-d '{
		"algorithmType": "TOKEN_BUCKET",
		"scopeType": "IP",
		"identifierValue": "10.10.10.10",
		"refillRatePerSecond": 2.0,
		"burstCapacity": 10,
		"limit": 10,
		"windowSizeSeconds": 1,
		"endpointPattern": "/api/**",
		"enabled": true
	}'
```

`limit` and `windowSizeSeconds` are not used by the token bucket algorithm, but bean
validation requires both to be at least `1`, so send safe values with every token bucket
payload.

### 2) List Rules

`GET /api/rules`

### 3) Get Rule by ID

`GET /api/rules/{id}`

### 4) Update Rule

`PUT /api/rules/{id}`

Use the same payload shape as create.

### 5) Delete Rule

`DELETE /api/rules/{id}`

### 6) Check Rate Limit

`POST /api/rate-limit/check`

```bash
curl -X POST http://localhost:8080/api/rate-limit/check \
	-H "Content-Type: application/json" \
	-d '{
		"endpoint": "/api/payments"
	}'
```

If allowed, API returns `200 OK`.
If blocked, API returns `429 Too Many Requests`.

## Health Endpoint

```bash
curl http://localhost:8080/actuator/health
```

## Running Tests

```bash
mvn test
```

Notes:

- Integration tests use Testcontainers and require Docker.
- If Docker is not running, integration tests can fail.

## Troubleshooting

- Connection refused to Redis:
	- Ensure Redis is running and `REDIS_HOST` / `REDIS_PORT` are correct.
- `mvn` command not found:
	- Install Maven and ensure it is on your `PATH`.
- Port already in use:
	- Change `SERVER_PORT` or stop the process using `8080`.
- Testcontainers failures:
	- Ensure Docker Desktop is running and accessible from your shell.

## Security modes

The default `LOCAL_DEMO` mode is intentionally unauthenticated to preserve the local
console and rule-management workflow. Compose binds the console, backend, and Redis ports
to `127.0.0.1`; do not expose these ports to an untrusted network. This mode is a local
demonstration, not production access control.

`SECURED_INTEGRATION` is for embedding the limiter in a host application. The host must
provide Spring Security authentication and an authorization filter chain that protects
`/api/rules/**` for administrators. When this application supplies the fallback chain,
rule management requires `ROLE_ADMIN` and other API calls require authentication. No
identity provider, account, password, or token scheme is included here. The limiter uses
the trusted `Authentication.getName()` value for USER rules. A matching USER rule without
an authenticated principal returns HTTP 401 with a stable error body.

The check request accepts only `endpoint`; identity and time are server-derived. The
backend uses the socket peer as client IP by default and ignores forwarded headers. To
trust a reverse proxy, set `RATE_LIMITER_TRUSTED_PROXY_CIDRS` to explicit comma-separated
CIDRs. Configure the proxy to overwrite/append `X-Forwarded-For` correctly, and ensure
direct access cannot bypass that proxy. Do not enable forwarded-header trust for arbitrary
clients. The Next.js local console proxy causes IP policies to see its backend connection
address, so local browser users share that IP bucket.

All JSON request DTOs reject unknown properties. Errors use the `ApiErrorResponse` shape;
unexpected server failures are logged server-side and return a generic message.

## Rule precedence and Redis keys

All enabled rules that match a request are evaluated. Evaluation order is deterministic:
USER, then IP, then ENDPOINT, then GLOBAL; rules within one scope are ordered by ascending
rule ID. The request is blocked if any matching rule blocks. The first blocking rule in
that order supplies the top-level algorithm, remaining count, and retry guidance, while
the response retains the complete per-rule evaluation breakdown. No priority field is
used, so existing rule payloads and stored rules need no schema migration.

Runtime keys use the `ratelimiter:v2:<sha256>` namespace. The digest is computed from
length-prefixed UTF-8 fields for tenant namespace, rule ID, scope, canonical identity,
and endpoint pattern. Length framing prevents delimiter ambiguity; hashing keeps keys
bounded and avoids leaking raw user/IP/path values in Redis key listings. The default
tenant namespace is `default` because this application has no tenant model; callers may
use the key utility overload with an explicit namespace when tenancy is introduced.
IPv4 and IPv6 values are canonicalized as address literals; endpoint and user values are
otherwise preserved before hashing.

The v2 namespace intentionally does not read old unsuffixed runtime keys. Existing fixed
window counters, sliding-window log sorted sets, sliding-window counter values, and token
bucket hashes therefore become inactive after deployment; their configured TTLs clean
them up naturally. Rule records remain in `ratelimiter:rules`. A local development reset
may use `docker compose down -v` to clear Redis. Production deployments must plan a
controlled cutover or explicit cleanup; do not assume live quota state is migrated.
Deleting a rule still deletes only its rule record, so that rule's old runtime keys expire
according to their algorithm TTLs. There is no runtime reset API in this milestone.

## Production Notes

### Redis time and lifecycle (Milestone 3)

All four Lua scripts obtain Redis TIME atomically and truncate microseconds to integer
milliseconds. Application timestamps no longer influence enforcement. Redis clock jumps
remain a limitation: this is a shared wall clock, not a monotonic clock. Token buckets
clamp time to their stored last update to avoid duplicate refill after clock rollback.

Fixed windows now use a hash with a window marker and expire at the exact window end.
Blocked requests count as attempts as before, but never extend that boundary. Sliding
logs prune scores at or before now minus the window, and expire at the newest accepted
score plus the window, including on blocked checks. Sliding counters use one hash for
current/previous counts and a window marker; counts from older windows are discarded.
Current counts expire at the end of the following window; previous-only state expires
at the current boundary. Weighting now uses milliseconds rather than whole seconds,
retaining the existing floor approximation. Retry for counters is conservative: the
next boundary. Token buckets preserve fractional tokens internally and calculate retry
in Lua; expiration is the rounded-up time at which the bucket would become full.

Every successful create/update persists a new runtimeGeneration UUID. Updates, including
no-op PUTs and re-enabling, intentionally reset quota. Deleted rules stop matching, and
orphan state expires naturally. In-flight checks with an older rule snapshot can still
consume its old generation. Concurrent rule edits remain last-write-wins.

The key digest now includes a redis-time-v1 layout marker and generation (legacy for
records without that field). This isolates new hash layouts from existing scalar keys.
Deployments reset runtime quota once; stored rules survive. Stop all old instances before
cutover: mixed versions enforce separate budgets. No automatic production-state migration
or reset API is provided. Old keys retain their existing TTLs. The local destructive reset
documented above is optional and deletes rules too.

### Milestone 3 test coverage and execution

The four strategy test classes cover exact window cutoffs, pruning, stale markers,
fractional refill, capacity limits, retry rounding, and expiration deadlines.

Boundary tests use a test-only `ControlledRedisTime` template to replace exactly one
Lua TIME expression with a fixed seconds/microseconds reply. The production script body,
arguments, key operations, and PEXPIREAT calls still execute against Redis 7.2 in
Testcontainers. Deadlines are inspected using
[PEXPIRETIME](https://redis.io/docs/latest/commands/pexpiretime/).
Advancing the test clock expires due test keys explicitly through Redis; this models
clock advancement, not Redis's background expiry scheduler. Tests use future timestamps
so the container's real clock cannot expire deterministic fixtures. Tests that PERSIST
state deliberately exercise stale-state checks independently of expiration.

`RedisTimeAndAtomicityTest` separately runs unmodified scripts against native
[Redis TIME](https://redis.io/docs/latest/commands/time/) with conflicting application
timestamps. It checks natural idle expiry using bounded condition polling, without
changing deadlines or deleting those keys. Its concurrency cases use two independent
Redis connection factories and 16 gated workers making 64 checks against one budget of
8, at fixed Redis time. This verifies shared-script atomicity, not two running HTTP
application deployments.

`RuleLifecycleIntegrationTest` uses the real Redis repository and service layer to
cover generation persistence, changed/no-op/reverted configuration, algorithm changes,
old snapshots, deletion with expiring orphan state, rejected updates, and legacy records.
New fixtures use isolated UUID keys and clean up their own data instead of FLUSHALL.
No clock override or reset endpoint is exposed in production.

Run with Java 21, Maven, and a running Docker daemon:

```bash
mvn -Dtest=FixedWindowStrategyTest,SlidingWindowLogStrategyTest,SlidingWindowCounterStrategyTest,TokenBucketStrategyTest,RedisTimeAndAtomicityTest,RuleLifecycleIntegrationTest test
mvn test
```

The repository still has no Maven wrapper. These tests have been written but have not
been compiled or executed in the current environment, which lacks Java, Maven, and Docker.

- The project demonstrates algorithm behavior and distributed coordination via Redis.
- For production hardening, consider:
	- host-provided authentication and role-based authorization for rule management
	- metrics/alerts and dashboarding
	- Redis HA setup and persistence policies
	- load tests and chaos testing

