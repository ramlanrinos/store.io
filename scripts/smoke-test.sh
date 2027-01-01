#!/usr/bin/env bash
# End-to-end smoke test, through the whole stack exactly as a browser would use it:
#   - Auth: register, log in, role checks, logout (Nginx -> BFF -> Auth service -> MySQL)
#   - Catalog: public browsing, the admin rules, and an admin editing a product that the shop then shows
#     (Nginx -> BFF -> Catalog service -> MySQL, with the real seed data and the real JWT check)
#   - Cart and orders: add to cart, checkout, history, cancel, stock going down and back up, and the last-item case
#     (two customers check out at the same moment, exactly one gets it). Test products and orders are cleaned up.
#   - Exposure: the internal Catalog and Cart paths are not reachable through Nginx, and the services reject a
#     missing or wrong X-Internal-Key (checked from inside the Compose network with `docker compose exec`)
#
# Needs the stack running (docker compose up --build) and a seeded admin:
#   INITIAL_ADMIN_EMAIL and INITIAL_ADMIN_PASSWORD must be set in the environment of this script
#   AND have been set in .env when the stack started (the Auth service creates that admin at start-up).
# Optional: BASE_URL (default http://localhost:${FRONTEND_PORT:-8080}); COMPOSE (default `docker compose`, for example
# `docker compose -p myproject --env-file my.env` when the stack was started that way).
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

