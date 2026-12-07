# 12 — Login screen, app shell, i18n FR/AR, change password

Status: **all checks green → committed on `feature/login-shell`, merged `--no-ff` into `main`, branch deleted.**
(Commit `e2efb12` "Add login screen, app shell, i18n FR/AR, change password", merge `59450a4`.)

## Results in one table

| Check | Result |
|---|---|
| Backend `.\mvnw -q compile` | exit 0 |
| Backend `.\mvnw test` | **Tests run: 51, Failures: 0, Errors: 0 — BUILD SUCCESS** (45 existing + 6 new) |
| Frontend `npm run lint` (oxlint) | 0 warnings, 0 errors (33 files) |
| Frontend `npm test` (vitest) | **4 files, 21 tests passed** |
| Frontend `npm run build` | OK, **no big-bundle warning** (largest chunk 436 kB, the limit is 500 kB) |
| Backend + `npm run dev`, curl through `http://localhost:5173/api/...` | all as expected (details in section 4) |

## 1. Backend (PART 1)

| Item | What | Where |
|---|---|---|
| a) `POST /api/auth/change-password` `{currentPassword, newPassword}` | Logged in + CSRF. Checks the current password, new one ≥ 8 characters, ≤ 72 bytes (bcrypt limit), different from the current one. Stores `{bcrypt}…`, `updated_by` = the user. Then deletes all the user's **other** sessions (found by `principal_name` with Spring Session's `FindByIndexNameSessionRepository`), keeps the current one. Answers 204. | `AuthController`, `AuthService.changePassword / endOtherSessions`, `AuthRepository.passwordHash / updatePassword` |
| errors | `CURRENT_PASSWORD_INVALID`, `PASSWORD_TOO_SHORT` (+ `minLength`), `PASSWORD_TOO_LONG` (+ `maxBytes`), `PASSWORD_UNCHANGED`: all **400**, never 401 (for the SPA a 401 means "your session is gone" and sends you to the login page). Missing field → `VALIDATION_ERROR`. | |
| b) `PUT /api/auth/me/language` `{language:"fr"\|"ar"}` | Logged in + CSRF. Updates `app_user.language`, answers the new *me*. `/me` already returned `user.language`. Other values → 400 `VALIDATION_ERROR`. | `AuthController`, `AuthService.changeLanguage`, `AuthRepository.updateLanguage` |
| c) current company re-check | The per-request query now also checks that the current company (if one is selected) is still active and still accessible (owner: any active company; others: at least one `user_access` row). Still **one** query. If not: the user stays logged in, the session gets the same user **without company and without permissions**; `/me` shows `currentCompany: null`, the SPA sends them to `/select-company`. | `AuthRepository.status`, `AuthService.checkSession` (enum `VALID / COMPANY_LOST / INVALID`), `SessionValidationFilter` |
| d) datasource URL | `url: ${ERP_DB_URL:jdbc:postgresql://localhost:5432/erp}`, same variable as the CLI. | `application.yaml` |
| e) tests | new `AccountIntegrationTests` (6 tests), see section 3. `ApiClient` (test helper) got `put` / `putWithoutCsrf`. | |
| f) BLUEPRINT | the 3 unticked items added at the end of "Pending hardening". | `BLUEPRINT.md` |

No backend dependency added, no migration (the `language` column and the grants already existed).

## 2. Frontend (PART 2)

### Dependencies added

| Package | Version | Why |
|---|---|---|
| `react-router` | 8.5.1 | URLs, route guards, lazy pages |
| `@tanstack/react-query` | 5.107.1 | server data cache (`/me` and later every list), mutations with loading/error state |
| `i18next` | 27.1.1 | translations |
| `react-i18next` | 18.0.1 | `useTranslation()` / `t()` in components, re-render on language change |
| `dayjs` | 1.11.23 | already installed by antd; now a direct dependency because we import it (locales `fr` and `ar-dz`, plugin `localizedFormat`) |
| `vitest` (dev) | 5.1.0 | test runner (uses the Vite config) |
| `@testing-library/react` (dev) | 16.3.3 | render components in tests |
| `@testing-library/dom` (dev) | 10.4.2 | **required peer** of `@testing-library/react` (it does not work without it) |
| `jsdom` (dev) | 31.0.0 | the simulated browser for tests |

