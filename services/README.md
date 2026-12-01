# services

The Spring Boot microservices (see ADR-0001). One folder per service, and **each service owns its own database**:
a service never reads another service's tables, it calls that service's API.

| Folder | Responsibility | Database | Real features arrive | Skeleton issue |
|---|---|---|---|---|
| `auth-service` | users, roles, passwords, tokens | `auth_db` | M2 | #3 |
| `catalog-service` | categories, products, prices, stock | `catalog_db` | M3 | #4 |
| `cart-service` | customer carts | `cart_db` | M4 | #5 |
| `order-service` | orders and their status history | `order_db` | M4 | #6 |
| `payment-service` | simulated payments and refunds | `payment_db` | M5 | #7 |

Common stack for all five: Java 25, Spring Boot 4.2, Maven with the Maven Wrapper, Flyway (see ADR-0004).
Each service is an independent Maven project with the same Spring Boot version.
