# API reference

Base URL: `http://localhost:8080`. All request and response bodies are JSON unless noted. Interactive docs are also generated at `/swagger-ui.html` (OpenAPI JSON at `/v3/api-docs`).

## Authentication

Two independent schemes:

| Scheme | Header / cookie | Used by |
| --- | --- | --- |
| Console session | `KV_SESSION` HttpOnly cookie, set by `POST /api/auth/login` | `/api/**` |
| Virtual token | `Authorization: Bearer kv_live_…` | `/gateway/v1/**` |

Virtual tokens are not accepted by the admin API, and session cookies are not accepted by the gateway. Admin routes additionally require `ROLE_ADMIN`.

## Errors

All API errors use one shape:

```json
{
  "error": "model_not_allowed",
  "message": "Model 'mock-reason-1' is not permitted for this virtual key",
  "requestId": "req_9f2c41aa77d1",
  "details": [],
  "timestamp": "2026-12-12T10:41:47.153Z"
}
```

`details` is populated for validation failures (`field: message`). `requestId` may be null for client errors and is always set for unexpected 500s.

| Status | Meaning |
| --- | --- |
| 200 / 201 | Success / resource created (token creation and rotation return 201) |
| 400 | Validation, malformed JSON, streaming requested, invalid expiry |
| 401 | Not signed in, invalid/revoked/expired virtual key |
| 403 | Wrong role, inactive employee, policy denial (model/IP/budget) |
| 404 | Unknown employee, token, model, or credential |
| 409 | Conflict (token limit reached, rotating an inactive key, employee offboarded) |
| 429 | Rate limit exceeded (`Retry-After: 60`) |
| 500 | Unexpected server error |
| 502 | Upstream provider unreachable or timed out |
| 503 | No active provider credential, or credential cannot be decrypted |

## Auth endpoints

### `POST /api/auth/login`

```bash
curl -c cookies.txt -s http://localhost:8080/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"ops.admin@keyvault.io","password":"Admin@12345"}'
```

```json
{
  "id": "8bf1cd34-ca6d-48a5-9c86-edef89c52dc9",
  "employeeCode": "EMP000",
  "fullName": "Asha Menon",
  "email": "ops.admin@keyvault.io",
  "role": "ADMIN",
  "department": "Platform Ops",
  "status": "ACTIVE"
}
```

Sets a rotated `KV_SESSION` cookie. Invalid credentials return `401` with a generic message.

### `GET /api/auth/me`

Returns the same session user. Rejects accounts that are no longer `ACTIVE`.

### `POST /api/auth/logout`

Invalidates the session. Returns an empty `200` response.

## Admin endpoints

Every route below requires an authenticated `ADMIN`.

### Analytics

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/api/admin/overview?days=14` | KPIs, daily series, top models, department burn, recent denials, open alerts |
| `GET` | `/api/admin/requests` | Paged request log |
| `GET` | `/api/admin/requests/{id}` | Single request row |
| `GET` | `/api/admin/usage/models?days=30` | Model usage summary |
| `GET` | `/api/admin/usage/departments` | Department spend summary |

`/api/admin/requests` query parameters: `page` (0), `size` (25, max 200), `decision` (`ALLOWED`, `DENIED`, `UPSTREAM_ERROR`), `model`, `userId` (UUID), `provider` (code), `from`/`to` (ISO-8601 instants), `q` (free text over request id, employee, token, model, endpoint).

```json
{
  "items": [
    {
      "id": "31cb7388-b573-4841-90ae-8d355cd25df1",
      "createdAt": "2026-12-12T10:37:44.904129Z",
      "requestId": "req_3e8f924656b217de",
      "employee": "Prasad Iyer",
      "employeeCode": "EMP001",
      "department": "Engineering",
      "tokenName": "CI pipeline",
      "tokenPrefix": "kv_live_prasadCi",
      "model": "mock-fast-1",
      "provider": "MockAI (sandbox)",
      "statusCode": 200,
      "decision": "ALLOWED",
      "denialReason": null,
      "promptTokens": 32,
      "completionTokens": 118,
      "costUsd": 0.002680,
      "latencyMs": 42,
      "clientIp": "127.0.0.1",
      "endpoint": "/gateway/v1/chat/completions",
      "method": "POST"
    }
  ],
  "total": 2600,
  "page": 0,
  "size": 25
}
```

The overview `kpis` object contains `requests24h`, `requestsDeltaPct`, `activeEmployees`, `activeKeys`, `spendMtd`, `monthlyBudget`, `budgetUtilizationPct`, `errorRatePct`, `denied24h`, `p95LatencyMs`, `openAlerts`, `totalRequests30d`. The series is a list of `{date, requests, denied, costUsd}`.

### Employees and departments

| Method | Path | Body |
| --- | --- | --- |
| `GET` | `/api/admin/employees` | — |
| `POST` | `/api/admin/employees` | `employeeCode`, `fullName`, `email`, `departmentId`, `role`, `password` (12–72 chars) |
| `PATCH` | `/api/admin/employees/{id}/status` | `status` (`ACTIVE`, `SUSPENDED`, `OFFBOARDED`), optional `reason` |
| `GET` | `/api/admin/departments` | — |
| `POST` | `/api/admin/departments` | `code`, `name`, `monthlyBudgetUsd` |
| `PATCH` | `/api/admin/departments/{id}/budget` | `monthlyBudgetUsd` |

Suspending or offboarding an employee revokes every active virtual key they own. Offboarded employees cannot authenticate or receive new keys. Every mutation is audited.

### Virtual keys

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/api/admin/tokens` | All keys, newest first |
| `GET` | `/api/admin/tokens/{id}` | One key |
| `POST` | `/api/admin/tokens` | Issue a key for an employee |
| `POST` | `/api/admin/tokens/{id}/revoke` | Revoke, optional `reason` |
| `POST` | `/api/admin/tokens/{id}/rotate` | Revoke and reissue with the same policy |