Nothing else. Not added on purpose: `@ant-design/icons` (menu has no icons), `@testing-library/jest-dom`, `user-event`.

### Files (`frontend/src`)

| File | Role |
|---|---|
| `api/client.ts` | **the** fetch wrapper: `api.get/post/put/patch/delete`, `ApiError`, CSRF, 401 handler |
| `api/auth.ts` | types (`Me`, `Company`, `Depot`) + the auth calls (`getMe`, `login`, `logout`, `selectCompany`, `changePassword`, `saveMyLanguage`) |
| `i18n/index.ts` | i18next set-up; on every language change: `<html lang dir>`, dayjs locale, localStorage |
| `i18n/fr.json`, `i18n/ar.json` | all texts (same keys, checked by a test), including FR + AR messages for every API error code |
| `i18n/LocaleProvider.tsx` | antd `ConfigProvider` locale (`fr_FR` / `ar_EG`) + direction (`rtl` for ar) + antd `App` (messages) |
| `i18n/errorMessage.ts` | `errorMessage(t, error)` → translated text of an API error code, dates in local time |
| `i18n/useProfileLanguage.ts` | after login, the interface takes `me.user.language` |
| `auth/session.ts` | `useAuth()` (the `/me` query), `useSession()` (non-null `me` inside the guard), `resetSessionData()` |
| `auth/permissions.ts` | `hasPermission(me, code)`, `hasAnyPermissionIn(...)` |
| `auth/actions.ts` | mutations: `useLogin`, `useLogout`, `useSelectCompany`, `useChangePassword`, `useSwitchLanguage` |
| `auth/RequireSession.tsx`, `auth/RequireCompany.tsx` | route guards (→ `/login`, → `/select-company`) |
| `layout/menu.ts` | the 7 menu areas + their permission prefixes, `visibleMenuAreas()`, `areaOfPath()` |
| `layout/AppLayout.tsx` | antd Layout: side menu, header (company switcher, language, user menu) |
| `layout/CompanySwitcher.tsx`, `layout/UserMenu.tsx`, `layout/companyName.ts` | header pieces |
| `components/LanguageSwitch.tsx`, `components/FullPageSpin.tsx` | shared small components |
| `pages/LoginPage.tsx`, `SelectCompanyPage.tsx`, `DashboardPage.tsx`, `AreaPlaceholderPage.tsx`, `ChangePasswordPage.tsx` | the screens |
| `router.tsx` | routes, all pages lazy |
| `queryClient.ts` | TanStack Query cache; no retry on 4xx |
| `App.tsx`, `main.tsx` | providers; wiring of the 401 handler (→ forget user + `/login`) |
| `test/setup.ts` | `matchMedia` stub for antd in jsdom |

Also: `index.html` starts as `lang="fr" dir="ltr"`; `tsconfig.app.json` `resolveJsonModule` (import the JSON files); `vite.config.ts` test section; `package.json` scripts `test` / `test:watch`. The old FR/AR test page in `App.tsx` is replaced.

### Behaviour

- **Routes**: `/login` (public), `/select-company` (session), `/app` (session + company) with `/app/change-password` and
  `/app/sales|purchases|stock|payments|masterdata|settings` (placeholders "à venir"). `/` and unknown URLs → `/app`.
- **Login**: phone or email + password, FR/AR switch, a clear message per error code; `ACCOUNT_LOCKED` shows the
  unlock time in local time (e.g. "Réessayez après le 12/11/2026 14:30"); `SUBSCRIPTION_EXPIRED` shows the date.
  After login: no company → `/select-company`, else `/app`. A logged-in user opening `/login` is sent on.
- **Company**: the picker lists the accessible companies (empty list → a message + logout); the header switcher
  changes company, empties the data cache of the old company and goes back to the dashboard.
