#!/usr/bin/env bash
# End-to-end smoke test, through the whole stack exactly as a browser would use it:
#   - Auth: register, log in, role checks, logout (Nginx -> BFF -> Auth service -> MySQL)
#   - Catalog: public browsing, the admin rules, and an admin editing a product that the shop then shows
#     (Nginx -> BFF -> Catalog service -> MySQL, with the real seed data and the real JWT check)
#
# Needs the stack running (docker compose up --build) and a seeded admin:
#   INITIAL_ADMIN_EMAIL and INITIAL_ADMIN_PASSWORD must be set in the environment of this script
#   AND have been set in .env when the stack started (the Auth service creates that admin at start-up).
# Optional: BASE_URL (default http://localhost:${FRONTEND_PORT:-8080}).
# Uses only bash and curl (grep and sed pick values out of JSON). Prints PASS/FAIL per step and exits 1 if any step failed.

set -u

BASE="${BASE_URL:-http://localhost:${FRONTEND_PORT:-8080}}"
ORIGIN="$BASE" # the BFF only accepts state-changing requests whose Origin equals its PUBLIC_ORIGIN
: "${INITIAL_ADMIN_EMAIL:?Set INITIAL_ADMIN_EMAIL (the seeded admin)}"
: "${INITIAL_ADMIN_PASSWORD:?Set INITIAL_ADMIN_PASSWORD (the seeded admin)}"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
CUSTOMER_EMAIL="smoke-$(date +%s)-$RANDOM@example.com"
CUSTOMER_PASSWORD="Smoke-pass-1x"
failures=0

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; failures=$((failures + 1)); }

# call METHOD PATH COOKIEJAR [JSON_BODY]
# Sends a browser-like request. Sets STATUS, and leaves the body in $WORK/body and headers in $WORK/headers.
call() {
  local method="$1" path="$2" jar="$3" body="${4:-}"
  local args=(-s -m 10 -X "$method" -o "$WORK/body" -D "$WORK/headers" -w '%{http_code}' -b "$jar" -c "$jar")
  if [ "$method" != "GET" ]; then
    args+=(-H 'Content-Type: application/json' -H "Origin: $ORIGIN" --data "${body:-{\}}")
  fi
  STATUS=$(curl "${args[@]}" "$BASE$path" || echo "000")
}

expect_status() { # NAME EXPECTED
  if [ "$STATUS" = "$2" ]; then pass "$1 ($STATUS)"; else fail "$1: expected $2, got $STATUS: $(head -c 300 "$WORK/body")"; fi
}
expect_body() { # NAME PATTERN
  if grep -q -- "$2" "$WORK/body"; then pass "$1"; else fail "$1: body does not match '$2': $(head -c 300 "$WORK/body")"; fi
}
expect_no_body() { # NAME PATTERN
  if grep -q -- "$2" "$WORK/body"; then fail "$1: body must not contain '$2'"; else pass "$1"; fi
}

CJAR="$WORK/customer.jar"; AJAR="$WORK/admin.jar"; NOJAR="$WORK/none.jar"
: > "$CJAR"; : > "$AJAR"; : > "$NOJAR"

echo "Smoke test against $BASE"

# 1. Register a customer
call POST /bff/auth/register "$NOJAR" "{\"email\":\"$CUSTOMER_EMAIL\",\"password\":\"$CUSTOMER_PASSWORD\"}"
expect_status "register a customer" 201

# 2. Log in as the customer: cookie is HttpOnly, no token reaches the browser
call POST /bff/auth/login "$CJAR" "{\"email\":\"$CUSTOMER_EMAIL\",\"password\":\"$CUSTOMER_PASSWORD\"}"
expect_status "customer logs in" 200
expect_body "login body has the CUSTOMER role" '"role":"CUSTOMER"'
expect_no_body "login body has no access token" 'accessToken'
expect_no_body "login body has no refresh token" 'refreshToken'
if grep -i '^set-cookie: sid=' "$WORK/headers" | grep -qi 'HttpOnly' \
   && grep -i '^set-cookie: sid=' "$WORK/headers" | grep -qi 'SameSite=Lax'; then
  pass "session cookie is HttpOnly and SameSite=Lax"
else
  fail "session cookie is missing or lacks HttpOnly / SameSite=Lax"
fi

# 3. /me
call GET /bff/auth/me "$CJAR"
expect_status "customer /me" 200
expect_body "/me says CUSTOMER" '"role":"CUSTOMER"'

# 4. A customer must not reach the admin API
call GET /bff/admin/ping "$CJAR"
expect_status "customer on the admin API is refused" 403

# 5 + 6. The seeded admin logs in and reaches the admin API (BFF -> Auth with the admin's token)
call POST /bff/auth/login "$AJAR" "{\"email\":\"$INITIAL_ADMIN_EMAIL\",\"password\":\"$INITIAL_ADMIN_PASSWORD\"}"
expect_status "seeded admin logs in" 200
expect_body "admin login says ADMIN" '"role":"ADMIN"'
call GET /bff/admin/ping "$AJAR"
expect_status "admin on the admin API" 200
expect_body "admin API answered" '"status":"ok"'

# 7. Catalog (M3)
# Picks the first number after "key": in the last response body, for example the "id" of a product.
json_number() { grep -o "\"$1\":[0-9]*" "$WORK/body" | head -n1 | grep -o '[0-9]*$'; }

