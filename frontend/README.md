# ERP Grossiste — frontend

The single-page app of the ERP (React 19 + Vite + TypeScript + Ant Design, French and Arabic right-to-left). It talks
only to the backend's `/api`. Project rules, the stack and the backend commands are in [../CLAUDE.md](../CLAUDE.md);
the business decisions are in [../BLUEPRINT.md](../BLUEPRINT.md).

## Run it (development)

1. Start the database and the backend first (see [../CLAUDE.md](../CLAUDE.md), section 3):
   `docker compose up -d` at the repository root, then `.\mvnw spring-boot:run` in `backend/`.
2. In this folder:

   ```
   npm install        # once, and after a dependency change
   npm run dev        # http://localhost:5173
   ```

   Vite proxies `/api` to the backend on http://localhost:8080 (`vite.config.ts`), so the session cookie and the CSRF
   token work as in production.

## Check it

| Command | What it does |
|---|---|
| `npm test` | all Vitest tests once (jsdom, fake backend: no server needed) |
| `npm run test:watch` | the tests again on every save |
| `npm run lint` | oxlint |
| `npm run build` | type check (`tsc -b`) + production build into `dist/` |
| `npm run preview` | serves the built `dist/` locally |

## Where things are

| Folder | Contents |
|---|---|
| `src/api` | the one HTTP client (`client.ts`: JSON, CSRF, 401), `staleVersion.ts` (409 STALE_VERSION → « recharger ? ») |
| `src/auth`, `src/layout` | session, permissions, menu (`menu.ts`), layout |
| `src/crud`, `src/documents` | the shared list / side form, and the document editor (`useDocumentEditor.ts`) |
| `src/masterdata`, `src/sales`, `src/purchases`, `src/stock`, `src/payments`, `src/reports`, `src/settings` | one folder per backend module: screens, API calls, types, tests |
| `src/i18n` | `fr.json`, `ar.json` (every text of the screens), error messages by server code |
| `src/test` | test helpers (`render.tsx`: logged-in user, router, fake backend) |
