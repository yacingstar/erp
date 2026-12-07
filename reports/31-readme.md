# 31 — Screenshots (automated) + README.md

Branch: `docs/readme` (from an up-to-date `main`). Nothing changed in `backend/` or `frontend/`. No SQL.

## What was added / changed

| File | What | Why |
|---|---|---|
| `README.md` | New root README (English): what it is, screenshots, features by module, architecture (Mermaid), 8 technical decisions with links, quality, local run, repository map, how it was built, license line. | Front page of the repository for recruiters and developers. |
| `docs/screenshots/*.png` | 6 screenshots, 1440 px wide at scale factor 2 (2880 px images). | Shown in the README. |
| `tools/screenshots/shoot.mjs` | Script that logs in through the real login page and takes the 6 screenshots. | Screenshots can be taken again after any UI change, the same way each time. |
| `tools/screenshots/package.json` + `package-lock.json` | Own package, one dependency: `playwright-core` 1.65.2. | See "New dependency" below. |
| `.gitignore` | `tools/screenshots/node_modules/`. | The tool's dependencies stay out of git. |

`frontend/README.md` was NOT changed: it is already a short custom text pointing to `CLAUDE.md` / `BLUEPRINT.md`, not
Vite's template.

## New dependency (dev-only, isolated)

`playwright-core` 1.65.2, only in `tools/screenshots/package.json` (not in the frontend, not in the backend, not in any
image or CI job). It is the library that drives a browser (click, type, wait, screenshot). The `-core` package does not
download any browser: it uses one already installed. Needed because the screenshots must go through the real login
page and the real screens (language switch, invoice list, counter basket).

## How the script works (simple words)

