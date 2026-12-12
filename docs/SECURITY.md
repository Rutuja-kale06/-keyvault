# Security model

KeyVault holds two very different classes of secret:

1. **Virtual tokens** — high-entropy bearer credentials handed to employees. They grant access to *KeyVault*, not to any provider.
2. **Provider credentials** — the real upstream API keys. They must never leave the server, never appear in logs, and never be returned by an API.

Keeping those separate is the whole point: a leaked virtual token can be revoked in seconds and has no value at OpenAI, Anthropic, or any other provider.

## Threat model

| Threat | Impact | Primary controls |
| --- | --- | --- |
| Virtual token stolen from a laptop or CI log | Unauthorised use of the gateway within that key's scope | Opaque high-entropy token, HMAC hash at rest, per-key model scope, rate limit, budget, IP allowlist, instant revocation, request attribution |
| Provider key leaked by an employee | Full upstream account compromise | Provider keys never returned by any API; sealed with AES-256-GCM; only last four characters displayed; gateway decrypts in memory per request |
| Departing employee retains access | Continued spend and data access | Offboard/suspend revokes all active virtual tokens immediately; token authentication re-checks employee status on every request |
| Insider abuses the console | Bulk data exfiltration, policy tampering | Admin-only URL authorization, session fixation rotation, audit trail for control-plane actions |
| Attacker tampers with the audit log | Loss of non-repudiation | Append-only writes, explicit sequence, SHA-256 hash chain, verification endpoint, CSV export/anchor out of band |
| Runaway client or credential stuffing | Cost blowout / DoS | Per-token sliding-window rate limit (429 + `Retry-After`), per-token and per-department budgets, anomaly alerts |
| Provider incident mistaken for a policy denial | Slow incident response | Upstream errors recorded as `UPSTREAM_ERROR` with `upstream_<status>`; denials use distinct error codes |
| Credential vault key compromise | Decryption of every provider secret | AES-256-GCM, 32-byte key from environment/KMS, startup guard against the dev key in `prod`, key-versioned ciphertext |
| Session theft via XSS | Admin console takeover | HttpOnly session cookie, no token storage in JS, strict output escaping in the console, SameSite=Lax |
| Cross-site request forgery | Unauthorised admin mutations | SameSite=Lax cookie, JSON-only mutation endpoints, no CORS; CSRF tokens documented as a production toggle |

## Virtual token handling

**Generation.** `kv_<env>_<40 base64url chars>` from 30 bytes of `SecureRandom` (240 bits). The environment segment (`live`, `test`, `dev`) makes accidental cross-environment use visible.

**Storage.** Only `HMAC-SHA256(rawToken, serverPepper)` is stored, hex-encoded, plus a 16-character display prefix (`kv_live_abcd1234`). The raw token is returned exactly once — at creation or rotation — and is never persisted or logged. HMAC (rather than a password hash) is appropriate here because the input already has 240 bits of entropy; the pepper prevents offline verification if the token table leaks.

**Lookup.** The hash is indexed; authentication is a single database read. There is no JWT validation path, so revocation is immediate and unconditional.

**Scope and lifetime.** Every token carries:

- an allowlist of model names (`*` means all),
- requests per minute,
- monthly budget in USD (0 = unlimited),
- optional IP allowlist (IPv4 CIDR, exact IPv6; loopback normalised),
- optional expiry,
- a maximum of five active tokens per employee by default.

**Revocation.** Revoking sets `revoked_at` and a reason, audits the action, and takes effect on the next request. Offboarding or suspending an employee additionally bulk-revokes all their tokens in one transaction.

**What is not stored or exposed.** Raw token, provider plaintext, session IDs in logs, or password hashes in any API response.

## Provider credential vault

