# 27 — Request ids, useful logs, error reference for support

Branch `feature/logging-support` (from `main` at `015fa0f`; `.github/dependabot.yml` was present on main).
No dependency added: SLF4J/Logback and structured (JSON) logging come with Spring Boot already.

## Results

| Check | Result |
|---|---|
| `.\mvnw test` (full suite) | **459 run, 0 failures, 0 errors, 3 skipped** (the 3 opt-in performance tests, as before) — BUILD SUCCESS. A first full run had 2 failures in my new tests, fixed (see "noticed" 7) |
| New backend tests | 11/11 passed: `LoggingSupportIntegrationTests` (7), `RequestIdFilterTests` (2), `ApiErrorAttributesTests` (2) |
| `npm test` | **287 passed** (29 files), 4 of them new |
| `tsc -b` | 0 errors |
| `npm run lint` (oxlint) | **0 warnings, 0 errors**, run in `node:26.13.0-trixie-slim` (the Windows binary is blocked on this PC, see report 25) |
| CI of the branch | **✓ success** — run [47666237253](https://github.com/yacingstar/erp/actions/runs/47666237253): backend ✓ (4m41s, full `mvnw test`), frontend ✓ (1m04s, lint + vitest + build), images ✓ (1m27s) |

## What a user and support now see

1. Every response has a header `X-Request-Id: K7Q2M9XA4TZB` (12 characters, new for each request, never taken
   from the client).
2. A bug (an exception nobody expected) answers
   `500 {"code":"INTERNAL_ERROR","message":"Une erreur inattendue s'est produite.","details":{"reference":"K7Q2M9XA4TZB"}}`.
   The screen shows: *"Une erreur inattendue s'est produite. Réessayez ; si elle revient, donnez la référence au
   support. Réf. : K7Q2M9XA4TZB"*. The reference is added to EVERY error message that has one (also when a proxy
   answers with an HTML page: then it is read from the header).
3. On the server: `docker compose -f compose.prod.yaml logs backend | grep K7Q2M9XA4TZB` shows every line of that
   request: the request line, the ERROR with its stack trace, and who it was (tenantId / userId / companyId).

### Example — dev log line (human-readable, from the test run)
```
2026-12-06T16:07:20.769+01:00 ERROR [KUYX5GBFFI1A] 34704 --- [backend] [           main] d.e.b.shared.web.ApiExceptionHandler     : unexpected error: GET /api/test-only/fail
```

### Example — prod log line (JSON, ECS)
From the full test run (`ProductionSettingsCheckTests` starts a prod-profile context, which switches the whole
test JVM to JSON — see "noticed" 7). A business line:
```
{"@timestamp":"2026-12-06T15:12:45.379263300Z","log":{"level":"INFO","logger":"dz.erp.backend.shared.logging.BusinessLog"},"process":{"pid":24008,"thread":{"name":"main"}},"service":{"name":"backend","node":{}},"message":"event=login userId=208 tenantId=117","requestId":"97084RRDWG5T","ecs":{"version":"8.11"}}
```
And the start of an ERROR line during a logged-in request (the test run with JSON forced): the MDC fields are there,
the stack trace is in `error.stack_trace` on the SAME line:
```
{"@timestamp":"2026-12-06T15:15:22.567003800Z","log":{"level":"ERROR","logger":"dz.erp.backend.shared.web.ApiExceptionHandler"},"process":{"pid":38188,"thread":{"name":"main"}},"service":{"name":"backend","node":{}},"message":"unexpected error: GET /api/test-only/fail","tenantId":"5","companyId":"5","userId":"5","requestId":"DY717G7U4PLE","error":{"type":"java.lang.IllegalStateException","message":"test-only failure","stack_trace":"java.lang.IllegalStateException: test-only failure
	at dz.erp.backend.shared.web.FailingTestController.fail(...) ...
```

## Step 0 — reports in git
- `.gitignore`: the `/reports/` line (and its comment) removed. First commit **"Track reports in git"** (`88edb7b`):
  the 18 reports 09–26 and the 10 sample PDF / XLSX files.