- **Login like a user**: opens `/login`, types phone + password, picks the company if asked.
- **Read-only guard**: every API call that is not a GET is aborted by the script itself, except `POST /auth/login`,
  `POST /auth/select-company` and `PUT /auth/me/language` (the language switch saves the user's language). No call was
  blocked in the runs (the script prints `BLOCKED ...` if one is). The counter basket lives only in the page; F9 is
  never pressed.
- **Waits for data**: network idle, no antd spinner / skeleton, fonts ready, 1 s for the chart animation. Before each
  picture it fails if a Vite error overlay or any error alert is visible (this caught the "Caisse fermée" case below).
- **Arabic**: clicks the app's own FR / العربية switch, checks `<html dir="rtl">`, takes the picture, switches back to
  French. Checked in the database afterwards: the owner's `app_user.language` is `fr`.
- **Invoice**: opens `/app/sales/invoices`, searches `FA-2026-00001`, clicks the row, then makes the viewport as tall as
  the page (1285 px), so header, all 6 lines and the totals (HT, TVA per rate, timbre, TTC) are in the picture.
- **Statement**: finds C006's id with a GET, opens `/app/payments/statements?partnerType=CUSTOMER&partnerId=…`.
- **Counter**: the owner has 2 depots, so the screen asks for one. The script picks the depot whose cash box has an OPEN
  session (GET `/treasury/cash-accounts`); with the other depot the screen shows « Caisse fermée », and opening a
  session would be a write. Then it scans `HUI-001` and `CAF-001` (Enter = add to basket).

### Browser: Edge is not installed on this PC

Neither `C:\Program Files (x86)\Microsoft\Edge\Application` nor `C:\Program Files\Microsoft\Edge\Application` exists
(no `msedge.exe` anywhere, no registry entry; no Chrome either). Installed: Vivaldi 8.2 (Chromium-based). So:
- With Edge present, the script uses the normal Playwright launch, `channel: "msedge"`. **This path was not run**
  (no Edge here).
- `--browser-path <exe>` (or `SHOOT_BROWSER_PATH`) uses another Chromium browser. Vivaldi refuses Playwright's own
  launch and new tabs (they hang), so for this path the script starts the browser itself (headless, temporary profile,
  debugging port), connects over CDP and drives the tab the browser opened. The scale factor comes from
  `--force-device-scale-factor=2` and the viewport from the window size: a CDP scale override gave tiled, broken images
  in Vivaldi. The temporary profile is deleted at the end (checked: nothing left in `%TEMP%`).
- Nothing was downloaded.

Command used (password given in the chat, passed only as an environment variable, written nowhere):
```
cd tools/screenshots && npm install
SHOOT_PASSWORD=*** node shoot.mjs --base-url http://localhost:5173 --login 0550000030 --browser-path "C:/Program Files/Vivaldi/Application/vivaldi.exe"
```

## Screenshots (all opened and checked by eye)

| File | Size (bytes) | Pixels | Content checked |
|---|---|---|---|
| `dashboard-fr.png` | 218 892 | 2880 × 1800 | KPI cards with values, 30-day sales chart, French menu |
| `dashboard-ar.png` | 214 154 | 2880 × 1800 | Same, Arabic, menu on the right, chart mirrored (RTL) |
| `invoice-fr.png` | 345 341 | 2880 × 2570 | FA-2026-00001, « Validé » « Payée », 6 lines, totals HT / TVA 0-9-19 % / timbre / TTC |
| `products-fr.png` | 267 484 | 2880 × 1800 | Product list BOI-001… with families, TVA, status |
| `statement-fr.png` | 189 329 | 2880 × 1800 | C006 — Épicerie du Marché: solde initial + 3 invoices, totals |
| `counter-fr.png` | 157 794 | 2880 × 1800 | PRIN depot, cash box open, HUI-001 + CAF-001 in the basket, total TTC 586,53 DA |

No error message, no dev overlay, no spinner in any of them. The invoice table has its own horizontal scroll at this
width (the « Marge » column is partly cut by the app's layout, not by the picture); everything the prompt names is
visible.

Checked in the database after the runs: the demo tenant's latest `sales_document.created_at` is 10:00 UTC (the seed
run), before the screenshot runs: no sale was created.

## Counting commands and their output

Run at the repository root (Git Bash) unless said otherwise.

```
$ ls backend/src/main/resources/db/migration/V*.sql | wc -l
23

$ find backend/src/main/java -name package-info.java      # top-level ones = modules
masterdata payments platform printing purchases reports sales shared stock   (9; shared = open shared kernel)

$ find backend/src/main/java -name '*.java' | xargs cat | wc -l
35680
$ find backend/src/test/java -name '*.java' | xargs cat | wc -l
13601
$ cat backend/src/main/resources/db/migration/*.sql | wc -l
3498
$ find frontend/src \( -name '*.ts' -o -name '*.tsx' \) ! -name '*.test.*' | xargs cat | wc -l
19016
$ find frontend/src -name '*.test.*' | xargs cat | wc -l
5344

$ grep -rE "@(Test|ParameterizedTest)\b" backend/src/test/java | wc -l
277                     # annotations; parameterized ones run several times, hence 459 below

# backend/: .\mvnw -q test  (exit 0), then counted from the surefire reports:
$ ls target/surefire-reports/TEST-*.xml | wc -l
65
$ (sum of tests="…" over the 65 files)
tests=459   failures=0   errors=0   skipped=3
# the 3 skipped: ImportPerformanceTests, PartnerImportPerformanceTests, ReportsPerformanceTests
# ("System property [perf] does not exist" = they run only with -Dperf)

# frontend/: npm test
 Test Files  29 passed (29)
      Tests  287 passed (287)
```

Note on the frontend tests: the FIRST `npm test` run happened while the backend tests ran at the same time and
reported `2 failed | 285 passed` in 373 s. The next two runs, alone, were `287 passed` in about 70 s. I did not keep
the names of the 2 failures; most likely timeouts under load. Worth watching.

Other facts used in the README, read from the files: CI jobs `backend`, `frontend`, `images` (`.github/workflows/ci.yml`,
Node 26.13.0); Dependabot weekly for maven, npm, docker ×2, docker-compose, github-actions; versions from `pom.xml`
(Spring Boot 4.2.0, Modulith 2.2.0, Java 25, POI 6.0.0), `frontend/package.json` (React ^19.3.1, antd ^6.7.2,
Vite ^8.4.1, TypeScript ~7.0.2, TanStack Query ^5.108.4, React Router ^8.5.3, Chart.js 4.6.2), `compose.yaml`
(postgres:18, gotenberg 8.40.0-chromium), `frontend/Dockerfile` (caddy:2.11.9).

## Links

Every relative link and image in the README was checked to exist with the exact case (31 paths, all present; the new
files are named in lower case by the script). The two PDF links go to `reports/30-screens/`. The Mermaid diagram was
not previewed on GitHub (I can't push); its syntax is plain `flowchart LR` with a subgraph.

## Things noticed, not fixed

- `CLAUDE.md` section 2 says Ant Design 6.7.0 and Vite 8.3.8; `frontend/package.json` now has ^6.7.2 and ^8.4.1
  (Dependabot updates). The README uses package.json.
- Dependabot does not watch `tools/screenshots/` (nor `tools/seed-demo/`, which has no dependency). Fine for a dev tool;
  add an npm entry if wanted.
- The README says "Node.js 26" because CI and the frontend Dockerfile use Node 26; there is no `engines` field in
  `frontend/package.json`.
- The invoice editor's lines table scrolls horizontally at 1440 px (the margin column is cut). UI detail, not touched.
- The backend and frontend were already running when I started, so I did not stop them. The database was left running.
