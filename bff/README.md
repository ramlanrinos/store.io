# bff

The Node.js backend-for-frontend (see ADR-0002). It is the only backend the browser talks to.

- **Stack:** Node.js (LTS), TypeScript (strict), Express 5, npm (see ADR-0004)
- **Owns:** the browser session (HttpOnly cookie), aggregation of data from several services, response shaping
- **Does not own:** business logic and data storage. Those belong to the Spring Boot services.
- **Status:** placeholder. The BFF skeleton with a status endpoint is tracked in issue #9.
