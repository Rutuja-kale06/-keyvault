# Demo script

A five-minute walkthrough that tells the story: **identity-bound access, instant revocation, policy enforcement, and evidence.**

## Before you start

```bash
mvn spring-boot:run
```

Open `http://localhost:8080`. The demo seeder runs on first start (H2 file in `./data`).

![Sign in](screenshots/01-login.png)

| Who | Login |
| --- | --- |
| Admin | `ops.admin@keyvault.io` / `Admin@12345` |
| Employee | `prasad@keyvault.io` / `Employee@12345` |

Keys used below:

| Key | Purpose |
| --- | --- |
| `kv_live_prasadDevAssistant9f2c41aa` | Prasad, all models, 60/min |
| `kv_live_prasadCipipeline4d1e77ab` | Prasad, `gpt-4.1` + `mock-fast-1`, 20/min |
| `kv_live_saraMarketing07c3a5f9` | Sara, revoked when she was offboarded |

> The mock provider is enabled for the demo, so every call works offline. All commands work in bash, macOS/Linux shells and PowerShell (`curl.exe`).

---

## 1. The operator view (30 s)

Sign in as the admin. Point at the overview:

- **Requests (24 h)** and the delta against the previous day.
- **Spend MTD** against the combined department budget; the chart shows request volume and cost over 14 days.
- **Top models** and **department budget burn** — spend is attributed to people, not a shared account.
- **Recent denials** — policy is actively blocking traffic, not just logging it.

Say: *"Every number here comes from the gateway's own request log. Nothing is sampled or synthetic except the seeded history."*

## 2. A successful call (45 s)

```bash
curl -i -s http://localhost:8080/gateway/v1/chat/completions \
  -H "Authorization: Bearer kv_live_prasadDevAssistant9f2c41aa" \
  -H "Content-Type: application/json" \
  -d '{"model":"mock-fast-1","messages":[{"role":"user","content":"Explain identity-aware access in one sentence."}]}'
```

Point at:

- `200 OK`
- `X-KeyVault-Request-Id` — the correlation ID
- `X-RateLimit-Limit: 60`, `X-RateLimit-Remaining: …`
- the JSON completion and its `usage`

Then open **Request log** in the console. The call is at the top, attributed to Prasad, his token prefix, the Engineering department, the mock provider, with prompt/completion tokens, latency and cost.

Say: *"The caller never saw the provider key. The upstream secret stayed in the vault; the gateway injected it and metered the response."*

## 3. Policy says no (45 s)

**Model scope.** The CI key is allowed to use `gpt-4.1` and `mock-fast-1` only.

```bash
curl -s http://localhost:8080/gateway/v1/chat/completions \
  -H "Authorization: Bearer kv_live_prasadCipipeline4d1e77ab" \
  -H "Content-Type: application/json" \
  -d '{"model":"mock-reason-1","messages":[{"role":"user","content":"hi"}]}'
```

Expected: `403` with `"error": "model_not_allowed"`.

**Revoked key.** Sara was offboarded; her key is dead.

```bash
curl -s http://localhost:8080/gateway/v1/chat/completions \
  -H "Authorization: Bearer kv_live_saraMarketing07c3a5f9" \
  -H "Content-Type: application/json" \
  -d '{"model":"mock-fast-1","messages":[{"role":"user","content":"hi"}]}'
```

Expected: `401` with `"error": "unauthorized"` and a message that the key was revoked.

**No credential.** OpenAI is registered but has no secret in the vault.

```bash
curl -s http://localhost:8080/gateway/v1/chat/completions \
  -H "Authorization: Bearer kv_live_nikhilResearchLab4b7d20ce" \
  -H "Content-Type: application/json" \
  -d '{"model":"gpt-4.1","messages":[{"role":"user","content":"hi"}]}'
```

Expected: `503` with `"error": "no_credential"` — the policy allowed it, the vault could not supply a secret.

Refresh the request log and open one of the denials. The detail modal shows the decision, the reason and the exact token — policy is observable, not a black box.

## 4. Revoke live (45 s)

1. Go to **Virtual keys** → **Issue key**.
2. Owner: Prasad. Name: `Demo revoke`. Models: `mock-fast-1`. Rate: `10`.
3. Copy the raw token from the one-time reveal.
4. Call the gateway once — `200`.
5. In the keys list, revoke `Demo revoke` with reason `Demo`.
6. Call again with the same token — `401`, and the attempt appears in the request log.