- **Algorithm.** AES-256-GCM, a fresh 12-byte IV per seal, 128-bit authentication tag. Ciphertext format: `v<keyVersion>:<base64(iv || ciphertext || tag)>`.
- **Key material.** `KEYVAULT_MASTER_KEY` must decode to exactly 32 bytes. Startup fails otherwise. The bundled development key is rejected when the `prod` profile is active.
- **Access.** Credentials are decrypted only inside `GatewayService` for the duration of an upstream call. There is no endpoint that returns plaintext, and `ProviderView` exposes only the label, last four characters, key version and rotation timestamp.
- **Rotation.** Adding a credential marks all existing active credentials for that provider inactive and seals the new one. Old ciphertext remains in the database but is no longer used; the version prefix keeps the format forward-compatible with a multi-key rotation scheme.
- **Failure behaviour.** A missing credential returns `503 no_credential`; a decryption failure (bad tag or unknown key version) returns `503 credential_unavailable`. The exception is logged with the credential ID, never the secret.

**Limitation.** The current `CryptoService` loads a single active key version. The ciphertext is versioned, but true zero-downtime master-key rotation requires loading previous versions from a KMS or configuration map and re-sealing existing rows. Prefer delegating to Vault Transit or a cloud KMS for production; `SecretStore` is the seam.

## Console authentication and authorization

- Local accounts with BCrypt (strength 10). Login errors are deliberately generic (`Invalid email or password`).
- Session fixation is mitigated by `changeSessionId()` before the authenticated context is persisted.
- Cookie: `KV_SESSION`, `HttpOnly`, `SameSite=Lax`, 8-hour idle timeout. It is not `Secure` in local HTTP development — set `server.servlet.session.cookie.secure=true` behind TLS.
- Route authorization is enforced at the filter chain:
  - `/api/admin/**` → `ROLE_ADMIN`
  - `/api/me/**` → authenticated
  - gateway and mock routes → permitted at the filter level, because the gateway performs its own token authentication
  - static assets, login/logout, health/info/prometheus, OpenAPI/Swagger → public
- `GET /api/auth/me` re-checks that the account is still `ACTIVE`, so suspending a user also ends their console experience on the next call.
- Employee self-service can only read and revoke keys whose `user_id` matches the session; `TokenAdminService` enforces ownership even though the URL is `/api/me/**`.

## CSRF rationale (and how to turn it on)

CSRF is disabled intentionally. The console is served from the same origin as the API, every mutation uses `fetch()` with a JSON body, the session cookie is `SameSite=Lax`, and no CORS policy is configured. A cross-site HTML form cannot send `application/json`, and a cross-origin `fetch` with that content type triggers a preflight that the server does not allow.

If you add cross-origin clients, cookie-authenticated non-JSON endpoints, or a reverse proxy that rewrites content types, enable CSRF:

```java
.csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse()))
```

and send `X-XSRF-TOKEN` from the console. Do not enable it without updating the frontend, or every mutation will fail with 403.

## Audit trail guarantees

Every control-plane mutation (token created/revoked, employee status changed, budget updated, credential added/rotated/disabled, provider/model toggled, alert acknowledged) writes an `audit_events` row:

```
seq | id | actorId | actorEmail | actionType | targetType | targetId
    | metadata | ip | createdAtEpochMillis | prevHash
```

`hash = SHA-256(canonical fields)` and `prevHash` points at the previous record; the genesis record uses 64 zeros. Writes run in `REQUIRES_NEW` transactions so evidence survives a rolled-back business operation. `GET /api/admin/audit/verify` walks the chain and reports the first sequence gap, previous-hash mismatch, or content-hash mismatch. CSV export supports out-of-band retention.

**Threat boundary.** This is tamper-evident, not tamper-proof. A database superuser can recompute the entire chain. To defend against that, periodically export the head hash to immutable storage or a separate trust domain.

## Rate limiting, budgets and IP controls