- **Menu**: Tableau de bord always; every other area if the user has ≥ 1 permission with its prefix (`sales.`,
  `purchases.`, `stock.`, `payments.` or `treasury.`, `masterdata.`, `platform.` for Paramètres). Typing the URL of an
  area without permission shows "Accès refusé".
- **Language**: before login from localStorage (`erp.language`, wrapped in try/catch), default French; after login from
  `me.user.language`; switching while logged in saves it with `PUT /api/auth/me/language`. antd texts, direction,
  `<html dir>`, dayjs (date picker month names) all follow.
- **Session end**: any 401 (except login and `/me`) → user forgotten, cache emptied, `/login`.

## 3. Tests

### Backend — `AccountIntegrationTests` (6, real HTTP chain via MockMvc, app as `erp_app`)

| Test | Proves |
|---|---|
| `changePasswordKeepsThisSessionAndEndsTheOthers` | 2 sessions of one user; change → 204, hash `{bcrypt}` matching the new password, `updated_by` = user; this session still 200, the other one 401 `UNAUTHENTICATED`, 1 session row left; old password refused, new one works |
| `changePasswordRefusesBadInputWithClearCodes` | wrong current → 400 `CURRENT_PASSWORD_INVALID` (still logged in); 7 chars → `PASSWORD_TOO_SHORT` (`minLength` 8); 73 bytes → `PASSWORD_TOO_LONG`; same → `PASSWORD_UNCHANGED`; missing field → `VALIDATION_ERROR`; no CSRF → 403 `CSRF_INVALID`; hash unchanged; anonymous → 401 |
| `languageIsSavedAndReturnedByMe` | default `fr`; PUT `ar` → 200 and *me* with `ar`; `/me` and the database say `ar`; next login too; `en` → 400; no CSRF → 403; anonymous → 401 |
| `deactivatingTheCurrentCompanyClearsItButKeepsTheSession` | owner in company 2 (35 permissions); company 2 deactivated → next `/me` 200 with `currentCompany` null, no permissions, company 2 gone from the list, session still there; selecting it again → 403; company 1 works |
| `removingTheUsersAccessClearsTheCurrentCompany` | cashier loses its `user_access` → `/me` 200, no company, no permission, no company list, still logged in |
| `aStillValidCompanyIsKept` | normal case unchanged |

### Frontend — vitest (21 tests)

| File | Tests |
|---|---|
| `api/client.test.ts` (9) | CSRF fetched once, header on POST/PUT/DELETE, not on GET; `CSRF_INVALID` → new token + retry, **only once**; other 403 not retried; after `login()` the next call uses the new token; errors → `ApiError {status, code, message, details}`; non-JSON → `HTTP_ERROR`, no network → `NETWORK_ERROR`; **401 → unauthorized handler called**; not for the login call |
| `layout/menu.test.ts` (6) | no permission → dashboard only; cashier → dashboard, Ventes, Stock, Paiements, Données de base (order kept); `treasury.*` alone opens Paiements; `reports.sales` does **not** open Ventes (whole prefix); owner → all 7; selected entry from the URL |
| `i18n/i18n.test.tsx` (5) | `ar` → `<html dir="rtl" lang="ar">`, dayjs `ar-dz`, localStorage, Arabic texts; back to `fr` → `ltr`; **clicking العربية in the switch** makes antd render RTL (`.ant-segmented-rtl`); `fr.json` and `ar.json` have the same keys; error codes translated with their details, unknown code → generic message |
| `App.test.tsx` (1, extra) | smoke test of the whole SPA with a fake backend: `/app` anonymous → `/login`, fill the form, log in → dashboard "Bienvenue, Caissier Démo", menu without Achats/Paramètres. Added because the unit tests don't prove that routes + lazy pages + guards work together |

## 4. Live check (dev database)

Backend started (`Schema "public" is up to date`, `Started BackendApplication in 17.8 s`), `npm run dev` (Vite 8.3.8
ready). With curl, **all through the Vite proxy** `http://localhost:5173`:

