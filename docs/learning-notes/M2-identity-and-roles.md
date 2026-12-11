# M2 — Identity and roles: learning note

Status: **draft written with Claude's help. The self-check answers below are suggestions: rewrite them in your own
words before you consider M2 learned.**

## What was built
Users can register and log in, and the system knows who they are everywhere:

```
Browser ──cookie──▶ Nginx ──▶ BFF ──access token──▶ Auth service ──▶ auth_db
 (never sees          │        session store          signs and verifies
  a token)            │        (tokens live here)     tokens, roles, BCrypt
                      └─ serves the React app
```

- **Auth service:** registers customers, checks passwords (BCrypt), issues a 15-minute **access token** (a signed JWT)
  and a 7-day **refresh token** (random, stored only as a hash, replaced on every use). Verifies access tokens and
  protects `/api/v1/admin/**` for the `ADMIN` role. A first admin is created from environment variables.
- **BFF:** keeps the tokens in an in-memory session and gives the browser only an HttpOnly cookie. Refreshes the access
  token when it is about to expire. Blocks cross-site requests (Origin check) and limits login attempts.
- **Frontend:** login and register pages, and a different home page for a customer and an admin. Its redirects are a
  convenience; the real checks are in the BFF and the services.
- **Tests:** 122 in Auth (including attacks: forged, expired and odd tokens, path tricks), 36 in the BFF, 22 in the
  frontend, and a smoke script that runs the whole flow through the real stack in CI.

## What was hard, and what it taught
| Problem | Root cause | Lesson |
|---|---|---|
| Spring Boot 4 classes and starters were not where the old docs say | Boot 4 split its modules; Jackson 3 uses the package `tools.jackson`. | Read the version you actually use, not an older tutorial. |
| UUID ids and the role did not map to the database columns | Hibernate's default types did not match `CHAR(36)` and `VARCHAR`. | The Java type and the column type are two separate decisions: map them on purpose. |
| Two parallel requests could log a user out everywhere | The server treats a reused refresh token as theft; two requests refreshed with the same token. | Rotation makes concurrency a security matter. The BFF shares one refresh call per session. |
| An "expired token" test passed when it should fail | My test wrote the expiry time in the JVM time zone, while Hibernate stores UTC. | Time zones hide in tests too. Make the database do the date arithmetic. |
| A token with no `exp` was accepted | Spring's default check only rejects an expiry in the past. | Attack tests find gaps that happy-path tests cannot. Write them. |
| A failing "reuse" revoke was rolled back | The 401 was thrown inside a transaction, which undid the revoke. | A transaction rolls back on an exception unless you say otherwise (`noRollbackFor`). |
| The browser pane kept losing the GitHub sign-in | The pane's session is separate from the real browser. | Sign-ins belong to the user; ask, do not work around it. |

## Self-check (rewrite in your own words)
1. **Why BCrypt for passwords, but a plain SHA-256 for refresh tokens?**
   Suggested: a password is chosen by a human and can be guessed, so the hash must be slow (BCrypt) to make guessing
   expensive. A refresh token is 256 random bits, impossible to guess, so a fast hash is enough: it only needs to make a
   stolen database useless. BCrypt is hashing, not encryption: it cannot be reversed.
2. **The cookie is `SameSite=Lax`. Why also check the `Origin` header?**
   Suggested: Lax stops most cross-site POSTs, but it relies on the browser and still sends the cookie on some
   top-level navigations. The Origin check is a second, independent layer, and a JSON-only body means a plain HTML form
   cannot even make the request. Two layers, so one bug does not break protection.
3. **Why is there a unique index on the email and also a check in the service?**
   Suggested: the check gives a friendly 409 in the normal case; the index is the real guarantee, because two requests
   can pass the check at the same moment. The service maps the database error to the same 409.
4. **The React app redirects a customer away from `/admin`. Why must the BFF and Auth still check the role?**
   Suggested: anyone can call the API without the React app (curl, a script, edited JavaScript). A redirect is only
   a hint for honest users. Every layer that can be reached directly must decide for itself.
5. **Why does the admin seed refuse to promote an existing account?**
   Suggested: otherwise whoever registers the configured admin email first, or any later config change, could turn a
   normal account into an admin silently. The seed only creates; promotion would be a deliberate, separate action.
6. **Why is CSRF protection switched off in the Auth service but on in the BFF?**
   Suggested: Auth has no cookie and no session: callers send a token in a header, which a browser does not attach on
   its own, so there is nothing for a forged request to ride on. The BFF owns the cookie, so it owns the defence.

## Open questions and ideas
- A Redis session store (M7) so a BFF restart does not log everyone out.
- A small shared security module, or copied config, when the other four services get real APIs.
- Revoking access tokens before they expire (for example after demoting an admin), and whether the 15-minute window is
  acceptable.
- The `Secure` cookie flag, once HTTPS exists (M8).
- Where to run the `exp`-style attack tests for the other services.