- `CLAUDE.md` section 6: the report is committed on the branch with the code, the branch is pushed
  (`git push -u origin <branch>`) at the end of every prompt; never merge, never push main.

## What I changed, file by file (and why)

### Backend
- **`shared/web/RequestIdFilter.java`** (new) — runs first for every request: makes the id with `SecureRandom`,
  puts it in the MDC (so every log line carries it), in a request attribute (for `/error`, where the MDC is already
  empty) and in the `X-Request-Id` header **before** the rest runs (so a 401/403 written by Spring Security has it
  too). After the request: ONE INFO line `GET /api/auth/me 200 12ms` for `/api/**` (path without `?query`, which may
  hold search text), nothing for `/api/health` and `/actuator/**` (the monitors call them every few seconds). If an
  exception escapes everything (thrown in a filter): ONE ERROR with the stack trace, then rethrown. The MDC key is
  always removed in `finally` (threads are reused by Tomcat).
- **`shared/web/RequestIdFilterConfiguration.java`** (new) — registers it at order `HIGHEST_PRECEDENCE + 20`: before
  Spring Session and Spring Security, so even an error while loading the session has an id.
- **`shared/security/CurrentUserFilter.java`** — inside `callAs`: `tenantId`, `userId`, `companyId` (when chosen)
  in the MDC, removed in `finally`. Nothing else changed.
- **`shared/web/ApiExceptionHandler.java`** — a last-resort `@ExceptionHandler(Exception.class)`:
  - Spring's own HTTP errors (`ErrorResponse`: 404 unknown path, 405, 415...) keep their status, code `HTTP_<status>`,
    DEBUG log only (they are not bugs);
  - anything else: ERROR log with the stack trace (MDC adds who / which request), answer 500 `INTERNAL_ERROR` with
    `details.reference`. The exception message is NOT sent to the client.
  - Two cases I added to keep the old behaviour (not in the prompt, explained under "noticed"): Spring Security's
    `AuthenticationException` is rethrown (still a 401 from the security filter), and a client that disconnected
    during a download is ignored (DEBUG) instead of becoming an ERROR + a 500 nobody receives.
  The existing handlers are untouched (Spring always picks the most specific handler first).
- **`shared/web/ApiErrorAttributes.java`** (new) — replaces Spring Boot's ErrorAttributes: the `/error` JSON (errors
  thrown inside filters, forwarded by Tomcat) gets `code` (INTERNAL_ERROR for 5xx, `HTTP_<status>` otherwise) and
  `details.reference` from the request attribute. `include-message` / `include-stacktrace` still follow the config.
- **`shared/logging/BusinessLog.java`** (new) — `BusinessLog.log(event, Map)` (+ a `log(event, key, value, ...)`
  shortcut that keeps the order). Inside a transaction it registers an **after-commit** callback, so a rolled-back
  action is never logged as done; without a transaction it logs at once. Values are cleaned (spaces / `=` → `_`) so
  one action is always one greppable line `event=... key=value`. Lives in `shared` and depends on nothing else.
- **Business lines added** (ids, numbers, codes, counts only):
  - `AuthController`: `login` (userId, tenantId), `login_refused` (reason code + IP; also for the 429), `company_switch`.
  - `SecurityConfiguration`: `logout` (userId, tenantId from the authentication: the logout runs before
    CurrentUserFilter, so the MDC has no user there).
  - `SalesValidationService` (in `validateLocked`, so the counter sale is covered too) and
    `PurchaseValidationService`: `document_validated` / `document_cancelled` (type, id, number).
  - `StockTransferService`: validated / cancelled; `InventoryCountService`: validated (it has no cancel).
  - `PaymentActions`: `payment_validated` (in `validateLocked`: counter-sale payments too) / `payment_cancelled`
    (id, number, direction).
  - `ImportService`: `import_finished` (kind, committed, created, updated, rejected) for every COMMIT, written after
    the transaction; previews are not logged.
