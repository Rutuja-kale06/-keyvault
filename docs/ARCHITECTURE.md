# Architecture

## Context

KeyVault sits between API consumers (employees, CI jobs, internal services) and upstream API providers. It has two planes:

- **Data plane** — `/gateway/**`. Stateless HTTP, authenticated by an opaque virtual token. Every call is policy-checked, attributed and metered.
- **Control plane** — `/api/**`. Session-authenticated human console: employees, keys, providers, budgets, analytics, audit.

The two planes share the same database and policy engine, but have independent authentication: a leaked console session cannot call the gateway as an employee, and a virtual key cannot read analytics.

```
┌──────────────┐   Bearer kv_live_…    ┌──────────────────────────────────────────┐
│ Employee CLI │ ────────────────────▶ │  GatewayController                       │
│ CI pipeline  │                       │    └─ GatewayService                     │
└──────────────┘                       │         ├─ TokenService.authenticate     │
                                       │         ├─ PolicyService                  │
┌──────────────┐   KV_SESSION cookie   │         ├─ SecretStore (AES-256-GCM)      │
│ Admin console│ ────────────────────▶ │         ├─ UpstreamClient                 │
└──────────────┘                       │         └─ UsageRecorder / request_logs   │
                                       │                                          │
                                       │  Admin API: analytics · employees · keys  │
                                       │  providers · audit · anomalies            │
                                       └───────────────┬──────────────────────────┘
                                                       │ real provider credential
                                                       ▼
                                       ┌──────────────────────────────────────────┐
                                       │ OpenAI · Anthropic · any REST API · mock  │
                                       └──────────────────────────────────────────┘
```

## Component map

| Package | Responsibility | Key types |
| --- | --- | --- |
| `auth` | Session login, password verification, current-user lookup | `AuthController`, `DbUserDetailsService`, `CurrentUser`, `SessionUser` |
| `identity` | Employees, departments, budgets, lifecycle transitions | `EmployeeService`, `EmployeeController`, `AppUser`, `Department` |
| `token` | Virtual key generation, hashing, scoping, revocation, authentication | `TokenService`, `TokenAdminService`, `TokenController`, `TokenPrincipal`, `VirtualToken` |
| `credential` | Secret backend abstraction and envelope encryption | `SecretStore`, `CryptoService` |
| `policy` | Model scope, IP allowlists, rate limiting, token/department budgets | `PolicyService`, `IpMatcher`, `RateLimiter`, `InMemoryRateLimiter`, `BudgetService` |
| `gateway` | Data-plane pipeline, upstream proxying, usage accounting | `GatewayController`, `GatewayService`, `UpstreamClient`, `UsageExtractor`, `UsageRecorder` |
| `provider` | Provider catalog, models, credential rotation | `ProviderService`, `ProviderController`, `AiModel`, `ProviderCredential` |
| `analytics` | KPI aggregation, time series, request search | `AnalyticsService`, `AnalyticsController` |
| `audit` | Append-only hash-chained event log | `AuditService`, `AuditController`, `AuditEvent` |
| `anomaly` | Burst detection and alert workflow | `AnomalyService`, `AnomalyController`, `AnomalyAlert` |
| `bootstrap` | Idempotent demo dataset | `DemoDataSeeder` |
| `config` | Security rules, typed configuration, startup checks | `SecurityConfig`, `AppProperties` |

## Gateway request lifecycle

```
POST /gateway/v1/chat/completions
Authorization: Bearer kv_live_…
        │
        ▼
1. Extract bearer ──▶ HMAC-SHA256(token, pepper) ──▶ indexed lookup
        │                                             │
        │                          revoked / expired / inactive ──▶ 401/403
        ▼
2. Resolve model in the catalog ──▶ unknown or disabled ──▶ 404/403
        │
        ▼
3. PolicyService.evaluate
        ├─ model in token scope? ................ no ──▶ 403 model_not_allowed
        ├─ client IP in allowlist? .............. no ──▶ 403 ip_not_allowed
        ├─ sliding-window rate limit ............ no ──▶ 429 rate_limited
        ├─ token monthly budget exhausted ....... yes ─▶ 403 budget_exceeded
        └─ department monthly budget exhausted .. yes ─▶ 403 department_budget_exceeded
        │
        ▼
4. Active provider credential ──▶ AES-256-GCM decrypt
        │                                   │ missing ──▶ 503 no_credential
        │                                   │ bad tag ─▶ 503 credential_unavailable
        ▼
5. UpstreamClient (5 s connect / 90 s read, bounded body)
        ├─ inject credential (bearer / header / query)
        ├─ add protocol headers (e.g. anthropic-version)
        └─ forward selected client headers (org, beta, idempotency, request id)
        │
        ▼
6. UsageExtractor parses usage (OpenAI + Anthropic shapes)
   cost = prompt/1000 × input + completion/1000 × output
        │
        ▼
7. request_logs insert: decision, status, latency, tokens, cost, client IP,
   token/user/department/provider/model attribution, denial reason
        │
        ▼
8. Response to caller with X-KeyVault-Request-Id and X-RateLimit-* headers
```