# 7a. Public browsing needs no login
call GET /bff/catalog/categories "$NOJAR"
expect_status "public categories" 200
expect_body "categories include Electronics" '"name":"Electronics"'
call GET /bff/catalog/products "$NOJAR"
expect_status "public product list" 200
expect_body "product list is a page" '"totalElements":'
call GET '/bff/catalog/products?size=1000' "$NOJAR"
expect_status "an oversized page size is capped, not an error" 200
expect_body "size is capped at 50" '"size":50'
call GET '/bff/catalog/products?q=Optical%20Mouse' "$NOJAR"
expect_status "search by name" 200
expect_body "search finds the seeded mouse" 'Wireless Optical Mouse'
MOUSE_ID=$(json_number id)
call GET "/bff/catalog/products/${MOUSE_ID:-0}" "$NOJAR"
expect_status "product detail" 200
expect_body "detail is the mouse" 'Wireless Optical Mouse'
call GET '/bff/catalog/products?sort=password' "$NOJAR"
expect_status "an unknown sort field is refused" 400
call GET /bff/catalog/products/999999999 "$NOJAR"
expect_status "an unknown product" 404
call GET /bff/catalog/products/abc "$NOJAR"
expect_status "a non-numeric product id" 404

# 7b. Who may use the admin product API (Catalog checks the token itself)
call GET /bff/admin/products "$NOJAR"
expect_status "visitor on the admin products API is refused" 401
call GET /bff/admin/products "$CJAR"
expect_status "customer on the admin products API is refused" 403
call GET /api/v1/admin/products "$NOJAR"
expect_no_body "the Catalog admin API is not reachable through Nginx" '"totalElements"'

# 7c. An admin edits a product and the shop shows the change
ALPHA="SmokeAlpha-$RANDOM$RANDOM"
BETA="SmokeBeta-$RANDOM$RANDOM"
product_json() { # NAME
  echo "{\"categoryId\":1,\"name\":\"$1\",\"description\":\"Created by the smoke test.\",\"price\":1234.50,\"stockQuantity\":3}"
}
call POST /bff/admin/products "$AJAR" "$(product_json "$ALPHA")"
expect_status "admin creates a product" 201
expect_body "the new product is active" '"active":true'
NEW_ID=$(json_number id)
call GET "/bff/catalog/products/${NEW_ID:-0}" "$NOJAR"
expect_status "a visitor sees the new product" 200
expect_body "the visitor sees its name and price" "$ALPHA"
call GET "/bff/catalog/products?q=$ALPHA" "$NOJAR"
expect_body "the new product is found by search" "$ALPHA"

call PUT "/bff/admin/products/${NEW_ID:-0}" "$AJAR" "$(product_json "$BETA")"
expect_status "admin renames the product" 200
call GET "/bff/catalog/products?q=$BETA" "$NOJAR"
expect_body "the new name is found by search" "$BETA"
call GET "/bff/catalog/products?q=$ALPHA" "$NOJAR"
expect_no_body "the old name is gone" "$ALPHA"

call DELETE "/bff/admin/products/${NEW_ID:-0}" "$AJAR"
expect_status "admin deletes the product (soft)" 204
call GET "/bff/catalog/products/${NEW_ID:-0}" "$NOJAR"
expect_status "a visitor no longer sees the deleted product" 404
call GET "/bff/catalog/products?q=$BETA" "$NOJAR"
expect_no_body "search no longer finds the deleted product" "$BETA"
call GET "/bff/admin/products/${NEW_ID:-0}" "$AJAR"
expect_status "the admin can still read the deleted product" 200
expect_body "it is marked inactive" '"active":false'

call POST "/bff/admin/products/${NEW_ID:-0}/restore" "$AJAR"
expect_status "admin restores the product" 200
call GET "/bff/catalog/products/${NEW_ID:-0}" "$NOJAR"
expect_status "a visitor sees the restored product again" 200

# The admin API is also protected against requests from another origin (CSRF guard of ADR-0006)
STATUS=$(curl -s -m 10 -o "$WORK/body" -w '%{http_code}' -X DELETE -b "$AJAR" -H 'Content-Type: application/json' \
  -H 'Origin: http://evil.example' --data '{}' "$BASE/bff/admin/products/${NEW_ID:-0}" || echo "000")
expect_status "an admin delete from another origin is refused" 403

# Clean finish: leave the test product soft-deleted, so the shop is back to the seed data
call DELETE "/bff/admin/products/${NEW_ID:-0}" "$AJAR"
expect_status "the test product is removed again" 204

# 8. Logout ends the session
call POST /bff/auth/logout "$CJAR"
expect_status "customer logs out" 204
call GET /bff/auth/me "$CJAR"
expect_status "/me after logout" 401

# 9. CSRF guard: a login without the right Origin is refused
STATUS=$(curl -s -m 10 -o "$WORK/body" -w '%{http_code}' -X POST -H 'Content-Type: application/json' \
  -H 'Origin: http://evil.example' --data "{\"email\":\"$CUSTOMER_EMAIL\",\"password\":\"$CUSTOMER_PASSWORD\"}" \
  "$BASE/bff/auth/login" || echo "000")
expect_status "login from another origin is refused" 403

# 10. The Auth service's API docs are not published through Nginx (the path falls back to the React page)
call GET /v3/api-docs "$NOJAR"
expect_no_body "Auth OpenAPI docs are not exposed publicly" '"openapi"'

# 11. Only Nginx is public: the BFF port is not published on the host
if curl -s -m 3 -o /dev/null "http://localhost:3000/health"; then
  fail "BFF port 3000 is reachable from outside Compose"
else
  pass "BFF port 3000 is not published"
fi

echo
if [ "$failures" -eq 0 ]; then echo "All smoke tests passed."; exit 0; fi
echo "$failures smoke test step(s) failed."; exit 1
