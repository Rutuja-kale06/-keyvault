# KeyVault

**Identity-aware API access gateway.** Employees never touch upstream provider keys. They get virtual credentials; KeyVault authenticates each call, enforces policy, injects the real secret server-side, and records what happened.

![KeyVault overview](docs/screenshots/02-overview.png)

An employee is offboarded → every key they hold stops working on the next request. A key leaks → revoke it and watch the next call fail in the request log. A team overspends → the budget policy blocks the call before it reaches the provider.

---

## Why this exists

Most organisations solve "developers need API keys" with shared credentials in environment variables, a spreadsheet, or a wiki page. That fails four ways:

1. **No identity.** A leaked key cannot be tied to a person.
2. **No revocation.** Rotating a shared key breaks every consumer at once.
3. **No accountability.** Spend is attributed to a provider account, not a team.
4. **No policy.** Every key can call every model at any rate, forever.

KeyVault puts a small, auditable control plane in front of the provider. The upstream secret stays inside the vault; the employee only ever sees an opaque `kv_live_…` token that is worthless at the provider.

## Capabilities

| Module | What it does |
| --- | --- |
| **Identity & token management** | Opaque virtual keys (`kv_live_…`) issued per employee. Only an HMAC-SHA256 hash is stored; the raw value is shown once. Rotate or revoke in one call. |
| **Credential vault** | Provider secrets sealed with AES-256-GCM (key-versioned ciphertext, random 96-bit IV, 128-bit tag). No endpoint ever returns a secret — only a label, last four characters and rotation date. |
| **Policy engine** | Per-key model allowlist, requests/minute, monthly budget, IP allowlist and expiry. Department monthly budgets. Maximum active keys per employee. |
| **Usage analytics** | 24-hour and 30-day KPIs, 14-day request/cost series, top models, department budget burn, p95 latency, full-text request log with per-request detail. |
| **Employee lifecycle** | Onboard, suspend, reactivate, offboard. Suspending or offboarding an employee bulk-revokes every active key immediately. |
| **Audit & threat detection** | Append-only, SHA-256 hash-chained audit trail with one-click verification and CSV export. Threshold-based anomaly detection for request bursts, per key or per employee. |
| **Provider-agnostic gateway** | OpenAI-compatible `/gateway/v1/chat/completions`, Anthropic-compatible `/gateway/v1/messages`, and a generic `/gateway/v1/{providerCode}/**` REST proxy. Point it at any HTTP API with a header, bearer or query credential. |
| **Console** | Plain HTML/CSS/ES modules. No React, no bundler, no build step. Dark operator console with admin and employee self-service views. |

## Architecture at a glance

```
 Employee / CI job                     Admin (browser)
        │                                   │
        │ Authorization: Bearer kv_live_…   │ session cookie
        ▼                                   ▼
 ┌─────────────────────────────────────────────────────┐
 │                     KeyVault                        │
 │                                                     │
 │  Gateway ──▶ token auth ──▶ policy ──▶ vault ──┐    │
 │      ▲          │             │          │      │    │
 │      │          │             │          │      │    │
 │  request log ◀──┴── usage ◀───┴── budgets┘      │    │
 │                                                 ▼    │
 │  Admin API ── analytics, employees, keys,     upstream│
 │               providers, audit chain, alerts  provider│
 └─────────────────────────────────────────────────────┘
```

A gateway request runs through five stages, in order: **authenticate** the opaque token against the database → **authorise** model scope, IP, rate and budgets → **decrypt** the provider credential → **forward** the request with the real secret → **record** decision, latency, tokens and cost. Denials never touch the provider; successful calls never expose the secret to the caller.

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the full component and data model.

## Quick start

Requirements: **Java 17+**, **Maven 3.9+**. Nothing else — the database is an embedded H2 file and the demo includes a local mock provider, so no provider account is needed.

```bash
mvn spring-boot:run
```

Wait for `Started KeyVaultApplication`, then open **http://localhost:8080**.

On first start the demo seeder creates four departments, seven employees, three providers, five models, seven virtual keys, 2,600 request-log rows and a set of audit/anomaly events. It is idempotent: restarting reuses the existing database.

| Role | Email | Password |
| --- | --- | --- |
| Admin (Platform Ops) | `ops.admin@keyvault.io` | `Admin@12345` |
| Employee (Engineering) | `prasad@keyvault.io` | `Employee@12345` |
| Employee (AI Research) | `nikhil@keyvault.io` | `Employee@12345` |
| Employee (Engineering) | `wei@keyvault.io` | `Employee@12345` |
| Employee (AI Research) | `ana@keyvault.io` | `Employee@12345` |
| Employee (Platform Ops) | `ravi@keyvault.io` | `Employee@12345` |
| Offboarded (Marketing) | `sara@keyvault.io` | `Employee@12345` |

