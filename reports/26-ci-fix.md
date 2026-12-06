# Prompt 26 — Fix the backend CI job + dependency updates

Branch: `fix/ci-backend` (from `main`), pushed, not merged.

## What I did

1. **`backend/mvnw` executable bit.** The file was committed as mode `100644` (repo edited on
   Windows), so the "backend" job on GitHub Actions (Linux runner) failed instantly with
   `./mvnw: Permission denied` (exit 126) — the backend test suite and the dependent "images" job
   had never actually run on CI. Fixed with `git update-index --chmod=+x backend/mvnw`. Confirmed
   with `git ls-files -s backend/mvnw` → now `100755`, same blob hash as before (content
   untouched, only the mode changed — checked with `git diff` before committing).

2. **`.github/workflows/ci.yml`.** Bumped the 4 actions to their next major version, nothing else
   touched:
   - `actions/checkout@v4` → `@v5` (3 occurrences: backend, frontend, images jobs)
   - `actions/setup-java@v4` → `@v5`
   - `actions/setup-node@v4` → `@v5`
   - `actions/upload-artifact@v4` → `@v5`

3. **`.github/dependabot.yml`** (new file). Weekly checks for:
   - `maven` in `/backend`
   - `npm` in `/frontend`
   - `docker` in `/backend`, `/frontend`, `/deploy` (deploy has no Dockerfile of its own, but
     `deploy/compose.prod.yaml` pins image tags such as `caddy:2.11.9-alpine`, which Dependabot's
     docker ecosystem also tracks)
   - `github-actions` in `/` (the workflow file itself)

   Each ecosystem groups its minor+patch updates into one PR and caps open PRs at 5
   (`open-pull-requests-limit: 5`). No dependency was added.

4. Committed on `fix/ci-backend` and pushed to `origin`. Did not merge to `main`.

5. Watched the CI run with `gh run watch` (had to install the GitHub CLI and have you run
   `gh auth login` interactively first — it wasn't present in this environment and the repo is
   private, so I had no other way to check Actions results).

## CI result (run [47128227762](https://github.com/yacingstar/erp/actions/runs/47128227762))

All three jobs passed — this is the first time the backend job and the `images` job have ever
actually run (previously they failed in ~1s on the permission error):

- **backend** ✓ (5m18s) — Maven ran for real this time: **448 tests, 0 failures, 0 errors,
  3 skipped**, `BUILD SUCCESS`.
- **frontend** ✓ (1m12s) — lint, vitest, build all passed.
- **images** ✓ (1m17s) — backend and Caddy production images built; Caddyfile validated.

No failing tests to report, so nothing was skipped per the "don't fix backend test failures in
this prompt" instruction — there weren't any.

## Noticed but out of scope (not fixed)

- `deploy/` has no `Dockerfile` of its own (it only builds images defined in `backend/Dockerfile`
  and `frontend/Dockerfile` via `compose.prod.yaml`), so the `docker` Dependabot entry for
  `/deploy` will only pick up pinned image tags in the compose file (e.g. `caddy`), not a
  Dockerfile base image. This matches what the prompt asked for; flagging it in case a dedicated
  Dockerfile is ever added there.
- The GitHub CLI (`gh`) was not installed in this Windows environment, and the repo is private, so
  I had no way to check the Actions run without it. I installed it via `winget` (`GitHub.cli`) to
  complete this prompt's "wait for the CI run" step; you then ran `gh auth login` yourself in an
  interactive terminal (needed, since this session's tool runs non-interactively). Mentioning this
  since it's a change to the dev machine, not just the repo.
