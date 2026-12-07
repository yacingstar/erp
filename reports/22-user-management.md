# 22 — User management, custom roles, forced password change, plan limits (V18)

Status: **all checks green → committed on `feature/user-management`, merged `--no-ff` into `main`, branch deleted.**
(Commit `143a4fc` "Add user management, custom roles, forced password change, plan limits (V18)", merge `1ca5f8f`.)

## Results in one table

| Check | Result |
|---|---|
| `.\mvnw -q compile` | exit 0 |
| `.\mvnw test` | **Tests run: 403, Failures: 0, Errors: 0 — BUILD SUCCESS** (382 before + 21 new) |
| `npm run lint` (oxlint) | exit 0, no warning |
| `npm test` (vitest) | **26 files, 255 tests passed** (244 before + 11 new) |
| `npm run build` | OK, no big-bundle warning (largest chunk 435 kB, unchanged) |
| Live run (dev DB, backend + Vite proxy, Python urllib = curl) | V18 applied; owner created a cashier for PRIN, the cashier logged in with the temporary password, was blocked (403 `PASSWORD_CHANGE_REQUIRED`), changed it, then opened the counter endpoints. Servers stopped (8080 and 5173 free) |

**One migration: V18. No dependency added** (nothing new in `pom.xml` / `package.json`).

## PART 1 — small items from report 21

| Item | What I did |
|---|---|
| a) Counter bank accounts | **`GET /api/treasury/counter-bank-accounts`** (`sales.counter`): the active BANK / CCP accounts of the company, only `{id, code, name}`. The counter screen now uses it for Carte / Virement, so a cashier without `treasury.view` can choose the account |
| b) Prefilled payment not "unsaved" | `PaymentEditorPage`: the « Encaisser » / « Payer » prefill no longer sets `dirty`; leaving asks nothing until the user changes something |
| c) Accountant checklist | New line « Écart de caisse: a dedicated movement type » with the question (CASH_DIFFERENCE for v2.0 accounting) |

## PART 2 — V18 + CLI

`V18__user_management_and_plan_limits.sql`:
- `app_user.must_change_password BOOLEAN NOT NULL DEFAULT FALSE`.
- `tenant.max_users INT`, `tenant.max_depots INT` (NULL = unlimited), CHECK `> 0`.
- `role.active BOOLEAN NOT NULL DEFAULT TRUE` + CHECK "a system role is always active". The prompt asked to
  **archive** custom roles, and `role` had no `active` column. I added it here.
- erp_admin: `GRANT UPDATE (subscription_ends_on, status, plan, max_users, max_depots, updated_at) ON tenant` (column
  level) and `GRANT INSERT ON audit_log`.
- `platform_list_tenants()`: SECURITY DEFINER, `SET search_path = public, pg_temp`, REVOKE FROM PUBLIC, EXECUTE for
  erp_admin only.

**Why update-tenant needs no SECURITY DEFINER function**: the CLI runs `SET LOCAL ROLE erp_admin`, then
`set_config('app.tenant_id', id, true)`. The tenant's RLS policy then shows erp_admin that one row, and the column grant
lets it change only the plan columns. list-tenants does need a definer function, because erp_admin's own SELECT only ever
sees the current tenant. The function returns only the tenant rows; the CLI counts users and depots tenant by tenant,
as erp_admin under RLS. That way the owner role needs no new policy.

### CLI commands (in `backend/`, after `.\mvnw -q package -DskipTests`)
```
java -jar target\backend-0.0.1-SNAPSHOT.jar onboard-tenant --name "Démo 2" --company "Démo 2 SARL" --owner-name "Patron" --owner-phone 0550000009 --subscription-until 2027-12-31 --max-users 5 --max-depots 2
java -jar target\backend-0.0.1-SNAPSHOT.jar update-tenant --tenant-id 10 --subscription-until 2028-12-31
java -jar target\backend-0.0.1-SNAPSHOT.jar update-tenant --tenant-id 10 --status SUSPENDED
java -jar target\backend-0.0.1-SNAPSHOT.jar update-tenant --tenant-id 10 --max-users 5 --max-depots unlimited --plan PRO
java -jar target\backend-0.0.1-SNAPSHOT.jar list-tenants
```
- The limits are a number > 0 or `unlimited`; left out at onboarding = unlimited. update-tenant needs at least one
  change. `--status` accepts only ACTIVE or SUSPENDED (CLOSED stays a database value only).