### Protocol endpoints

| Endpoint | Behaviour |
| --- | --- |
| `POST /gateway/v1/chat/completions` | OpenAI-compatible. Resolves the provider from the request's `model`. |
| `POST /gateway/v1/messages` | Anthropic-compatible. Adds `anthropic-version: 2023-06-01` when the caller omitted it. |
| `/gateway/v1/{providerCode}/**` | Generic REST proxy. Provider is explicit in the path, body is passed through unchanged. |
| `GET /gateway/v1/models` | Models visible to the presented token (enabled models that pass the token's scope). |

`"stream": true` is rejected with `400 streaming_not_supported`: the accounting path needs a complete response to extract usage, and partial streaming would make cost attribution unreliable.

### Denial taxonomy

| Status | `error` | Meaning |
| --- | --- | --- |
| 401 | `unauthorized` | Missing, malformed, unknown, revoked or expired virtual key |
| 403 | `account_inactive` | The owning employee is suspended or offboarded |
| 403 | `model_not_allowed` | Model exists but is outside this key's scope |
| 403 | `ip_not_allowed` | Client IP fails the key's allowlist |
| 403 | `budget_exceeded` | Token monthly budget exhausted |
| 403 | `department_budget_exceeded` | Department monthly budget exhausted |
| 404 | `model_not_found` | Model absent from the catalog (or not enabled) |
| 429 | `rate_limited` | Sliding-window request limit, with `Retry-After: 60` |
| 503 | `no_credential` | Provider registered but no active credential |
| 503 | `credential_unavailable` | Ciphertext cannot be decrypted (bad tag / unknown key version) |
| 502 | `upstream_unreachable` | Connect/read failure or timeout |

Upstream responses with status ≥ 400 are passed through to the caller but recorded as `UPSTREAM_ERROR` with `upstream_<status>`, so provider incidents are distinguishable from policy denials.

## Data model

```
departments ──< app_users ──< virtual_tokens ──< request_logs
     │              │                │                │
     │              └──< audit_events (actor)        │
     └── budget                                      │
                                                     │
providers ──< provider_credentials            anomaly_alerts
    └──────< ai_models ──────────────────────────────┘
```

| Table | Purpose | Notable columns |
| --- | --- | --- |
| `departments` | Budget owner | `code`, `monthly_budget_usd` |
| `app_users` | Employee identity | `employee_code`, `email`, `role`, `status`, `password_hash` (BCrypt), `offboarded_at` |
| `providers` | Upstream API definition | `code`, `base_url`, `auth_type`, `auth_header_name`, `auth_query_param`, `auth_prefix`, `enabled` |
| `provider_credentials` | Sealed upstream secrets | `ciphertext`, `key_version`, `last_four`, `active`, `last_rotated_at` — never plaintext |
| `ai_models` | Model catalog + pricing | `name`, `display_name`, `input_cost_per_1k`, `output_cost_per_1k`, `context_window`, `enabled` |
| `virtual_tokens` | Issued employee credentials | `token_hash` (HMAC), `token_prefix` (16 chars), `allowed_models`, `rate_limit_per_min`, `monthly_budget_usd`, `ip_allowlist`, `expires_at`, `revoked_at` |
| `request_logs` | Per-call forensic record | `request_id`, `decision`, `status_code`, `denial_reason`, `latency_ms`, token/user/department/model/provider FKs, `prompt_tokens`, `completion_tokens`, `cost_usd`, `client_ip` |
| `audit_events` | Hash-chained control-plane history | `seq`, `actor_email`, `action_type`, `target_type`, `target_id`, `metadata`, `ip`, `prev_hash`, `hash` |
| `anomaly_alerts` | Burst detections | `alert_type`, `severity`, `observed_value`, `baseline_value`, `status` |

The schema is plain SQL (Flyway `V1__init.sql`), portable between H2 in PostgreSQL mode and PostgreSQL 14+.

## Analytics

Analytics are deliberately SQL-first (`JdbcTemplate`) rather than JPA entity graphs:

- **KPIs** — requests in the last 24 h and their delta, active employees, active keys, spend month-to-date, budget utilisation, error rate, denied count, p95 latency, open alerts, 30-day volume.
- **Series** — one point per day for the selected range: requests, denials, cost.
- **Breakdowns** — top models by requests and cost; department budget burn.
- **Request log** — server-side pagination with filters (`decision`, `model`, `userId`, `provider`, time range, free text).
- **Spend attribution** — month-to-date sums join through token → user → department.

Cost is computed from catalog pricing at request time and stored per row, so historical reports stay stable when pricing changes.

## Audit chain

![Audit trail](screenshots/04-audit.png)

`AuditService` serialises control-plane writes behind a lock and gives each event:

- an explicit monotonic `seq`,
- the hash of the previous event (`prev_hash`; 64 zeros for genesis),
- a SHA-256 over canonical fields: `seq|id|actorId|actorEmail|actionType|targetType|targetId|metadata|ip|createdAtEpochMillis|prevHash`.

Writes use `REQUIRES_NEW` transactions so an audit record survives a rolled-back business transaction. Verification walks the table in `seq` order and reports the first failure: sequence gap, previous-hash mismatch, or content-hash mismatch. The console exposes verification and CSV export.

This is **tamper-evident** against application-level edits and casual SQL. It is not tamper-proof against a database superuser who rewrites the whole chain; anchor the head hash in an external system if that is in scope.

## Anomaly detection

`AnomalyService` scans 15-minute windows and compares each key/user against a baseline:

- minimum 20 requests in the window before an alert can fire,
- observe > 4× baseline → `HIGH` (with an additional escalation at 2× the alert threshold),
- alerts are deduplicated per subject/type while open, and can be acknowledged or resolved.

The thresholds are constants today; the service boundary makes them a configuration concern when needed. Detection runs on demand from the console and periodically in the application.

## Extension seams

| Seam | Current implementation | Production alternative |
| --- | --- | --- |
| `SecretStore` | `CryptoService` — AES-256-GCM in the app database | HashiCorp Vault Transit, AWS KMS, GCP KMS |
| `RateLimiter` | Caffeine sliding window, per instance | Redis sorted-set limiter shared across replicas |
| Database | H2 file, PostgreSQL mode | PostgreSQL (`application-postgres.yml`) |
| Provider auth | Bearer, header, query | Add mTLS/OAuth client-credentials in `UpstreamClient` |
| Alert channel | Console list | PagerDuty/Slack webhook behind `AnomalyService` |

## Deployment topologies

**Single node (development, small teams).** One Spring Boot process, H2 file or PostgreSQL. In-memory limiter is exact because there is one writer.

**Multi-replica (production).** N stateless gateway replicas behind a load balancer, shared PostgreSQL, Redis rate limiter. Sticky sessions are required only for the console (or move sessions to Spring Session/JDBC). Audit writes rely on the database sequence and lock inside `AuditService`; at higher write rates, partition the chain or use a dedicated audit service.

**TLS.** Terminate TLS at the ingress; `application-postgres.yml` enables forwarded-header handling. Set `server.servlet.session.cookie.secure=true` and keep `SameSite=Lax`. The gateway accepts `Authorization: Bearer` only and is not cookie-authenticated, so it is not a CSRF target.

## Trade-offs worth calling out

- **Database lookup per gateway call** — intentional; instant revocation is a core requirement. At very high QPS, a short-TTL cache could be layered in front, accepting a bounded revocation delay.
- **Bounded bodies, no streaming** — reliable metering and cost attribution over protocol completeness. Streaming would need an accounting tap on the response stream.
- **Threshold anomalies over ML** — explainable, tunable, and demoable. The architecture leaves room for a model-based detector behind the same alert table.
- **Hash chain in the primary database** — simple, transactional, and verifiable with SQL. External anchoring is a deployment decision, not a code change.
