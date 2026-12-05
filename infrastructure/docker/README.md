# infrastructure/docker

Docker-related files shared by the whole system. The `docker-compose.yml` itself lives in the repository root.

- **Rule:** images use explicit tags (for example `mysql:8.4`), never `latest` (see ADR-0004)
- **Status:** the full stack runs with one command (issue #11): MySQL, five services, the BFF and the frontend.

## The full stack
```bash
cp .env.example .env        # replace every "change-me"
docker compose up --build   # add -d to run in the background
docker compose ps
```
```
Browser → frontend (Nginx, published on port 8080) → /bff → bff → five services → mysql
```
- **Only `frontend` is public.** Nginx serves the React app and forwards `/bff/` to the BFF (`frontend/nginx.conf`).
  The BFF and services have no published ports, so only Compose's private network can reach them.
- **Startup order:** each service waits for MySQL to be healthy; the BFF waits for the five services to start and
  has its own healthcheck; the frontend waits for the BFF to be healthy.
- **No healthcheck on the Java services yet:** their runtime image has no `curl` or `wget`. The BFF reports each
  service's real state at `/bff/status`, which is the check that matters. Revisit later (for example Actuator).
- **Wiring:** each service gets `DB_URL`, `DB_USER`, `DB_PASSWORD` for its own database; the BFF gets the five
  `*_URL` variables (`http://<name>-service:8080`).
- Look at logs with `docker compose logs -f <service>`.

## MySQL: one server, five databases
One `mysql:8.4` container holds five databases: `auth_db`, `catalog_db`, `cart_db`, `order_db`, `payment_db`.
Each service has its own user, and that user can only use its own database (`GRANT ALL ... ON <its_db>.*`).
So a service cannot read another service's tables, even by mistake (ADR-0001). `ALL` on its own database is what
Flyway needs to create and change tables.

How the databases are created: `mysql/init-databases.sh` is mounted into `/docker-entrypoint-initdb.d/`. The official
image runs it **once, on the first start with an empty data volume**. The script reads the `*_DB_NAME`, `*_DB_USER` and
`*_DB_PASSWORD` variables, so no passwords are written in committed files.

### Start it
```bash
cp .env.example .env        # then replace every "change-me" with your own value; .env is never committed
docker compose up -d mysql
docker compose ps           # wait until the status is "healthy"
```
Compose stops with a clear message if a required variable is missing.

The container is published on `127.0.0.1` only (not on your network), so you can run a service from the IDE.
Inside Compose, services reach it as `mysql:3306`. If port 3306 is already used by a MySQL installed on your machine,
set `MYSQL_HOST_PORT=3307` (or any free port) in `.env`.

### Check it
```bash
docker compose exec mysql mysql -uroot -p -e "SHOW DATABASES"
```
Type the root password when asked. You should see the five `*_db` databases. To check isolation, log in as one
service user (for example `auth_user`) and run `USE catalog_db`. MySQL must answer `Access denied`.

### Reset it
The init script does not run again if the data volume already exists. So if you change a database name, user or
password in `.env`, the old values stay in the volume. To start from scratch (this **deletes all database data**):
```bash
docker compose down -v
docker compose up -d mysql
```

Not covered here: backups and production hardening (M8).