- update-tenant prints `column: old -> new` and the usage (`users : 3/5`). If a new limit is below the current usage it
  prints a WARNING and deactivates nobody. It writes `audit_log` `TENANT_UPDATE` (user_id NULL = the platform).
- list-tenants prints `ID NAME STATUS PLAN SUBSCRIPTION END USERS/MAX DEPOTS/MAX`, with `EXPIRED` after a past date.
- Exit codes: 0 = OK, 1 = failed (unknown tenant, database), 2 = wrong options. Everything runs in one transaction.
- Documented in CLAUDE.md section 3. `BackendApplication` now goes through `platform.PlatformCommands`, which replaces
  `OnboardingCommand`. The shared option parser is `onboarding.CliOptions`, and `OnboardingRequest` uses it.

### Plan limits (`platform.plan.PlanLimits`)
Creating or reactivating a user when the active users already reach `max_users` → **409 `PLAN_LIMIT_REACHED`**
`{resource: USERS, current, max}`. Creating or unarchiving a depot (`DepotService`) when the active depots of **all**
the tenant's companies reach `max_depots` → the same error with `resource: DEPOTS`. A tenant-wide advisory lock makes two
creations at the same moment run one after the other. `GET /api/settings/plan` returns the usage
(`platform.users.manage` or `platform.settings.edit`).

## PART 3 — backend user management

### Endpoints (all `platform.users.manage` in the current company)
| Endpoint | Does |
|---|---|
| `GET /api/settings/users?q=&status=active\|archived\|all&companyId=` | list (archived = inactive), not paged |
| `GET /api/settings/users/options` | the companies (+ active depots) the manager may manage, the active roles |
| `GET /api/settings/users/{id}` | detail: identity, locked / lockedUntil, mustChangePassword, lastLoginAt, `manageable`, `self`, accesses |
| `POST /api/settings/users` `{fullName, phone, email, language, owner}` | 201 `{user, temporaryPassword}` (password shown ONCE) |
| `PUT /api/settings/users/{id}` | same body |
| `POST /api/settings/users/{id}/deactivate` \| `/reactivate` | |
| `POST /api/settings/users/{id}/reset-password` | `{temporaryPassword}`; must change it; lock cleared; sessions ended |
| `POST /api/settings/users/{id}/unlock` | clears `locked_until` and the counter |
| `POST /api/settings/users/{id}/accesses` `{companyId, depotId\|null, roleId}` | 201 detail |
| `PUT` / `DELETE /api/settings/users/{id}/accesses/{accessId}` | detail |
| `GET /api/settings/roles?status=` | system + custom roles, permissions, user count |
| `GET /api/settings/roles/permissions` | the catalogue, grouped, with FR **and AR** descriptions (I added `descriptionAr` to `Permission`) |
| `GET/POST /api/settings/roles`, `PUT /api/settings/roles/{id}`, `POST .../archive` \| `/unarchive` | custom roles |
| `GET /api/treasury/counter-bank-accounts` | part 1a (`sales.counter`) |
| `GET /api/settings/plan` | part 2 |

Phone is stored in its `+213…` form and email in lower case; at least one is required. A phone or email already used
anywhere in the system → 409 `LOGIN_TAKEN {field}`, shown under that field.