Create request:

```json
{
  "userId": "b83db084-805f-4e25-9c7b-f2f8152626c8",
  "name": "CI pipeline",
  "allowedModels": "gpt-4.1,mock-fast-1",
  "rateLimitPerMinute": 20,
  "monthlyBudgetUsd": 10.00,
  "ipAllowlist": "10.0.0.0/8,127.0.0.1",
  "expiresAt": "2027-01-01T00:00:00Z"
}
```

`allowedModels` is a comma-separated list; omit or use `*` for all. `monthlyBudgetUsd` of `0` means unlimited. `expiresAt` is optional.

Response `201`:

```json
{
  "rawToken": "kv_live_9mQ2…",
  "summary": {
    "id": "44c9f324-724a-4a73-b0cc-1cf4c6cee072",
    "name": "CI pipeline",
    "prefix": "kv_live_9mQ2x1",
    "ownerName": "Prasad Iyer",
    "ownerEmail": "prasad@keyvault.io",
    "employeeCode": "EMP001",
    "department": "Engineering",
    "allowedModels": ["gpt-4.1", "mock-fast-1"],
    "rateLimitPerMinute": 20,
    "monthlyBudgetUsd": 10.00,
    "ipAllowlist": "10.0.0.0/8,127.0.0.1",
    "status": "ACTIVE",
    "expiresAt": "2027-01-01T00:00:00Z",
    "revokedAt": null,
    "revokedReason": null,
    "lastUsedAt": null,
    "createdAt": "2026-12-12T10:41:47.153Z",
    "requests30d": 0,
    "spendMtd": 0.00
  }
}
```

`rawToken` is returned only here and on rotation. It is never retrievable again.

Revoke body is optional: `{"reason":"Laptop lost"}`. Returns the updated summary with `status: "REVOKED"`.

### Providers and models

| Method | Path | Body |
| --- | --- | --- |
| `GET` | `/api/admin/providers` | — |
| `POST` | `/api/admin/providers` | `code`, `displayName`, `baseUrl`, `authType` (`BEARER`/`HEADER`/`QUERY`), `authHeaderName`, `authQueryParam`, `authPrefix`, `enabled` |
| `PATCH` | `/api/admin/providers/{id}/enabled` | `enabled` |
| `POST` | `/api/admin/providers/{id}/credentials` | `label`, `secret` (8–4000 chars) |
| `POST` | `/api/admin/providers/{id}/credentials/{credentialId}/disable` | — |
| `GET` | `/api/admin/models` | — |
| `POST` | `/api/admin/models` | `providerId`, `name`, `displayName`, `inputCostPer1k`, `outputCostPer1k`, `contextWindow` |
| `PATCH` | `/api/admin/models/{id}/enabled` | `enabled` |

Adding a credential deactivates the provider's previous active credential and audits `CREDENTIAL_ADDED` or `CREDENTIAL_ROTATED` with a fingerprint — never the secret. Provider responses expose only `credential {label, lastFour, lastRotatedAt, keyVersion}`.

### Audit trail

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/api/admin/audit?page=0&size=25&action=TOKEN_REVOKED` | Newest-first events |
| `GET` | `/api/admin/audit/verify` | Verify the whole hash chain |
| `GET` | `/api/admin/audit/export` | CSV of the full chain |

Verification response:

```json
{
  "valid": true,
  "records": 14,
  "message": null,
  "headHash": "589e38f566bd72090e563b4b8065a69d6debdb02a7a35c0f394d3ad5ce402c84",
  "checkedAt": "2026-12-12T10:45:02.114Z"
}
```

A broken chain returns `valid: false` and a message naming the first failing sequence number: sequence gap, previous-hash mismatch, or content-hash mismatch.

### Alerts and anomaly scan

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/api/admin/alerts` | Alerts, newest first |
| `POST` | `/api/admin/alerts/{id}/acknowledge` | Move to `ACKNOWLEDGED` |
| `POST` | `/api/admin/alerts/{id}/resolve` | Move to `RESOLVED` |
| `POST` | `/api/admin/anomalies/scan` | Run a scan now |

