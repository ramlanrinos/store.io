# frontend

The React app for store.io: the customer storefront and, later, the admin area (one app, role-based routing, see ADR-0003).

- **Stack:** React 19, TypeScript 5 (strict), Vite, Tailwind CSS 4, Vitest + Testing Library, npm (see ADR-0004)
- **Talks to:** the Node.js BFF only (never directly to the Spring Boot services)
- **Status:** shell (issue #10). One page, "System status", shows UP/DOWN for each service. No routing or login yet (M2).

## How it reaches the BFF
The page calls the relative path `/bff/status`, so the browser only ever talks to its own origin.
- **Dev:** the Vite dev server proxies `/bff` to `http://localhost:3000` (no CORS setup needed).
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