### Safety rules (codes translated FR + AR)
| Rule | Code |
|---|---|
| Only an owner creates / edits / deactivates / resets / unlocks an owner, changes an owner's accesses, or gives / takes `is_owner` | 403 `OWNER_ONLY` |
| The last active owner can't be deactivated nor lose `is_owner` (lock while counting) | 409 `LAST_OWNER` |
| No deactivating yourself / resetting your own password here / removing your own last access | 409 `SELF_DEACTIVATION` / `SELF_PASSWORD_RESET` / `LAST_OWN_ACCESS` |
| A non-owner works only in companies where one of their roles has `platform.users.manage` | 403 `COMPANY_NOT_MANAGEABLE` |
| Company isolation: a non-owner sees the users with an access in their companies (or without any access) and only those accesses; other users → 404 | `NOT_FOUND` |
| Identity / password / active of a user who also has accesses in a company the manager doesn't manage | 403 `USER_NOT_MANAGEABLE` |
| No escalation: a role given in company C must hold only permissions the manager has in C; a role may only **gain** permissions the manager has in the current company | 403 `PERMISSION_ESCALATION {permissions}` |
| A non-owner can't edit a role that is given in a company they don't manage | 403 `ROLE_USED_ELSEWHERE` |
| System roles are read-only; a role in use can't be archived; an archived / other-tenant role or company can't be given | 409 `SYSTEM_ROLE_READ_ONLY`, `ROLE_IN_USE {users}`, 400 `INVALID_REFERENCE` |
| Same user + company + depot twice | 409 `ACCESS_EXISTS` |

The manager's rights are read from the database at each request (`ManagerRights`), not from the session.

### Sessions and forced change
- `platform.auth.UserSessions` ends every session of a user, found by `principal_name`. It is called **after the commit**
  when a user's accesses, owner flag, deactivation or password reset change. A role's permission change ends the
  sessions of every user with that role; a rename alone does not. BLUEPRINT pending item ticked.
- `must_change_password`: login returns 200 with `me.user.mustChangePassword: true`. `SessionValidationFilter` reads the
  flag on every request. Only `GET /api/auth/me`, `POST /api/auth/change-password`, `POST /api/auth/logout`,
  `GET /api/auth/csrf` and `PUT /api/auth/me/language` are allowed; everything else gets 403 `PASSWORD_CHANGE_REQUIRED`.
  Changing the password sets the flag back to FALSE.
- **Audit**: one `audit_log` row per change: `USER_CREATE / UPDATE / DEACTIVATE / REACTIVATE / PASSWORD_RESET / UNLOCK`,
  `ACCESS_ADD / UPDATE / REMOVE`, `ROLE_CREATE / UPDATE / ARCHIVE / UNARCHIVE`, plus the CLI's `TENANT_UPDATE`. Each row
  holds who, the entity, and the old → new values. No password, hash or session id is ever written; the tests check this.

## PART 4 — screens (Paramètres, FR + AR, RTL through the existing locale provider)
- **Utilisateurs** (`/app/settings/users`): a list with name, owner / « Bloqué » / « Mot de passe à choisir » tags,
  phone, email, accesses summary, last login, status, and a company filter when there are several companies.
  « Utilisateurs : 4 / 5 » sits above it; when the limit is reached a warning explains what to do. The side form has the
  identity, the language, the owner switch (owner only) and Actif (disabled for yourself); it is read-only when the user
  is not manageable. The **« Accès »** tab lists company / depot or « Tous les dépôts » / role, with add, edit and remove.
  Buttons: « Réinitialiser le mot de passe » and « Débloquer » (when locked).
- **Temporary password dialog**: shown after a creation or a reset. It has the login, the password in large type,
  « Copier » and the warning « il ne sera plus jamais affiché ». After a creation the drawer stays on the new user so the
  Accès tab can be filled next.
- **Rôles** (`/app/settings/roles`): system roles are tagged « Prédéfini »; they are read-only and have « Dupliquer ».
  Custom roles can be archived. The editor shows the permissions as grouped checkboxes, with the description in the
  current language and the code. For a non-owner, the permissions they don't have are disabled.
- **First login**: `/choose-password` « Choisissez votre mot de passe » (temporary password, new password, confirm,
  logout). `RequireSession` sends every URL there while `mustChangePassword` is true, then on to the page first asked.
