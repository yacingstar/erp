# syntax=docker/dockerfile:1
# ============ ERP WEB IMAGE: the SPA built by Vite, served by Caddy (HTTPS + reverse proxy to the backend) ============
# Build (from deploy/):  docker compose -f compose.prod.yaml build caddy
# Build context = the REPOSITORY ROOT (compose.prod.yaml), but only frontend/ and testdata/ are sent
# (frontend/Dockerfile.dockerignore): "tsc -b" type-checks the tests too, and src/documents/totals.test.ts reads the
# shared testdata/document-totals.json (the same vectors as the backend's DocumentTotalsVectorTests).
# The Caddyfile is NOT baked in: compose.prod.yaml mounts deploy/Caddyfile (change it without rebuilding).

# ---------- 1. build: same Node.js version as dev (26.13.0), npm ci = exactly package-lock.json ----------
FROM node:26.13.0-trixie-slim AS build
WORKDIR /build/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY testdata/ /build/testdata/
COPY frontend/ ./
# tsc -b (type check) + vite build -> dist/ (hashed file names under dist/assets/)
RUN npm run build

# ---------- 2. runtime: Caddy serves /srv ----------
FROM caddy:2.11.9-alpine
COPY --from=build /build/frontend/dist/ /srv/
# The Alpine image has no time-zone data (TZ alone would mean UTC): the one zone file comes from the build stage
# (Debian tzdata) instead of a package download.
COPY --from=build /usr/share/zoneinfo/Africa/Algiers /usr/share/zoneinfo/Africa/Algiers
ENV TZ=Africa/Algiers