- **Rate limit.** Caffeine-backed sliding window (60 s) per token, with a three-minute idle expiry. The decision is returned to the gateway and surfaced as `X-RateLimit-Limit` / `X-RateLimit-Remaining`; denials include `Retry-After: 60`.
- **Budget.** Month-to-date spend is summed from `request_logs`. Token budgets are checked before department budgets. A budget of `0` means unlimited.
- **IP allowlist.** IPv4 CIDR and exact host rules. `X-Forwarded-For` is trusted only when `keyvault.gateway.trust-proxy-headers=true`; enable it only behind a trusted proxy that overwrites the header. IPv6 loopback (`::1`, `0:0:0:0:0:0:0:1`) is normalised to `127.0.0.1` for local development.
- **Limits of the limiter.** In-memory and per instance. Two replicas each allow the configured rate. Use Redis behind the `RateLimiter` interface for a global limit. There is no global/per-IP limit in front of token authentication; add one at the ingress.

## Logging and error hygiene

- Virtual tokens and provider secrets are never logged. Audit metadata records token prefixes and credential fingerprints, not raw values.
- `ApiError` responses contain a stable error code, a human message, optional validation details and (for unexpected errors) a generated request ID. Stack traces and internal messages are never returned (`server.error.include-*: never`).
- Upstream error bodies are passed through to the caller by design; make sure provider error messages do not contain secrets before enabling verbose upstream logging.
- Actuator exposes `health`, `info` and `prometheus` without authentication. Restrict or firewall these endpoints in production; metrics can reveal traffic patterns and model names.

## Hardening checklist

Before exposing KeyVault to real traffic:

- [ ] Set `KEYVAULT_MASTER_KEY` from a KMS/secret manager (32 random bytes, base64). Never use the bundled dev key.
- [ ] Set a unique `KEYVAULT_TOKEN_PEPPER` and store it outside the database. Changing it invalidates every existing virtual token.
- [ ] Run with the `prod` or `postgres` profile, PostgreSQL, and a restricted database account.
- [ ] Set `KEYVAULT_SEED_DEMO=false` and `KEYVAULT_MOCK_PROVIDER=false`.
- [ ] Terminate TLS; set `server.servlet.session.cookie.secure=true`; keep `SameSite=Lax`.
- [ ] Put the console behind SSO/VPN if possible, or add MFA — local passwords are the current ceiling.
- [ ] Restrict `/actuator/**` and `/swagger-ui/**` at the ingress.
- [ ] Replace the in-memory rate limiter with Redis for multi-replica deployments.
- [ ] Add a global/per-IP request limit at the ingress.
- [ ] Export/anchor the audit head hash to immutable storage on a schedule.
- [ ] Configure database backups and test restore; `provider_credentials` and `virtual_tokens` are the critical tables.
- [ ] Decide a token expiry policy and enforce it at creation (the API supports `expiresAt`).
- [ ] Review the CSRF decision against your client topology.

## Incident response

1. **Suspect a virtual token leak** — revoke the key in the console (or `POST /api/admin/tokens/{id}/revoke`). Confirm the next request returns 401 and appears as a denial in the request log.
2. **Suspect a provider credential leak** — add a new credential for the provider (this deactivates the old one), then rotate the key at the provider. Confirm `CREDENTIAL_ROTATED` in the audit trail.
3. **Departing employee** — offboard via the employee page; all active keys are revoked and the account can no longer authenticate. Export the audit trail for HR/legal.
4. **Unexplained spend** — filter the request log by token/model/decision, check alert history, verify the audit chain, and compare budget burn by department.
5. **Audit integrity concern** — run chain verification immediately, export CSV, and compare the exported head hash with your external anchor.

## Known gaps

- No SSO, MFA, or password-reset flow; accounts are provisioned by an admin.
- No automatic token rotation or mandatory expiry policy.
- Master-key rotation is format-ready but not implemented (single active version).
- Rate limiting is per instance and per token only.
- Audit anchoring is manual.
- Streaming responses are unsupported, so the gateway cannot meter token-by-token streaming usage.
- The mock provider accepts any credential; it is a development aid and must remain disabled in production.
