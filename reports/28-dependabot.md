# Report 28 — Dependabot settings + triage

Branch: `chore/dependabot-config` (from main; `reports/27-logging-support.md` was present). Nothing pushed, no PR opened.

## Part 0 — CLAUDE.md section 6
- Removed "Don't commit unless the prompt says to" and the old "push the branch at the end" rule.
- New single rule: commit work + report on the branch; do NOT push, open a PR, merge or touch main; the developer does it.
- Also removed "never merge unless the prompt says so" from the first line (it contradicted the new rule).

## Part 1 — .github/dependabot.yml
- `/deploy` entry is now `package-ecosystem: docker-compose` (GitHub docs list `docker-compose`, v2/v3 files). Same weekly schedule, group, limit 5.
- All three docker/docker-compose entries ignore `version-update:semver-major` for `*`.
- maven, npm, github-actions unchanged.
- Caveats (not verified on GitHub, only after the next Dependabot run):
  - GitHub's docs say Docker Compose has no SemVer-based version handling; the major ignore may be a no-op for the /deploy entry. Image tags in compose.prod.yaml (postgres major!) should be watched in the first PR.
  - Dependabot may only recognise compose files by name (`docker-compose*.yml` / `compose*.yaml`); `compose.prod.yaml` / `compose.local.yaml` should match, but check the Dependabot log after merge.
  - Where is the Java 25 image pinned? The /backend Dockerfile (docker entry) — that one is covered.

## Part 2 — triage (read-only; only action: PR #1 closed with the requested comment)

| PR | Title | Change | Type | CI |
|---|---|---|---|---|
| 1 | eclipse-temurin | 25.0.5 -> 26.0.2.1 | major | green (closed) |
| 2 | actions/setup-node | 5 -> 7 | major | green |
| 3 | node image (frontend) | 26.13.0 -> 26.14.0 | minor | green |
| 4 | actions/checkout | 5 -> 7 | major | green |
| 5 | actions/setup-java | 5 -> 6 | major | green |
| 6 | actions/upload-artifact | 5 -> 7 | major | green |
| 7 | backend group: Spring Boot, Modulith, Maven | 4.1.2->4.2.0, 2.1.1->2.2.0, 3.10.0->3.10.2 | minor | green |
| 8 | poi-ooxml | 5.5.1 -> 6.0.0 | major | **RED** |
| 9 | frontend group (12 packages) | e.g. vite 8.3.8->8.4.1, antd 6.7.0->6.7.2 | minor/patch | green |
| 10 | @types/node | 24.19.2 -> 26.6.11 | major | green |

### PR 8 failure (backend job, compile step)
```
XlsxTableReader.java:[97,30] ...Collector is not abstract and does not override abstract method
cell(java.lang.String,java.lang.String,org.apache.poi.ss.usermodel.Comment) in ...XSSFSheetXMLHandler.SheetContentsHandler
```
In POI 6 the callback `SheetContentsHandler.cell(...)` takes `org.apache.poi.ss.usermodel.Comment` instead of `XSSFComment`.
Our code: `XlsxTableReader.java:135` `cell(String, String, XSSFComment)`. The fix is small (change the type + import; the comment is not used). We also use POI in `XlsxSheet`, `ImportTemplates` etc. (XSSFWorkbook, SXSSFWorkbook, CellStyle, DataFormatter, OPCPackage, ZipSecureFile, XMLHelper); the compiler flagged only that one, but the import/report tests must run after the change to prove the rest still works (POI 6 also needs Java 17+, we are on 25).

### Majors — what could touch this repo
- **actions/checkout 7**: breaking change is about `pull_request_target` / `workflow_run` checking out fork PRs. Our ci.yml only uses `push` and `pull_request`, no inputs. Runs on node 24 (GitHub-hosted ubuntu-24.04 runners are fine). No impact.
- **actions/setup-java 6**: moved to ESM; input `jdkFile` renamed `jdk-file` (alias kept); Zulu metadata API change. We use `distribution: temurin`, `java-version: "25"`, `cache: maven` only. No impact.
- **actions/setup-node 7**: ESM, new cache outputs, removed a dummy NODE_AUTH_TOKEN export. We use `node-version`, `cache`, `cache-dependency-path` only (no npm publish). No impact.
- **actions/upload-artifact 7**: v6 runs on node 24 (runner >= 2.327.1, hosted runners ok); v7 adds optional `archive: false` for single-file uploads. We upload a directory with `name`/`path`/`retention-days`. No impact.
- **poi-ooxml 6**: see above; one confirmed compile break, code change needed.
- **@types/node 24 -> 26**: types only, no runtime effect. But CI/Docker run Node 26.x, and the types were on 24; 26 matches the runtime better. CI (lint, tests, build) is green.

### Table

| PR | Risk | Recommendation | Why |
|---|---|---|---|
| 1 | high | close (done) | Java 26 is not LTS; we stay on 25. |
| 2 setup-node 5->7 | low | merge | Only inputs we use are unchanged; CI green. |
| 3 node image patch | low | merge | Minor bump in the same Node 26 line; CI green incl. image build. |
| 4 checkout 5->7 | low | merge | Breaking change only concerns pull_request_target; we don't use it. |
| 5 setup-java 5->6 | low | merge | Only renamed an input we don't use; temurin 25 unaffected. |
| 6 upload-artifact 5->7 | low | merge | Our usage is unchanged; hosted runners meet the version. |
| 7 backend group (Boot 4.2.0, Modulith 2.2.0) | medium | merge after a closer look | CI green, but a Spring Boot minor can change defaults; read the 4.2 notes and run the app once. |
| 8 poi-ooxml 6 | medium | merge after a code change | `cell(...)` signature changed in XlsxTableReader; fix then run import/report tests. |
| 9 frontend group | low | merge | Minor/patch only; lint, tests, build green. |
| 10 @types/node 26 | low | merge | Types only; CI green. |

Order suggestion: GitHub actions (2,4,5,6) first, then 3, 9, 10, then 7, then 8 with its fix. Each PR touches `ci.yml` or lock files, so merge one by one and let Dependabot rebase the rest (`@dependabot rebase`).

## Noticed, not fixed
- PR 7 mentions Maven `apache-maven` 3.10.2 (the wrapper's Maven version); fine, but it changes `.mvn/wrapper`.
- Compose + semver-major ignore: see Part 1 caveats.