### Call the gateway

The mock provider is enabled by default in the `dev` setup, so this call works offline:

```bash
curl -s http://localhost:8080/gateway/v1/chat/completions \
  -H "Authorization: Bearer kv_live_prasadDevAssistant9f2c41aa" \
  -H "Content-Type: application/json" \
  -d '{"model":"mock-fast-1","messages":[{"role":"user","content":"Hello from KeyVault"}]}'
```

Expected: `200`, a `X-KeyVault-Request-Id` header, `X-RateLimit-Remaining`, and a JSON completion whose `usage` was metered.

Try the policy paths:

```bash
# 403 model_not_allowed — this key is scoped to gpt-4.1 + mock-fast-1
curl -s -o /dev/null -w "%{http_code}\n" http://localhost:8080/gateway/v1/chat/completions \
  -H "Authorization: Bearer kv_live_prasadCipipeline4d1e77ab" \
  -H "Content-Type: application/json" \
  -d '{"model":"mock-reason-1","messages":[{"role":"user","content":"hi"}]}'

# 401 — the Marketing key was revoked when Sara was offboarded
curl -s -o /dev/null -w "%{http_code}\n" http://localhost:8080/gateway/v1/chat/completions \
  -H "Authorization: Bearer kv_live_saraMarketing07c3a5f9" \
  -H "Content-Type: application/json" \
  -d '{"model":"mock-fast-1","messages":[{"role":"user","content":"hi"}]}'

# 503 no_credential — the OpenAI provider is registered but has no secret yet
curl -s http://localhost:8080/gateway/v1/chat/completions \
  -H "Authorization: Bearer kv_live_nikhilResearchLab4b7d20ce" \
  -H "Content-Type: application/json" \
  -d '{"model":"gpt-4.1","messages":[{"role":"user","content":"hi"}]}'
```

### Demo keys

| Key | Owner | Scope | Rate |
| --- | --- | --- | --- |
| `kv_live_prasadDevAssistant9f2c41aa` | Prasad | all models | 60/min |
| `kv_live_prasadCipipeline4d1e77ab` | Prasad | `gpt-4.1`, `mock-fast-1` | 20/min |
| `kv_live_nikhilResearchLab4b7d20ce` | Nikhil | all models | 120/min |
| `kv_live_weiCodeReviewBot11a8f3d2` | Wei | `mock-fast-1`, `mock-reason-1` | 30/min |
| `kv_live_anaEvalHarness6c0b95e1` | Ana | `claude-sonnet-4-5`, `mock-fast-1` | 90/min |
| `kv_live_raviOpsCopilot2d74e8b0` | Ravi | all models, IP-restricted | 60/min |
| `kv_live_saraMarketing07c3a5f9` | Sara | all models — **revoked** | 30/min |

The mock provider's upstream credential is `sk-mock-sandbox-9f3a11d2`; it is sealed in the vault and never returned by any API.

### Console tour

Sign in as the admin to get the full operator view: overview, request log, alerts, employees and budgets, virtual keys, providers, model catalog, and the audit trail. Sign in as `prasad@keyvault.io` to see the employee self-service page — his own keys, usage and revocation controls, with no access to admin APIs.

![Virtual keys](docs/screenshots/03-keys.png)

## Configuration

All settings have local defaults; override with environment variables.

| Variable | Default | Purpose |
| --- | --- | --- |
| `KEYVAULT_PORT` | `8080` | HTTP port |
| `KEYVAULT_DB_URL` | `jdbc:h2:file:./data/keyvault;MODE=PostgreSQL;…` | JDBC URL |
| `KEYVAULT_DB_USER` / `KEYVAULT_DB_PASSWORD` | `sa` / empty | Database credentials |
| `KEYVAULT_DB_DRIVER` | `org.h2.Driver` | JDBC driver (Postgres profile sets `org.postgresql.Driver`) |
| `KEYVAULT_MASTER_KEY` | dev-only key | Base64 of exactly 32 bytes — AES-256 key for credential encryption |
| `KEYVAULT_TOKEN_PEPPER` | dev-only pepper | Server-side pepper mixed into virtual-token hashes |
| `KEYVAULT_ENV` | `live` | Environment segment in generated tokens (`kv_live_…`) |
| `KEYVAULT_SEED_DEMO` | `true` | Seed the demo dataset on an empty database |
| `KEYVAULT_MOCK_PROVIDER` | `true` | Enable the `/mock` offline provider |