| Call | Answer |
|---|---|
| `GET /login` | 200 `text/html` (the SPA) |
| `GET /api/auth/me` (no session) | 401 `{"code":"UNAUTHENTICATED",...}` |
| `GET /api/auth/csrf` | 200 `{"headerName":"X-XSRF-TOKEN","token":"..."}` |
| `POST /api/auth/login` without header | 403 `CSRF_INVALID` |
| `POST /api/auth/login` demo account + header | 200, `Set-Cookie: SESSION=…; Path=/; HttpOnly; SameSite=Lax` and a new `XSRF-TOKEN` |
| `GET /api/auth/me` | "Propriétaire Démo", `fr`, "Démo Grossiste SARL", 35 permissions |
| `PUT /api/auth/me/language` ar, then fr | `ar`, then `fr` |
| `POST /api/auth/change-password` wrong current | 400 `CURRENT_PASSWORD_INVALID` |
| change to a temporary password, then **back to the original** | 204, 204 (the demo password is unchanged: still the one below) |
| `/me` → logout → `/me` | 200 → 204 → 401 |

Both servers stopped at the end. As in report 11, the forked `java` and the `node` process outlived their parent
commands; I stopped them by port. Ports 8080 and 5173 are free.

I could **not** click through the screens in a real browser from here: the UI was checked by the vitest smoke test
(jsdom) and the build, not by eye. Please look at it once in the browser, in FR and AR (section 5).

## 5. Try it in the browser

```
# 1. database (repo root)
docker compose up -d
# 2. backend (PowerShell, in backend\)
.\mvnw spring-boot:run
# 3. frontend (second terminal, in frontend\)
npm install        # once, for the new packages
npm run dev
```
Open http://localhost:5173 → you land on the login page.

| | |
|---|---|
| Login | **0550000001** (or `demo@example.dz`) |
| Password | <printed by onboard-tenant> |

Things to try: switch to العربية on the login page (everything flips right-to-left); log in (one company → straight to the
dashboard); open the user menu → "Changer le mot de passe"; switch language in the header (saved on your user: log out
and in again); type a wrong password 5 times on a test account to see the lock message with its time.
Tests: `npm test` (all), `npm run test:watch` (re-runs on save).

## 6. In simple words

**How the SPA does the CSRF dance.** The server only accepts a POST/PUT/PATCH/DELETE if it carries a secret value
(the CSRF token) in the header `X-XSRF-TOKEN`, the same value as in the cookie `XSRF-TOKEN`. In `api/client.ts`:
1. the first time a "writing" call is made, the client asks `GET /api/auth/csrf`; the answer gives the header name and
   the token (and the server sets the cookie). The client keeps the token in memory;
2. every POST/PUT/PATCH/DELETE then gets the header automatically: screens never think about it;
3. at login the server issues a **new** token, so `login()` fetches it again right away; at logout the server deletes
   it, so the client forgets it and fetches a new one next time;
4. if the server still says `403 CSRF_INVALID` (token expired or replaced in another tab), the client fetches a new
   token and **retries the call once**. If it fails again, the error is shown (no endless loop).
An evil site can make your browser send our cookies, but it cannot read them, so it can never write the right header.

**What TanStack Query does for us.** It is a cache for server data. `useAuth()` asks for `/api/auth/me` under the
key `['me']`: the first component that needs it starts the request, all the others (menu, header, dashboard) get the
same answer without a second request, and all re-render when it changes. It gives `isPending` (show a spinner) and
`error` (show a message) for free, refreshes the data in the background when you come back to the window, and doesn't
retry pointless requests (4xx). For changes we use *mutations* (`useLogin`, `useSelectCompany`...): they give
`isPending` for the button spinner and `error` for the alert, and on success we put the new *me* into the cache, so
the whole screen updates at once. When the session or the company changes, `resetSessionData()` throws away every
cached answer of the previous company, so you never see the data of company A while working in company B. Future
lists (`useQuery(['customers'], ...)`) will work the same way.