- **Dépôts**: « Dépôts : 2 / 3 » plus the full-limit warning; `PLAN_LIMIT_REACHED` is explained.
- Menu: Paramètres > Utilisateurs and Rôles (`platform.users.manage`). `ListPage` got a `statusLabelKey` prop (Actifs /
  Inactifs / Tous). `formErrors` puts `LOGIN_TAKEN` under its field.

## PART 5 — tests

| File | Tests | Proves |
|---|---|---|
| `platform/users/UserManagementIntegrationTests` (new) | 14 | create → temp password (12 chars, only a `{bcrypt}` hash stored) → login OK but other calls 403 `PASSWORD_CHANGE_REQUIRED` (select-company and writes too; me/language and logout still work) → change → full access, temp password refused; plan limits for users (create, reactivate) and depots (create, unarchive; all companies); reset ends 2 sessions and forces a change; unlock after 5 wrong passwords; a role edit ends its users' sessions and the next login has the new permission, a rename alone does not; an access change or deactivation ends sessions; escalation refused (role creation / edit, giving Gérant) and allowed inside one's own permissions; OWNER_ONLY (create owner, reset / deactivate / promote); last owner, self-deactivation, self-reset, own last access; audit rows in order, author = owner, no temp password / bcrypt / hash in the values; system role read-only, duplicate name, unknown permission, ROLE_IN_USE then archive, archived role not given; FR + AR catalogue; **company isolation** (manager of A doesn't see B's user, sees only A's access of a shared user, USER_NOT_MANAGEABLE, COMPANY_NOT_MANAGEABLE, options = A only, ROLE_USED_ELSEWHERE); **tenant isolation** (other tenant's user 404, its company and role INVALID_REFERENCE, its phone LOGIN_TAKEN); without the permission 403; counter bank accounts: BANK + CCP only (not CAISSE, not archived), only `id/code/name`, 403 for a Magasinier |
| `platform/onboarding/TenantAdminCliIntegrationTests` (new) | 7 | onboarding stores the limits (`unlimited` = NULL, `0` refused); update-tenant changes only the given columns, prints old → new, writes the audit row, warns below usage; wrong options → 2, unknown tenant → 1; list-tenants lists every tenant; EXPIRED mark and the "was expired" note; erp_app has no UPDATE on tenant and no EXECUTE on the function, PUBLIC neither, erp_admin may update `max_users` but not `name` |
| `settings/users.test.tsx` (new) | 8 | creation → dialog with the password, the login, Copier (clipboard) and the warning, then it closes; full plan explained; PLAN_LIMIT_REACHED in the form; phone or email required; « Dépôts : 2 / 3 »; role editor (system read-only, Dupliquer → « (copie) », checkboxes grouped, an ungrantable one disabled, POST body); Arabic descriptions; first login: every URL goes to the page, then the change opens the app |
| `sales/counter.test.tsx` | +1 | a cashier without `treasury.view` picks from the counter bank accounts, the id is sent, `/treasury/accounts` is never called |
| `payments/payments.test.tsx` | +2 | a payment only prefilled by « Encaisser » leaves without a question; once changed it asks |
| `layout/menuEntries.test.ts`, `test/render.tsx`, `App*.test.tsx` | changed | 32 menu entries (Utilisateurs, Rôles); `mustChangePassword` in the `me` fixtures |

Problems met on the way, all fixed: two compile errors (`this::user` was ambiguous with the `user(long)` method, and
`query(lambda)` was ambiguous between two JdbcClient overloads); one test made order-dependent by a shared tenant; in
jsdom, antd gives every aria id the same value and never finishes the leave animation, so the dialog tests find the
dialog by its content; the old depot test's fake backend answers `/plan` with a depot list, so `PlanUsageNote` now shows
nothing for an unknown answer.

## PART 6 — live run (dev database, demo owner 0550000001, through `http://localhost:5173/api`)