- **`application.yaml`** — `logging.pattern.level: "%5p [%X{requestId:-}]"`: dev lines stay readable, with the id.
- **`application-prod.yaml`** — `logging.structured.format.console: ecs`: one JSON object per line, MDC keys
  included. The existing rules (no SQL, no bind parameters, security at WARN, UTF-8) are unchanged.
- **`DEPLOY.md`** §7 — how to find a reference with `grep`, and what the JSON fields mean.

### Frontend
- **`api/client.ts`** — a non-JSON error (`HTTP_ERROR`) gets the `X-Request-Id` header as `details.reference`.
- **`i18n/errorMessage.ts`** — when `details.reference` is a non-empty string, `" " + t('errors.reference')` is
  appended, for every code (also UNKNOWN and "server unavailable").
- **`fr.json` / `ar.json`** — `errors.INTERNAL_ERROR`, `errors.reference`.

### Tests
- **`FailingTestController`** (test sources only) — `GET /api/test-only/fail` throws an `IllegalStateException`.
  It is not under a business prefix, so `EndpointPermissionTests` does not see it (nothing to exclude).
- **`LoggingSupportIntegrationTests`** (7) — full path: 500 + `INTERNAL_ERROR` + `details.reference` = the header,
  the exception text not in the body, **exactly one** ERROR line with that id (+ the stack trace); a normal request
  has an id, a new one each time, logged without its query string; an incoming `X-Request-Id` is ignored; unknown
  `/api` path → 404 `HTTP_404`, no ERROR; login writes `event=login userId=.. tenantId=..`; a refused login writes
  only the reason code (not the password); a purchase validation run in a transaction that is then rolled back writes
  **no** `document_validated` line, the same validation committed through the API does.
- **`RequestIdFilterTests`** (2) — an exception from a later filter: logged once, rethrown, id in MDC during the
  chain and cleared after; `/api/health` and `/actuator` not logged.
- **`ApiErrorAttributesTests`** (2) — the `/error` JSON gets `code` and `details.reference`.
- **`client.extras.test.ts`** (4 new) — header read on a non-JSON error, no header → no reference, INTERNAL_ERROR in
  fr and ar with the reference, unknown code + reference, blank reference ignored.

## Arabic texts to review (native speaker)
- `errors.INTERNAL_ERROR`: «حدث خطأ غير متوقع. حاول مرة أخرى؛ وإذا تكرر، أعطِ المرجع لفريق الدعم.»
- `errors.reference`: «المرجع: {{reference}}»

## Things noticed, not fixed
1. **Filter exceptions may be logged twice.** For an exception thrown inside a filter (not a controller), our
   RequestIdFilter logs it once (with the id), but Tomcat probably also logs its own "Servlet.service() ... threw
   exception" line (without the id, MDC already cleared). Not tested (MockMvc has no Tomcat). Silencing Tomcat's
   logger would also hide errors of other dispatches, so I left it.
2. **Two cases added to the catch-all beyond the prompt** (to keep the previous behaviour): `AuthenticationException`
   rethrown (401 stays 401), client disconnects ignored. Tell me if you prefer them removed.
3. `HTTP_<status>` messages are Spring's English titles ("Not Found"); the frontend translates by code and falls
   back to `errors.UNKNOWN`, so the user never sees them.
4. `reports/11-auth.md` contains the password of the local demo tenant (dev database only, private repository). It is
   now in git history; if that demo tenant ever exists outside your PC, change its password.
5. `CLAUDE.md` §6 still says "Don't commit unless the prompt says to"; it is compatible with the new rule (each prompt
   now says to commit), but you may want to merge the two lines.
7. **Logging is configured once per JVM in tests.** `ProductionSettingsCheckTests` starts a context with the prod
   profile, and from then on every later test of the same JVM logs in JSON. My first version of the tests only
   understood the dev format and failed in the full run (passed alone). They now accept both formats, and I ran the
   class alone in both (dev, and with `logging.structured.format.console=ecs` forced): 7/7 each time.
6. The login-refused line logs the client IP (asked by the prompt). An IP is personal data in some laws; with Docker's
   log rotation (5 × 10 MB) it is kept only a short time.
