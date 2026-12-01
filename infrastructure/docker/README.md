# infrastructure/docker

Docker-related files shared by the whole system: MySQL initialisation and Compose helpers.
The `docker-compose.yml` itself lives in the repository root.

- **Rule:** images use explicit tags (for example `mysql:8.4`), never `latest` (see ADR-0004)
- **Status:** placeholder. MySQL with a database and user per service is tracked in issue #8, and the full
  `docker compose` stack in issue #11.