**How lazy loading shrinks the bundle.** Normally Vite puts all the code in one big JavaScript file that the browser
must download before showing anything (more than 500 kB here, hence the warning in prompt #3). In `router.tsx` each
page is written as `lazy: page(() => import('./pages/LoginPage'))`: the `import()` with parentheses tells Vite "make a
separate file for this page and load it only when the route is opened". The build now shows one small file per page
(`LoginPage-….js` 1.7 kB, `AppLayout-….js` 119 kB, …) plus shared pieces; the login page does not download the menu
or the change-password form, and the warning is gone. Each future screen added the same way keeps the first download
small.

## 7. Things noticed but NOT fixed

1. **Vitest + Windows drive letter**: with the default pool, `npm test` fails in every file ("Vitest failed to find
   the runner") when the terminal is in `d:\...` (lower-case drive, which is how this VS Code workspace is opened);
   it works from `D:\...`. I set `test.pool: 'vmThreads'` in `vite.config.ts` (explained in a comment), which works
   from both. Worth re-checking when Vitest is upgraded (probably a Vitest bug).
2. **oxlint** failed once to load its native file right after `npm install` ("Cannot find module
   './oxlint.win32-x64-msvc.node'"); the next run worked (file was there; probably locked by the antivirus while new).
3. A folder **`build/generated-spring-modulith/javadoc.json`** appeared at the repo root (13:58, during my builds;
   Spring Modulith generates it). Not committed, not deleted; maybe add `build/` to `.gitignore`.
4. **Language at login**: by the prompt's rule, after login the user's saved language wins. If someone chooses العربية
   on the login page but their saved language is French, the screen switches back to French after login. An option:
   save the login-page choice to the user at login.
5. **Wrong current password on change-password is not counted** in the lockout (5 tries). Someone with a stolen open
   session could try passwords there without limit. Option: count those failures like login failures.
6. Change password keeps the current session id; rotating it (`changeSessionId()`) would be a little stronger.
7. Permissions are still frozen in the session until re-login / company switch (only the company itself is
   re-checked now); BLUEPRINT item added.
8. **Rapports** has no menu entry (not in the prompt's list); `reports.*` permissions show nothing yet.
9. No icons in the menu (would need `@ant-design/icons` as a declared dependency). On small screens the menu folds into
   antd's built-in button.
10. After login the user always lands on `/app` (or the picker), not on the URL they first tried to open.
11. When the backend is down, Vite's proxy answers an error page → the app shows the generic "Une erreur inattendue";
    a specific "serveur indisponible" text could be added.
12. antd has no `ar_DZ` locale: antd's own texts use `ar_EG`; dates use dayjs `ar-dz` (Algerian month names). The Arabic
    translations are mine: **please have a native speaker review `ar.json`**.
13. The App smoke test takes ~12 s (antd in jsdom is slow; it has a 60 s limit). It took far longer while Maven ran in
    parallel: run them one after the other.
14. `frontend/README.md` is still the Vite template text; CLAUDE.md section 3 doesn't mention `npm test` yet.
15. npm wrote `package.json` / `package-lock.json` with Windows line endings; Git normalizes them (warning only).
16. My live check changed the demo user's `updated_at/updated_by` (password changed and changed back, language ar → fr).

## 8. Files changed, in simple words

**Backend**
- `AuthController.java`: two new endpoints (change password, language) with their request bodies and checks.
- `AuthService.java`: password rules + "end my other sessions"; save language; the per-request check now answers
  VALID / COMPANY_LOST / INVALID instead of yes/no.
- `AuthRepository.java`: the SQL: status query also checks the company (still one query); read hash; update password;
  update language.
- `SessionValidationFilter.java`: on COMPANY_LOST, keeps the user logged in but without company (saved in the session).
- `SecurityConfiguration.java`: gives the filter the session-saving helper it now needs.
- `application.yaml`: database URL from `ERP_DB_URL`, like the CLI.
- Tests: `AccountIntegrationTests.java` (new), `ApiClient.java` (PUT support).
- `BLUEPRINT.md`: 3 pending items.

**Frontend**: see the file table in section 2. In short: `api/` = talking to the server, `i18n/` = languages,
`auth/` = who is logged in and what they may do, `layout/` = the frame, `pages/` = the screens, `router.tsx` = which
URL shows which page.