| Step | Answer |
|---|---|
| startup | `Migrating schema "public" to version "18 - user management and plan limits"`, started in 23 s |
| owner login / plan | 200 / users 1 (unlimited), depots 1 (unlimited) |
| create « Caissier Live PRIN » | 201, id 4, phone `+213550000099`, temp password of 12 chars, `mustChangePassword: true` |
| access PRIN / Caissier | 201 |
| cashier login with the temp password | 200, `mustChangePassword: true` |
| `GET /treasury/counter-bank-accounts` before the change | **403 PASSWORD_CHANGE_REQUIRED** |
| change password | 204; `me`: `mustChangePassword: false`, depot PRIN, Caissier permissions |
| counter endpoints: `/sales/settings`, `/treasury/cash-accounts`, `/treasury/counter-bank-accounts`, COMPTOIR lookup | 200 each (CAISSE 4 997,10; no bank account on the demo yet → `[]`) |
| cashier → `/settings/users` | 403 FORBIDDEN |
| owner resets the cashier's password | 200; the cashier's open session → **401** |
| SPA routes `/app/settings/users`, `/app/settings/roles`, `/choose-password` | 200 |
| `audit_log` | `USER_CREATE`, `ACCESS_ADD`, `USER_PASSWORD_RESET` by user 3, no secret |

**Dev data left behind** (users are deactivated, never deleted): user 4 « Caissier Live PRIN » (0550000099), active, with
a temporary password nobody needs. Reset it from the screen to use it, or deactivate it.

I could not click through the screens in a real browser; jsdom tests, the build and the calls above cover them. Please
try the scenario below once in FR and once in AR.

## Try it: create a Caissier for depot PRIN and log in as him in a private window
```
docker compose up -d            # repo root
.\mvnw spring-boot:run          # backend\
npm run dev                     # frontend\ -> http://localhost:5173, login 0550000001
```
1. **Paramètres > Utilisateurs**: « Utilisateurs : 2 (illimité) » (the owner + the live-run cashier). « Nouvel
   utilisateur »: name « Caissier PRIN », phone 0550 22 33 44, language Français → Enregistrer.
2. The dialog shows the **temporary password** once: press « Copier » (or write it down), then « J'ai noté le mot de
   passe ». The drawer stays on the new user.
3. Tab **Accès** → « Ajouter un accès »: Société = Démo Grossiste SARL, Dépôt = PRIN, Rôle = Caissier → Enregistrer.
4. Open a **private window** at http://localhost:5173 and log in with 0550223344 and the temporary password. Only
   « Choisissez votre mot de passe » is shown; typing `/app/sales/counter` in the address bar comes back to it. Type the
   temporary password, then a new one twice → « Enregistrer et continuer » → the dashboard. The menu has Ventes > Vente
   comptoir and no Paramètres.
5. Back in the owner window: **Paramètres > Rôles** → Caissier is « Prédéfini », read-only → « Dupliquer » → tick
   « Voir le stock… » → Enregistrer. Give the cashier this copy instead of Caissier (Accès > Modifier): the private
   window's next click goes back to the login page (session ended); after login the new permission is there.
6. Owner: « Réinitialiser le mot de passe » on the cashier → a new temporary password is shown, and the private window
   is logged out again. Wrong password 5 times in the private window → « Bloqué » in the list → « Débloquer ».
7. Try to deactivate yourself (the switch is disabled) or remove your own owner flag → « Il doit toujours rester au moins
   un propriétaire actif. »
8. Limits: `java -jar target\backend-0.0.1-SNAPSHOT.jar update-tenant --tenant-id 10 --max-users 3 --max-depots 1` →
   the Utilisateurs screen shows « Utilisateurs : 3 / 3 » with the explanation; « Nouvel utilisateur » → « Limite de
   votre abonnement atteinte (3 / 3)… ». Dépôts: « Dépôts : 1 / 1 ». Set them back with `--max-users unlimited
   --max-depots unlimited`. `list-tenants` shows everything.
9. Switch to العربية: the screens, the permission descriptions and the dialogs, right to left.

## Things noticed but NOT fixed
1. **`user_access` has no `created_at / created_by / updated_at / updated_by`** (V1), against CLAUDE.md's "every business
   table" rule. The audit rows cover who changed what, but the columns are missing.
