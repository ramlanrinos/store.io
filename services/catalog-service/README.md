# catalog-service

Categories, products, prices and stock.

- **Stack:** Java 25 (JDK), Spring Boot 4.2, Maven Wrapper (see ADR-0004)
- **Owns:** `catalog_db`
- **Status:** M3 in progress. It serves `GET /health`, has the catalog schema and a demo catalog of 100 products. The product API comes next (see `ROADMAP.md`).

## Endpoint
| Method | Path | Response |
|---|---|---|
| GET | `/health` | `{"service":"catalog-service","status":"UP"}` |

## Database
Decisions are in [ADR-0007](../../docs/decisions/ADR-0007-catalog-data-and-api-design.md). Flyway migrations:

| Migration | What it does |
|---|---|
| `V1__baseline.sql` | baseline |
| `V2__catalog_schema.sql` | `categories` and `products`; prices are `DECIMAL(12,2)` in LKR; `CHECK` constraints refuse a negative price or stock; soft delete uses the `active` flag |
| `V3__seed_catalog.sql` | demo data: 5 categories and 100 products (20 each), including a few with stock 0. Deterministic (no random values, fixed timestamps). It is a separate file so it can be left out of a production database later |

Indexes on `products`: `(active, category_id, price)` for the main list query, `(active, price)` for the same query without a category, and `(name)` for sorting by name. A test checks with `EXPLAIN` that the category and price list query uses the first one.

Product names are searched with `LIKE '%text%'`, which cannot use an index for the leading wildcard. That is fine for 100 rows (see the consequences in the ADR).

## Configuration (environment variables)
| Variable | Meaning | Default |
|---|---|---|
| `DB_URL` | JDBC URL, e.g. `jdbc:mysql://localhost:3306/catalog_db` | none (required) |
| `DB_USER` | database user | none (required) |
| `DB_PASSWORD` | database password | none (required) |
| `SERVER_PORT` | HTTP port | `8080` |

## Build and test
Needs a JDK 25 (not only a JRE) and a running Docker daemon (the Flyway test starts MySQL 8.4 with Testcontainers).
```bash
./mvnw verify
```
The first run is slow (it downloads dependencies and the `mysql:8.4` image).
If Testcontainers cannot find Docker Desktop, set `DOCKER_HOST=unix:///home/<you>/.docker/desktop/docker.sock`.

## Docker image
```bash
docker build -t store-io/catalog-service:dev .
```
The image runs as a non-root user. It needs the `DB_*` variables at start-up; docker-compose (issue #11) will provide them.