Scan result: `{"alertsCreated": 0, "alerts": []}`. Alerts carry `type`, `severity` (`LOW`/`MEDIUM`/`HIGH`), `message`, `observedValue`, `baselineValue`, `status`, timestamps, and the affected `userId`/`tokenId`.

## Employee self-service

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/api/me/tokens` | The signed-in employee's keys |
| `POST` | `/api/me/tokens` | Create a key for self (subject to `allowRemoteTokenCreation` and the active-key limit) |
| `POST` | `/api/me/tokens/{id}/revoke` | Revoke one of your own keys |

Self-service create uses the same body as admin create minus `userId`. Ownership is enforced server-side: a key belonging to someone else returns `403`/`404`, never data.

## Gateway

### `POST /gateway/v1/chat/completions`

OpenAI-compatible. The provider is resolved from the `model` field.

```bash
curl -i -s http://localhost:8080/gateway/v1/chat/completions \
  -H "Authorization: Bearer kv_live_prasadDevAssistant9f2c41aa" \
  -H "Content-Type: application/json" \
  -d '{"model":"mock-fast-1","messages":[{"role":"user","content":"Hello"}]}'
```

Response headers include:

| Header | Meaning |
| --- | --- |
| `X-KeyVault-Request-Id` | Correlation ID, also stored in the request log |
| `X-RateLimit-Limit` | Requests/minute for this key |
| `X-RateLimit-Remaining` | Remaining requests in the current window |
| `Retry-After` | `60` on `429` |

### `POST /gateway/v1/messages`

Anthropic-compatible. Adds `anthropic-version: 2023-06-01` if the caller omitted it, and parses Anthropic `usage` (`input_tokens`/`output_tokens`). Provider is resolved from `model`.

### `/gateway/v1/{providerCode}/**`

Generic REST proxy. The provider code is the first path segment; the rest of the path and query string are forwarded to `baseUrl`.

```bash
# Calls http://127.0.0.1:8080/mock/chat/completions
curl -s http://localhost:8080/gateway/v1/mock/chat/completions \
  -H "Authorization: Bearer kv_live_prasadDevAssistant9f2c41aa" \
  -H "Content-Type: application/json" \
  -d '{"model":"mock-fast-1","messages":[{"role":"user","content":"Hello"}]}'
```

Methods: `GET`, `POST`, `PUT`, `PATCH`, `DELETE`. Request bodies are bounded by `keyvault.gateway.max-body-bytes` (2 MiB).

### `GET /gateway/v1/models`

Lists enabled models visible to the presented token:

```bash
curl -s http://localhost:8080/gateway/v1/models \
  -H "Authorization: Bearer kv_live_prasadCipipeline4d1e77ab"
```

```json
[
  { "name": "gpt-4.1", "displayName": "GPT-4.1", "providerCode": "openai", "providerName": "OpenAI", "contextWindow": 1047576 },
  { "name": "mock-fast-1", "displayName": "Mock Fast", "providerCode": "mock", "providerName": "MockAI (sandbox)", "contextWindow": 8192 }
]
```

### Gateway denial example

```json
{
  "error": "rate_limited",
  "message": "Rate limit exceeded (20 requests/minute)",
  "requestId": "req_c1d0306b475f47c5",
  "details": [],
  "timestamp": "2026-12-12T10:44:26.785Z"
}
```

Denials are recorded in `request_logs` with `decision: "DENIED"` and the reason, so policy behaviour is observable in the console.

## Operational endpoints

| Path | Auth | Purpose |
| --- | --- | --- |
| `/actuator/health` | Public | Liveness/readiness (details require authorization) |
| `/actuator/info` | Public | Build info |
| `/actuator/prometheus` | Public | Prometheus metrics (restrict at the ingress) |
| `/v3/api-docs`, `/swagger-ui.html` | Public | OpenAPI description and UI |
| `/mock/**` | Public (dev only) | Offline provider used by the demo |

## Conventions

- Timestamps are ISO-8601 UTC instants.
- Money is decimal USD, rounded to 2 decimals in views and 6 decimals in request rows.
- Pagination is zero-based (`page=0` is the first page). `requests` and `audit` both cap `size` at 200.
- IDs are UUIDs.
- Mutations are JSON-only and same-origin; see the CSRF note in [SECURITY.md](SECURITY.md).
