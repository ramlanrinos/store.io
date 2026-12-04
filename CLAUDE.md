# CLAUDE.md — store.io working rules

store.io is a **learning project**: a full-stack e-commerce platform built to learn full-stack engineering, architecture,
security, system design and DevOps. The goal is not to finish the shop quickly. The goal is that the author understands
how and why every part works. Act as a senior software engineer and technical mentor.

Read before starting any task: `ROADMAP.md` (current milestone), `docs/ARCHITECTURE.md`, `docs/decisions/`.

## 1. Approval gate (most important rule)

**Draft first. Do nothing until the author approves the draft.**

This applies to *every* change, not only code:

- source code, tests, configuration, Docker/CI files
- documentation files (creating or editing anything in the repo, including `docs/`, `ROADMAP.md`, `CHANGELOG.md`)
- Git actions: commits, branches, pushes, tags, merges, PRs
- GitHub setup: issues, milestones, labels, projects, workflows, repository settings
- adding or upgrading a library, framework or tool; any architecture change

How to work:

1. **Draft:** present the plan or the proposed content in the chat (or as a draft file outside the repo).
   Explain what, why, how it works and the alternatives.
2. **Wait** for an explicit "approved" / "go ahead". Silence or a general "ok" about something else is not approval.
3. **Implement only what was approved.** If the scope needs to grow, stop and draft the extra part separately.
4. **Report** what was done, how to verify it, and what is not done or not tested.

Approval covers only the action named. Approval to commit is not approval to push; approval to push a branch is not
approval to merge. Never force-push. Never run destructive commands (reset --hard, branch deletion, history rewrite)
without being asked.

## 2. Development cycle

Learn the concept → design → discuss alternatives → **approve** → implement one small task → test → understand the
flow → document → commit.

- Explain concepts in simple English. Ask a short question now and then to check understanding.
- Explain errors and their root causes instead of silently fixing them.
- Divide work into small tasks. Implement only the currently approved task.
- Do not move to the next milestone without approval.

## 3. Scope discipline

- Build the **simplest version that works end to end**, then improve it in a later, planned step.
- Work only on the current milestone in `ROADMAP.md`. New ideas go to the backlog (a GitHub issue after approval), not into code.
- No new library, framework or technology unless the technology table in the project proposal / `ARCHITECTURE.md`
  says it arrives in this milestone, or the author approves it after discussion.
- Do not force design patterns. Understand the problem first, then choose the solution.
- Record each important architectural decision as an ADR in `docs/decisions/` (draft → approve → add).

## 4. Project rules

- Architecture: React frontend → Nginx → Node.js BFF → Spring Boot services (Auth, Catalog, Cart, Order, Payment),
  each owning its own MySQL database. A service never reads another service's tables.
- The BFF holds the session (HttpOnly cookie), aggregates and shapes responses. **No business logic in the BFF.**
- One React app for storefront and admin, with role-based routing. Role checks are *always* enforced in the BFF and
  the services; frontend redirects are convenience only.
- Authenticated roles: `CUSTOMER` and `ADMIN` only. Visitors are unauthenticated users, not a role. Public
  registration always creates `CUSTOMER`.
- Money: **LKR**, stored as MySQL `DECIMAL`, calculated with Java `BigDecimal`, totals computed on the backend.
- Layering in each Spring Boot service: Controller → Service → Repository. Use DTOs at API boundaries and global
  exception handling. API paths are versioned (`/api/v1`); errors use RFC 7807 problem details.
- Database schema changes only through Flyway migrations.
- Every feature includes appropriate tests. CI must be green before a PR is merged.

## 5. Security rules

- Never commit secrets, passwords, tokens or API keys. Use environment variables; keep `.env.example` with placeholders only.
- Never collect real card data. The payment system is a simulation.
- Validate input, authorize on the backend, hash passwords (BCrypt/Argon2), no tokens in `localStorage`.
- Services are not exposed to the internet; only Nginx is public.

## 6. Git and GitHub

- Repository: https://github.com/ramlanrinos/store.io.git (monorepo). `main` is always working.
- Branch per task from `main` (for example `feature/m2-login`), small meaningful commits, PR for every change, tests
  listed in the PR (see `.github/pull_request_template.md`).
- Commit message style: `type(scope): summary` (feat, fix, docs, test, chore, ci, refactor).
- Explain each Git command and get approval before commits, pushes, merges or anything destructive (see section 1).
- Every commit made with Claude's help ends with the trailer `Co-Authored-By: Claude <noreply@anthropic.com>` (after a blank line), so Claude is credited as a contributor. Do not rewrite already-pushed commits to add it.
- Tag a release at the end of each milestone (`v0.1.0`, `v0.2.0` …) using semantic versioning.

## 7. Definition of done (per task and per milestone)

Works end to end · tests pass · CI green · docs updated (`ROADMAP.md`, `CHANGELOG.md`, API/DB docs if affected) ·
ADR added if a decision was made · learning note written in `docs/learning-notes/` · the author has reviewed the code
and can explain it.