Say: *"This is the difference from a shared provider key. Revocation is a database fact, effective on the next request — no key rotation, no downstream deployments."*

## 5. Rate limit and budget (optional, 45 s)

**Rate limit.** Issue another key with rate `1` and models `mock-fast-1`, then call it twice in a row:

```bash
for i in 1 2; do
  curl -s -o /dev/null -w "%{http_code}\n" http://localhost:8080/gateway/v1/chat/completions \
    -H "Authorization: Bearer <new-token>" \
    -H "Content-Type: application/json" \
    -d '{"model":"mock-fast-1","messages":[{"role":"user","content":"hi"}]}'
done
```

Expected: `200`, then `429`. The response carries `Retry-After: 60`.

**Budget.** Issue a key with monthly budget `0.01` scoped to `mock-reason-1` (roughly half a cent per call) and call it a few times. The first calls succeed and accrue cost; once month-to-date spend reaches the budget, calls fail with `403 budget_exceeded`. Department budgets apply the same way at the next level up.

## 6. Employee lifecycle (30 s)

1. Go to **Employees**.
2. Pick a demo employee (or create one), choose **Suspend** or **Offboard**.
3. Every active key for that employee is revoked in the same operation.
4. Their next gateway call returns `401`/`403 account_inactive`.
5. Reactivate to restore the account — but the revoked keys stay revoked; new keys must be issued.

Say: *"Offboarding is one click, and it closes the data plane immediately. The audit trail records who did it, when, and why."*

## 7. Self-service (30 s)

Open a private window and sign in as `prasad@keyvault.io` / `Employee@12345`.

![Employee self-service](screenshots/05-my-access.png)

- The navigation collapses to **My access**.
- Prasad sees his own keys, usage and a revoke control.
- Admin routes return `403`; there is no way to list other employees or providers.
- Creating a key is allowed (subject to the five-active-key limit) and is audited as a self-service action.

Say: *"Employees get autonomy without getting the provider key. The blast radius of a mistake is their own scope."*

## 8. Evidence (30 s)

Go to **Audit trail**.

- Show the append-only event stream: token creation, revocation, employee status changes, credential rotation, budget changes.
- Click **Verify chain** → `Chain intact across N records`.
- Show **Export CSV** for offline retention.

Explain the chain: each record commits to its predecessor with SHA-256; editing or deleting a row breaks verification. This is tamper-evident. A database superuser could rewrite the chain, so production should anchor the head hash externally.

## 9. Alerts (20 s)

Go to **Alerts**. The demo seeds open alerts for anomalous request bursts. Click **Run scan** to run detection on demand, then acknowledge or resolve an alert.

Explain the rule: a 15-minute window, at least 20 requests, and 4× the baseline — deliberately simple and explainable, with severity escalation.

## 10. Reset the demo

Stop the application, delete the local database, and restart:

```bash
# macOS / Linux / Git Bash
rm -rf data && mvn spring-boot:run

# PowerShell
Remove-Item -Recurse -Force data; mvn spring-boot:run
```

The seeder recreates the pristine dataset. To use PostgreSQL instead, start the compose stack (see README) and reset the `keyvault-postgres` volume.

---

## Presenter's cheat sheet

| Moment | Expected result |
| --- | --- |
| Valid call | `200`, `X-KeyVault-Request-Id`, usage metered |
| Out-of-scope model | `403 model_not_allowed` |
| Revoked key | `401`, "This virtual key has been revoked" |
| No provider credential | `503 no_credential` |
| Second call on a 1/min key | `429 rate_limited`, `Retry-After: 60` |
| Budget exhausted | `403 budget_exceeded` |
| Offboarded employee | `401`/`403 account_inactive` |
| Employee on admin route | `403` |
| Audit verification | `valid: true`, head hash shown |
| Anomaly scan | `alertsCreated` count + alert list |

## If something looks wrong

- **Port 8080 busy** — set `KEYVAULT_PORT=8081` before starting.
- **Stale demo state** — reset the database as above.
- **Login fails after a reset** — the seeder must finish before you sign in; watch for `Started KeyVaultApplication`.
- **Real provider calls fail** — only the mock provider has a credential. That is intentional: the demo is offline. Add a real credential under **Providers** to exercise a live upstream.
- **Rate limit does not trigger** — the window is 60 seconds and the limit is per key; use a fresh key with rate `1` and make the calls back to back.
