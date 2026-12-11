# ADR-0007: Catalog data model, pagination and access rules

- **Status:** Accepted
- **Date:** 2026-12

## Context
M3 turns the Catalog skeleton into a real service: 100 products in 5 categories, browsing with search, filters,
sorting and pages, and admin editing. Lists must never return everything at once, money must never be a float,
and only admins may change products.

## Decision
- **Tables (catalog_db):** `categories` (id, name, slug) and `products` (id, category_id, name, description,
  price, stock_quantity, image_url, active, created_at, updated_at). Ids are `BIGINT` auto-increment.
- **Money:** `price DECIMAL(12,2)` in LKR, `BigDecimal` in Java. Never `double`.
- **Soft delete:** an `active` flag. Public endpoints return active products only. A deleted product keeps its row,
  so later orders can still refer to it. Admins can list inactive products with a filter.
- **Pagination:** every list endpoint takes `page` (from 0) and `size` (default 20, maximum 50) and returns
  `{content, page, size, totalElements, totalPages}`. A larger `size` is capped, not an error. There is no
  endpoint that returns an unbounded list.
- **Search and filters:** `q` (case-insensitive match on the name), `categoryId`, `minPrice`, `maxPrice` and
  `sort` (`price` or `name` or `createdAt`, with `asc` or `desc`). Unknown sort fields are rejected with 400, so
  a client cannot sort on any column. Indexes cover category, price, name and active.
- **Access:** the Catalog verifies the JWT itself with the public key (as in ADR-0005). `GET /api/v1/products`,
  `GET /api/v1/products/{id}` and `GET /api/v1/categories` are public. `/api/v1/admin/**` needs `ROLE_ADMIN`.
- **Stock:** `stock_quantity` is stored and shown now. Reserving and decreasing stock comes with checkout (M4).
- **Images:** an optional `image_url` text column. No upload and no CDN in M3.
- **Seed data:** one Flyway migration inserts the categories and 100 products. It is deterministic, so every
  environment starts with the same catalog.
- **Errors:** RFC 7807 problem details, as in Auth.

## Alternatives considered
- **Integer cents for money:** exact too, but the project rules choose `DECIMAL` and `BigDecimal`.
- **`deleted_at` instead of `active`:** records when, but nothing uses it yet.
- **Cursor pagination:** scales better for huge tables, but cannot show page numbers and is harder to learn.
  At this size, page and size is enough.
- **FULLTEXT search or Elasticsearch:** better ranking, but extra moving parts for 100 products.
  A `LIKE` on name can be replaced later behind the same API.
- **Checks only in the BFF:** simpler, but a service would trust anyone who reaches it. The rules say services
  always enforce roles.

## Consequences
- (+) Lists stay fast and bounded however large the catalog grows.
- (+) Orders can keep pointing at a product that was "deleted".
- (−) `LIKE '%text%'` cannot use an index for its leading wildcard, so search scans names. Fine for 100 rows;
  revisit if the catalog grows.
- (−) Offset pagination slows down on very deep pages and can shift if products change while a user pages.
