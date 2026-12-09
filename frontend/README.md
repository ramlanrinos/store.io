# frontend

The React app for store.io: the customer storefront and, later, the admin area (one app, role-based routing, see ADR-0003).

- **Stack:** React 19, TypeScript 5 (strict), Vite, Tailwind CSS 4, Vitest + Testing Library, npm (see ADR-0004)
- **Talks to:** the Node.js BFF only (never directly to the Spring Boot services)
- **Status:** register, login and role-based pages (issue #38), plus the "System status" page. The pages for customers (`/`) and admins (`/admin`) are placeholders until M3.

## Pages and routing
Routing uses `react-router`. A visitor, a customer and an admin see different pages:

| Path | Who | What |
|---|---|---|
| `/login`, `/register` | visitors | forms; a signed-in user is sent to their home page |
| `/` | CUSTOMER | storefront placeholder |
| `/admin` | ADMIN | admin placeholder with a "Check admin API" button |
| `/status` | everyone | system status |

On start the app calls `GET /bff/auth/me`; `401` means visitor. Login and register go through the BFF, which sets an
HttpOnly cookie. The app never sees or stores a token. Every POST is sent as JSON (even an empty `{}`), because the BFF's
CSRF guard rejects other content types. **The redirects are convenience only:** the BFF and the services enforce roles.

## How it reaches the BFF
The app calls relative `/bff/...` paths, so the browser only ever talks to its own origin.
- **Dev:** the Vite dev server proxies `/bff` to `http://localhost:3000` (no CORS setup needed). The BFF only accepts
  POSTs whose `Origin` equals its `PUBLIC_ORIGIN`, so start it with `PUBLIC_ORIGIN=http://localhost:5173` when you
  use the dev server (the default `http://localhost:8080` is for Docker).
- **Docker (issue #11):** Nginx will serve these files and proxy `/bff` to the BFF.

## Run and test
Needs Node 24 (`.nvmrc`; with nvm run `nvm use`).
```bash
npm install
npm test            # Vitest, fetch is mocked, no BFF needed
npm run typecheck
npm run build       # typecheck + production build into dist/
npm run dev         # http://localhost:5173, start the BFF on port 3000 to see real data
```

## Docker image
```bash
docker build -t store-io/frontend:dev .
docker run --rm -p 8080:80 store-io/frontend:dev
```
The image is Nginx serving the built files, with a fallback to `index.html` for client-side routes.
The `/bff` proxy is not configured yet, so the status page shows "BFF unreachable" until issue #11.