2. **Ending sessions logs the user out**: they must log in again after an access or role change. A softer option is the
   still-open pending item « Refresh a user's depot list and permissions without a new login ». A manager who changes
   **their own** access is logged out too.
3. **Self-service is still thin**: the user can't change their own name, phone or email; the owner can do it for them.
4. `PERMISSION_ESCALATION` for role editing compares with the manager's permissions in the **current** company (a role is
   tenant-wide). Giving the role in another company is checked again against that company.
5. **A non-owner sees users without any access**: just-created users and users whose last access someone removed. Those
   users are in no company, so no data is exposed, but managers of different companies can all see them.
6. **Login uniqueness is system-wide**, so `LOGIN_TAKEN` tells a manager that a phone or email exists in **another
   tenant**. This can't be avoided with one unique login per person.
7. `ACCESS_EXISTS` only blocks the exact same company + depot. A user can hold both « Tous les dépôts » and a PRIN row in
   the same company; permissions are then the union (as before).
8. The live run's temporary password for user 4 was printed in my terminal output (dev database only). The cashier
   sessions created by the run were ended by the reset.
9. Arabic texts (~120 new keys plus the 36 permission descriptions in `Permission.descriptionAr`) are mine, so they fall
   under the native-speaker review item (ar.json and now Permission.java).
10. No screen for `audit_log` yet (`platform.audit.view` exists but nothing reads it). The pending item « audit_log rows
    for price changes, imports… » is still open.
11. `reports/` is in `.gitignore`, so this report is not in git (as before).

## Files changed, in simple words

**Backend**
- `V18__user_management_and_plan_limits.sql`: the "must change password" flag, the plan limits, `role.active`, erp_admin
  may update the plan columns and write audit rows, and the function that lists the tenants.
- `platform/PlatformCommands.java` (replaces `OnboardingCommand`): one door for the three commands.
- `platform/onboarding/CliOptions`, `TenantUpdateRequest`, `TenantAdminCli`: update-tenant and list-tenants;
  `OnboardingRequest` / `OnboardingCli` / `TenantOnboarding`: `--max-users` / `--max-depots`.
- `platform/users/*` (new): `UserController` / `UserService` (users and accesses), `RoleController` / `RoleService`
  (roles, catalogue), `ManagerRights` (+ loader: what the current manager may do), `UserRepository` (SQL), DTOs, errors.
- `platform/plan/*` (new): the limits and `GET /settings/plan`. `platform/audit/AuditLog` (new): writes one audit row.
- `platform/auth`: `UserSessions` (ends a user's sessions), `TemporaryPasswords` (random password, shared with
  onboarding), `SessionValidationFilter` + `AuthService` + `AuthRepository` (forced password change), `MeResponse`
  (`mustChangePassword`), `SecurityConfiguration` (passes the JSON error writer to the filter).
- `platform/Permission`: an Arabic description per permission. `platform/settings/DepotService`: the depot limit.
- `payments/treasury`: the counter bank-accounts endpoint.
- Tests: `UserManagementIntegrationTests`, `TenantAdminCliIntegrationTests`.

**Frontend**
- `settings/`: `UsersPage`, `AccessesTab`, `TemporaryPasswordModal`, `RolesPage`, `PermissionChecklist`,
  `PlanUsageNote`, `usersApi`, `users.test.tsx`; `DepotsPage` (plan usage).
- `pages/ChoosePasswordPage`, `auth/RequireSession` + `returnTo` (the forced redirect), `api/auth` (`mustChangePassword`).
- `router.tsx`, `layout/menu.ts`: the two new screens and `/choose-password`.
- `crud/ListPage` (status labels), `crud/formErrors` (LOGIN_TAKEN under its field).
- `sales/CounterPage` + `payments/api` (bank accounts for the counter), `payments/PaymentEditorPage` (prefill not dirty).
- `i18n/fr.json`, `ar.json`: menus, screens, plan, the new error codes.
- **BLUEPRINT**: « Users & roles rules » under Group 1, pending item ticked, the CASH_DIFFERENCE question.
  **CLAUDE.md** section 3: the limits and the two new commands.