Other tunables live under `keyvault.*` in `src/main/resources/application.yml`: gateway timeouts and body limit, default rate limit, maximum active keys per employee, and whether employees may create their own keys.

**Startup guards.** The master key must decode to exactly 32 bytes. The bundled development key is rejected when the `prod` profile is active.

## Testing

```bash
mvn test
```

The suite covers AES-GCM sealing/opening and tamper detection, token issuance/hashing/revocation, IP allowlist matching, the sliding-window limiter, audit-chain verification (including tampered content and deleted or reordered records), and a full end-to-end gateway flow against the mock provider: success + metering, model scope, revocation, rate limiting, unknown/missing tokens, and the visible-model endpoint.

## Packaging and deployment

Build a runnable jar:

```bash
mvn package
java -jar target/keyvault-0.1.0.jar
```

PostgreSQL is a first-class target. The repository ships a multi-stage `Dockerfile`, a `docker-compose.yml` (app + PostgreSQL 16) and an `application-postgres.yml` profile.

```bash
cp .env.example .env
# Fill KEYVAULT_MASTER_KEY, KEYVAULT_TOKEN_PEPPER and POSTGRES_PASSWORD (see the comments in .env)
docker compose up --build
```

Compose defaults to demo seeding and the mock provider so the console is usable immediately. Set `KEYVAULT_SEED_DEMO=false` and `KEYVAULT_MOCK_PROVIDER=false` for a production-shaped deployment, and read [docs/SECURITY.md](docs/SECURITY.md) first.

The Postgres profile honours `X-Forwarded-*` headers so TLS can terminate at an ingress. Set `server.servlet.session.cookie.secure=true` when serving over HTTPS.

> Docker was not available in the development environment used to build this project, so the image and compose file are provided as a tested-by-inspection template rather than a locally built artefact. The jar path, profile names and environment variables are verified against the application configuration.

## Project layout

```
src/main/java/io/keyvault/
  auth/          session login, BCrypt users, current-user resolution
  identity/      employees, departments, lifecycle + budgets
  token/         virtual token issuance, rotation, revocation, authentication
  credential/    SecretStore seam + AES-256-GCM CryptoService
  policy/        model scope, IP matching, budgets, rate limiter seam
  gateway/       request pipeline, upstream client, usage recording
  provider/      provider + model catalog, credential rotation
  analytics/     KPI/overview/request-log queries
  audit/         append-only hash chain, verification, CSV export
  anomaly/       burst detection, alerts
  bootstrap/     idempotent demo data seeder
  config/        security, properties, startup checks
src/main/resources/
  static/        index.html + assets (plain HTML/CSS/ES modules)
  db/migration/  Flyway schema (portable H2/PostgreSQL)
docs/            architecture, security, API, demo guide
```

## Design notes and known limits

- **Opaque tokens, not JWTs.** Every request hits the database, which is what makes revocation instant. A JWT cache would trade that guarantee for latency. The hash lookup is indexed.
- **No streaming yet.** `"stream": true` is rejected with `400 streaming_not_supported`; the gateway is built around a bounded request/response body to meter usage reliably. Streaming passthrough is the natural next step.
- **Single-instance rate limiting.** `InMemoryRateLimiter` is a Caffeine sliding window. The `RateLimiter` interface is the seam for a Redis implementation in a multi-instance deployment.
- **H2 by default, PostgreSQL supported.** H2 keeps the demo zero-dependency; the schema and profile are portable.
- **CSRF is disabled for the JSON API.** The console is same-origin and the API uses JSON content types with a `SameSite=Lax` session cookie. See the security doc for the rationale and the production checklist.
- **Audit chain is tamper-evident, not tamper-proof.** A database superuser can rewrite the whole chain. Export or anchor the head hash externally if that threat matters.
- **Mock provider is dev-only.** It exists to demonstrate the pipeline offline and must stay disabled in production.

## Documentation

- [Architecture](docs/ARCHITECTURE.md) — components, request lifecycle, data model, extension seams.
- [Security](docs/SECURITY.md) — threat model, token and credential handling, audit guarantees, hardening checklist.
- [API reference](docs/API.md) — every endpoint with request/response examples.
- [Demo script](docs/DEMO.md) — a five-minute walkthrough with exact commands.
