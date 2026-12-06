# ADR-0005: Token design, signing keys and password hashing

- **Status:** Accepted
- **Date:** 2026-12

## Context
M2 adds login. The Auth service must prove who a user is to the other services, and users must stay logged in
without typing a password every few minutes. Tokens can be stolen, so a stolen token should work only briefly,
and a login must be possible to end (logout, revoke).

## Decision
- **Access token:** a JWT signed with **RS256** (RSA key pair). Lifetime **15 minutes**. Claims: `sub` (user id),
  `role` (`CUSTOMER` or `ADMIN`), `iat`, `exp`. No email or personal data inside.
- **Keys:** the Auth service signs with the **private** key. Every other service verifies with the public
  key. Both are PEM values supplied through environment variables. The repository holds placeholders only;
  the README documents an `openssl` command to generate a pair. Keys are never generated at start-up (a restart
  would log everyone out) and never logged.
- **Refresh token:** a random opaque string (not a JWT), lifetime **7 days**. Auth stores only its **SHA-256 hash**
  in `auth_db`, so a database leak does not leak usable tokens.
- **Rotation:** each refresh issues a new refresh token and invalidates the old one. Using an already-rotated or
  revoked token is refused (401).
- **Logout:** revokes the refresh token in `auth_db`. The access token still lives up to 15 minutes; this is the
  accepted trade-off of stateless JWTs.
- **Passwords:** hashed with **BCrypt** (Spring Security). Login errors never say whether the email or the
  password was wrong.
- **Verification:** every service verifies the JWT itself (signature, expiry, role). The BFF is not trusted
  as the only check.

## Alternatives considered
- **HS256 (shared secret):** simpler, but every service would hold a secret that can also *create* tokens.
  One leaked service would mean forged admin tokens.
- **Opaque tokens only, checked by calling Auth each time:** easy to revoke, but every request needs a network
  call to Auth, and Auth becomes a bottleneck and single point of failure.
- **Long-lived access token, no refresh:** simplest, but a stolen token stays valid for days.
- **Argon2 instead of BCrypt:** stronger against GPUs, but needs an extra library. BCrypt is adequate here and
  built into Spring Security. Can be revisited later.
- **Key distribution via a JWKS endpoint:** better for key rotation, but more moving parts. Out of scope for M2.

## Consequences
- (+) Services verify tokens offline, with no secret that can mint tokens.
- (+) A leaked database does not expose usable refresh tokens or passwords.
- (−) Revocation is not instant for access tokens (up to 15 minutes).
- (−) Key rotation is manual (replace the pair and restart); a JWKS endpoint is a later improvement.
- (−) The private key is the most sensitive secret so far: `.env` only, throwaway keys in CI.