# call METHOD PATH COOKIEJAR [JSON_BODY [IDEMPOTENCY_KEY]]
# Sends a browser-like request. Sets STATUS, and leaves the body in $WORK/body and headers in $WORK/headers.
call() {
  local method="$1" path="$2" jar="$3" body="${4:-}" key="${5:-}"
  local args=(-s -m 10 -X "$method" -o "$WORK/body" -D "$WORK/headers" -w '%{http_code}' -b "$jar" -c "$jar")
  if [ "$method" != "GET" ]; then
    args+=(-H 'Content-Type: application/json' -H "Origin: $ORIGIN" --data "${body:-{\}}")
  fi
  if [ -n "$key" ]; then args+=(-H "Idempotency-Key: $key"); fi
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

# 7d. Cart and checkout (M4): buying, cancelling and the last item.
# Uses its own test products, so the seed data is not touched. Every run uses new customers and new products,
# and the test products are deleted (soft) and the test orders cancelled at the end, so later runs are not affected.
SHIPPING='{"shipping":{"name":"Smoke Tester","line1":"1 Test Road","city":"Colombo","phone":"0771234567"}}'
stock_of() { # PRODUCT_ID -> the public stock number of that product
  call GET "/bff/catalog/products/$1" "$NOJAR"
  json_number stockQuantity
}
# The BFF allows 10 register/login calls a minute per address (429 after that). A run uses most of them, so when
# a second run starts within the same minute, wait for the window to pass and try again.
call_auth() { # PATH JAR BODY
  call POST "$1" "$2" "$3"
  if [ "$STATUS" = "429" ]; then echo "      (rate limited, waiting 61 s)"; sleep 61; call POST "$1" "$2" "$3"; fi
}
new_customer() { # LABEL JAR -> registers and logs in a fresh customer
  local email="smoke-$1-$(date +%s)-$RANDOM@example.com"
  call_auth /bff/auth/register "$NOJAR" "{\"email\":\"$email\",\"password\":\"$CUSTOMER_PASSWORD\"}"
  call_auth /bff/auth/login "$2" "{\"email\":\"$email\",\"password\":\"$CUSTOMER_PASSWORD\"}"
  [ "$STATUS" = "200" ] || fail "could not log in the $1 customer: $STATUS"
}
test_product() { # NAME STOCK -> creates an active test product, sets BUY_ID
  call POST /bff/admin/products "$AJAR" "{\"categoryId\":1,\"name\":\"$1\",\"description\":\"Created by the smoke test.\",\"price\":1234.50,\"stockQuantity\":$2}"
  BUY_ID=$(json_number id)
}
OTHER_JAR="$WORK/other.jar"; THIRD_JAR="$WORK/third.jar"; : > "$OTHER_JAR"; : > "$THIRD_JAR"

# Who may use the cart and the orders
call GET /bff/cart "$NOJAR";                expect_status "a visitor on the cart is refused" 401
call GET /bff/orders "$NOJAR";              expect_status "a visitor on the orders is refused" 401
call GET /bff/cart "$AJAR";                 expect_status "an admin on the cart is refused" 403
call GET /bff/orders "$AJAR";               expect_status "an admin on the orders is refused" 403

race() { # JAR OUTPUT_PREFIX [IDEMPOTENCY_KEY] -> a checkout in the background (a new key unless one is given)
  local key="${3:-smoke-key-$RANDOM$RANDOM-r}"
  ( curl -s -m 20 -X POST -o "$2.body" -w '%{http_code}' -b "$1" -H 'Content-Type: application/json' \
      -H "Origin: $ORIGIN" -H "Idempotency-Key: $key" --data "$SHIPPING" "$BASE/bff/orders" > "$2.status" 2>/dev/null \
      || echo 000 > "$2.status" ) &
}

BUY="SmokeBuy-$RANDOM$RANDOM"
test_product "$BUY" 5
BUY_PRODUCT=$BUY_ID
[ -n "$BUY_PRODUCT" ] && pass "admin creates the product to buy (stock 5)" || fail "could not create the product to buy"

# A full purchase and a cancel
call POST /bff/cart/items "$CJAR" "{\"productId\":${BUY_PRODUCT:-0},\"quantity\":11}"
expect_status "a quantity above 10 is refused" 400
call POST /bff/cart/items "$CJAR" "{\"productId\":${BUY_PRODUCT:-0},\"quantity\":2}"
expect_status "customer adds 2 to the cart" 200
call GET /bff/cart "$CJAR"
expect_status "customer views the cart" 200
expect_body "the cart total is computed by the backend (2 x 1234.50)" '"total":2469'
KEY_A="smoke-key-$RANDOM$RANDOM-a"
call POST /bff/orders "$CJAR" '{"shipping":{"name":"","line1":"","city":"","phone":""}}' "$KEY_A"
expect_status "checkout with an empty address is refused" 400
call POST /bff/orders "$CJAR" "$SHIPPING"
expect_status "checkout without an Idempotency-Key is refused" 400
call POST /bff/orders "$CJAR" "$SHIPPING" "short"
expect_status "checkout with a malformed Idempotency-Key is refused" 400
call POST /bff/orders "$CJAR" "$SHIPPING" "$KEY_A"
expect_status "customer checks out" 201
expect_body "the order is PENDING_PAYMENT (stock reserved, nothing paid)" '"status":"PENDING_PAYMENT"'
expect_body "the order total is computed by the backend" '"total":2469'
ORDER_ID=$(json_number id)
[ "$(stock_of "${BUY_PRODUCT:-0}")" = "3" ] && pass "stock went from 5 to 3" || fail "stock should be 3 after buying 2"
call GET /bff/cart "$CJAR"
expect_body "the cart is empty after checkout" '"itemCount":0'
# Idempotent checkout (#110): the same key again returns the same order, and nothing is reserved a second time.
call POST /bff/orders "$CJAR" "$SHIPPING" "$KEY_A"
expect_status "the same key again is a replay" 200
expect_body "the replay is the same order" "\"id\":${ORDER_ID:-0}"
[ "$(stock_of "${BUY_PRODUCT:-0}")" = "3" ] && pass "the replay reserved nothing more (stock still 3)" || fail "stock should still be 3 after the replay"
call POST /bff/orders "$CJAR" '{"shipping":{"name":"Someone Else","line1":"9 Other Road","city":"Kandy","phone":"0712345678"}}' "$KEY_A"
expect_status "the same key with another address is refused" 422
call POST /bff/orders "$CJAR" "$SHIPPING" "smoke-key-$RANDOM$RANDOM-b"
expect_status "checkout with an empty cart is refused" 400
call GET /bff/orders "$CJAR"
expect_status "order history" 200
expect_body "the history lists the order" "\"id\":${ORDER_ID:-0}"
call GET "/bff/orders/${ORDER_ID:-0}" "$CJAR"
expect_status "order detail" 200
expect_body "the detail has the product name and the price paid" "$BUY"
new_customer other "$OTHER_JAR"
call GET "/bff/orders/${ORDER_ID:-0}" "$OTHER_JAR"
expect_status "another customer cannot see the order" 404
call POST "/bff/orders/${ORDER_ID:-0}/cancel" "$OTHER_JAR"
expect_status "another customer cannot cancel the order" 404
call POST "/bff/orders/${ORDER_ID:-0}/cancel" "$CJAR"
expect_status "customer cancels the order" 200
expect_body "the order is CANCELLED" '"status":"CANCELLED"'
[ "$(stock_of "${BUY_PRODUCT:-0}")" = "5" ] && pass "cancel put the stock back to 5" || fail "stock should be 5 after the cancel"
call POST "/bff/orders/${ORDER_ID:-0}/cancel" "$CJAR"
expect_status "a second cancel is refused" 409

# Idempotent checkout at the same moment (#110): two requests with one key create exactly one order
call POST /bff/cart/items "$OTHER_JAR" "{\"productId\":${BUY_PRODUCT:-0},\"quantity\":1}"
expect_status "the second customer adds 1 to the cart" 200
KEY_RACE="smoke-key-$RANDOM$RANDOM-race"
race "$OTHER_JAR" "$WORK/same-a" "$KEY_RACE"
race "$OTHER_JAR" "$WORK/same-b" "$KEY_RACE"
wait
SAME_A=$(cat "$WORK/same-a.status"); SAME_B=$(cat "$WORK/same-b.status")
if { [ "$SAME_A" = "201" ] && { [ "$SAME_B" = "200" ] || [ "$SAME_B" = "409" ]; }; } \
   || { [ "$SAME_B" = "201" ] && { [ "$SAME_A" = "200" ] || [ "$SAME_A" = "409" ]; }; }; then
  pass "two simultaneous checkouts with one key: one 201 and one replay or retry ($SAME_A and $SAME_B)"
else
  fail "same key at once: expected one 201 and one 200 or 409, got $SAME_A and $SAME_B"
fi
call GET /bff/orders "$OTHER_JAR"
expect_body "the key created exactly one order" '"totalElements":1'
[ "$(stock_of "${BUY_PRODUCT:-0}")" = "4" ] && pass "only one unit was reserved (stock 4)" || fail "stock should be 4 after one order of 1"
call GET /bff/orders "$OTHER_JAR"
SAME_ORDER=$(grep -o '"id":[0-9]*' "$WORK/body" | head -1 | cut -d: -f2)
call POST "/bff/orders/${SAME_ORDER:-0}/cancel" "$OTHER_JAR"
expect_status "the second customer cancels that order" 200
[ "$(stock_of "${BUY_PRODUCT:-0}")" = "5" ] && pass "cancel put the stock back to 5" || fail "stock should be 5 after the cancel"

# The last item: two customers check out at the same moment, exactly one gets it
LAST="SmokeLast-$RANDOM$RANDOM"
test_product "$LAST" 1
LAST_PRODUCT=$BUY_ID
[ -n "$LAST_PRODUCT" ] && pass "admin creates the last-item product (stock 1)" || fail "could not create the last-item product"
new_customer third "$THIRD_JAR"
call POST /bff/cart/items "$OTHER_JAR" "{\"productId\":${LAST_PRODUCT:-0},\"quantity\":1}"
expect_status "the second customer adds the last item" 200
call POST /bff/cart/items "$THIRD_JAR" "{\"productId\":${LAST_PRODUCT:-0},\"quantity\":1}"
expect_status "the third customer adds the last item" 200
race "$OTHER_JAR" "$WORK/race-a"
race "$THIRD_JAR" "$WORK/race-b"
wait
RACE_A=$(cat "$WORK/race-a.status"); RACE_B=$(cat "$WORK/race-b.status")
if { [ "$RACE_A" = "201" ] && [ "$RACE_B" = "409" ]; } || { [ "$RACE_A" = "409" ] && [ "$RACE_B" = "201" ]; }; then
  pass "exactly one of two simultaneous checkouts got the last item ($RACE_A and $RACE_B)"
else
  fail "the last item: expected one 201 and one 409, got $RACE_A and $RACE_B"
fi
if [ "$RACE_A" = "201" ]; then WINNER_JAR="$OTHER_JAR"; LOSER_BODY="$WORK/race-b.body"; WINNER_BODY="$WORK/race-a.body"
else WINNER_JAR="$THIRD_JAR"; LOSER_BODY="$WORK/race-a.body"; WINNER_BODY="$WORK/race-b.body"; fi
grep -q 'Insufficient stock' "$LOSER_BODY" && pass "the loser is told 'Insufficient stock'" || fail "the loser's answer: $(head -c 300 "$LOSER_BODY")"
cp "$WINNER_BODY" "$WORK/body"
WIN_ORDER=$(json_number id)
[ "$(stock_of "${LAST_PRODUCT:-0}")" = "0" ] && pass "the last item is sold out (stock 0, never negative)" || fail "stock should be exactly 0"
call POST "/bff/orders/${WIN_ORDER:-0}/cancel" "$WINNER_JAR"
expect_status "the winner cancels the order" 200
[ "$(stock_of "${LAST_PRODUCT:-0}")" = "1" ] && pass "cancel put the last item back (stock 1)" || fail "stock should be 1 after the cancel"

# Clean finish: the test products are deleted (soft); the test orders are all cancelled
call DELETE "/bff/admin/products/${BUY_PRODUCT:-0}" "$AJAR";  expect_status "the buying test product is removed" 204
call DELETE "/bff/admin/products/${LAST_PRODUCT:-0}" "$AJAR"; expect_status "the last-item test product is removed" 204

# 7e. The internal APIs (ADR-0008) are for the services only.
# Nginx forwards only /bff/, so every other path falls back to the React page (no JSON), and the BFF has no route for them.
call GET /api/v1/internal/carts/00000000-0000-0000-0000-000000000000 "$NOJAR"
expect_no_body "the Cart internal API is not reachable through Nginx" '"items"'
call POST /api/v1/internal/stock/reservations "$NOJAR" '{}'
expect_no_body "the Catalog internal API is not reachable through Nginx" '"title"'
call GET /bff/internal/carts/1 "$NOJAR"
expect_status "the BFF has no route to the internal API" 404
call GET /api/v1/orders "$NOJAR"
expect_no_body "the Order API is not reachable through Nginx" '"content"'

# The services reject a missing or wrong internal key. A browser can never reach a service, so the call is made
# from inside the Compose network (the BFF container has Node). Skipped when Compose is not available here.
COMPOSE="${COMPOSE:-docker compose}"
if $COMPOSE ps -q bff 2>/dev/null | grep -q .; then
  internal_status() { # METHOD URL [KEY]
    $COMPOSE exec -T bff node -e "const [m,u,k]=process.argv.slice(1);fetch(u,{method:m,headers:{'Content-Type':'application/json',...(k?{'X-Internal-Key':k}:{})},body:m==='GET'?undefined:'{}'}).then(r=>console.log(r.status)).catch(()=>console.log('000'))" "$@" 2>/dev/null | tr -d '\r\n'
  }
  CART_URL="http://cart-service:8080/api/v1/internal/carts/00000000-0000-0000-0000-000000000000"
  CATALOG_URL="http://catalog-service:8080/api/v1/internal/stock/reservations"
  [ "$(internal_status GET "$CART_URL")" = "401" ] && pass "Cart: no internal key is rejected (401)" || fail "Cart accepted a request without the internal key"
  [ "$(internal_status GET "$CART_URL" wrong-key-0123456789)" = "401" ] && pass "Cart: a wrong internal key is rejected (401)" || fail "Cart accepted a wrong internal key"
  [ "$(internal_status POST "$CATALOG_URL")" = "401" ] && pass "Catalog: no internal key is rejected (401)" || fail "Catalog accepted a request without the internal key"
  [ "$(internal_status POST "$CATALOG_URL" wrong-key-0123456789)" = "401" ] && pass "Catalog: a wrong internal key is rejected (401)" || fail "Catalog accepted a wrong internal key"
else
  echo "SKIP  internal-key checks (docker compose is not available for this stack here)"
fi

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
