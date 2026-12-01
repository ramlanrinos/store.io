# store.io

A mobile-responsive e-commerce platform built as a **full-stack engineering and DevOps learning project**.
It uses a microservices architecture with a Node.js backend-for-frontend (BFF), and is developed in small milestones,
each ending in a working release.

> Status: **planning** — see [ROADMAP.md](ROADMAP.md) for the current milestone.

## Architecture at a glance

```
Browser (React) → Nginx → Node.js BFF → Auth | Catalog | Cart | Order | Payment (Spring Boot)
                                          each with its own MySQL database
```

Details: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)

## Tech stack (introduced gradually)

React · TypeScript · Vite · Tailwind CSS · Node.js + Express (BFF) · Java + Spring Boot · MySQL + Flyway ·
Docker + Compose · GitHub Actions. Later: Redis, RabbitMQ, Prometheus + Grafana, Kubernetes.
The milestone in which each technology arrives is listed in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Run locally

Not available yet. Milestone 1 delivers `docker compose up` for the whole system. This section will then list the
prerequisites, the environment setup (copy `.env.example` to `.env`) and the URLs.

## Documentation

| Document | Purpose |
|---|---|
| [ROADMAP.md](ROADMAP.md) | Milestones M1–M8, scope and status |
| [CHANGELOG.md](CHANGELOG.md) | What changed in each release |
| [CLAUDE.md](CLAUDE.md) | Working rules for the AI assistant |
| [docs/PROJECT_VISION.md](docs/PROJECT_VISION.md) | Goals, principles, MVP and backlog |
| [docs/REQUIREMENTS.md](docs/REQUIREMENTS.md) | Functional and non-functional requirements |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | System design, services, BFF, security flow |
| [docs/LEARNING_PLAN.md](docs/LEARNING_PLAN.md) | Concepts and self-checks per milestone |
| [docs/decisions/](docs/decisions/) | Architecture decision records (ADRs) |
| [docs/learning-notes/](docs/learning-notes/) | Notes written at the end of each milestone |

## Contributing workflow

Feature branch from `main` → small commits → pull request with tests → CI green → merge. See [CLAUDE.md](CLAUDE.md)
for the full rules.
