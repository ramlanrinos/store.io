#!/usr/bin/env bash
# End-to-end smoke test: register, log in, role checks and logout, through the whole stack
# (Nginx -> BFF -> Auth service -> MySQL), exactly as a browser would use it.
#
# Needs the stack running (docker compose up --build) and a seeded admin:
#   INITIAL_ADMIN_EMAIL and INITIAL_ADMIN_PASSWORD must be set in the environment of this script
#   AND have been set in .env when the stack started (the Auth service creates that admin at start-up).
# Optional: BASE_URL (default http://localhost:${FRONTEND_PORT:-8080}).
# Uses only bash and curl. Prints PASS/FAIL per step and exits 1 if any step failed.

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

# 7. Logout ends the session
call POST /bff/auth/logout "$CJAR"
expect_status "customer logs out" 204
call GET /bff/auth/me "$CJAR"
expect_status "/me after logout" 401

# 8. CSRF guard: a login without the right Origin is refused
STATUS=$(curl -s -m 10 -o "$WORK/body" -w '%{http_code}' -X POST -H 'Content-Type: application/json' \
  -H 'Origin: http://evil.example' --data "{\"email\":\"$CUSTOMER_EMAIL\",\"password\":\"$CUSTOMER_PASSWORD\"}" \
  "$BASE/bff/auth/login" || echo "000")
expect_status "login from another origin is refused" 403

# 9. The Auth service's API docs are not published through Nginx (the path falls back to the React page)
call GET /v3/api-docs "$NOJAR"
expect_no_body "Auth OpenAPI docs are not exposed publicly" '"openapi"'

# 10. Only Nginx is public: the BFF port is not published on the host
if curl -s -m 3 -o /dev/null "http://localhost:3000/health"; then
  fail "BFF port 3000 is reachable from outside Compose"
else
  pass "BFF port 3000 is not published"
fi

echo
if [ "$failures" -eq 0 ]; then echo "All smoke tests passed."; exit 0; fi
echo "$failures smoke test step(s) failed."; exit 1
