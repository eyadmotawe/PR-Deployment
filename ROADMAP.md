# PR Preview Deployment Platform — Spring Boot Learning Roadmap

**Goal:** Build a Vercel/GitHub-org-style PR preview deployer with a separate SPA frontend (Landing → GitHub OAuth2 login → Authenticated Homepage → Organizations, Projects & Approval-Gated PR Preview Deployments). Org `MEMBER`s submit deploy requests (`PENDING_APPROVAL`), org `ADMIN`s confirm them (or submit directly as `QUEUED`), and Spring Boot builds & routes `http://pr-<num>.localhost` in the background.

**Philosophy:** Learn high-leverage Spring Boot, security, multi-tenant authorization, persistence, concurrency, Docker, and networking concepts using the **simplest idiomatic tools**. Zero fake-enterprise paperwork.

---

## Locked Minimal Stack
- **Backend:** Java 21 + Spring Boot 4.2 (Maven, Spring Web MVC, Validation, Spring Security + OAuth2 Client, Spring Data JPA, `@Async`)
- **Database:** PostgreSQL (via `docker-compose.yml`, 6 tables defined in `src/main/resources/schema.sql`: `users`, `organizations`, `organization_members`, `projects`, `deployments`, `processed_webhooks`)
- **Frontend:** Separate SPA (e.g., React + Vite) consuming Spring Boot JSON APIs (`HttpOnly` session cookies + CSRF)
- **Containers & Routing:** Docker CLI (via Java `ProcessBuilder`) + Nginx (`*.localhost` wildcard routing)
- **Webhook Testing:** `cloudflared` or `ngrok` tunnel to `localhost:8080`

### Intentional Simplifications (KISS / YAGNI)
| Skipped | Replaced With | Why |
| :--- | :--- | :--- |
| Password signup/signin + JWT + refresh tokens | GitHub OAuth2 ("Continue with GitHub" upsert) + Spring Security `HttpOnly` session cookie | OAuth2 handles signup and signin in one flow; stateful session cookies avoid token-in-URL leaks and custom JWT plumbing. |
| Email invites, invite tokens, `OWNER` 3rd role, Teams, ACL matrices | 2 roles (`ADMIN`, `MEMBER`) per org; `ADMIN` adds existing users directly by GitHub username | Teaches multi-tenant RBAC cleanly without email servers or enterprise IAM bloat. |
| Separate worker repo + Redis + BullMQ | Spring `@Async` + bounded `ThreadPoolTaskExecutor` | One Spring Boot app handles HTTP + background builds cleanly on the JVM. |
| Redis Cache-Aside | Direct PostgreSQL primary-key reads | Postgres PK lookups take `<1ms`. Caching small tables is premature optimization. |
| OpenAPI YAML, ADRs, Kanban, `API_SPEC.md` | `schema.sql` + Java `record` DTOs + automated HTTP tests | Keeps real executable artifacts as the single source of truth. |

---

## 5-Slice Concept-Driven Plan

### Slice 1: Spring Security, GitHub OAuth2 Login & User Identity API
- **What You Learn:**
  - OAuth2 Authorization Code flow (redirects, `state`, server-side code exchange, fetching GitHub profile).
  - Spring Security's `SecurityFilterChain` (how filters run before `DispatcherServlet`).
  - SPA auth mechanics: returning `401 Unauthorized` (instead of `302` redirects) on `/api/**`, `HttpOnly` session cookies, CORS, and CSRF for SPAs.
- **What You Build:**
  - GitHub OAuth2 login via `spring-boot-starter-security-oauth2-client` that upserts the user (in-memory `ConcurrentHashMap` first) and redirects back to the SPA homepage.
  - Endpoints: `GET /api/me`, `POST /api/logout` (plus Spring-managed `/oauth2/authorization/github` and `/login/oauth2/code/github`).
  - Automated `MockMvc` security tests verifying `401` when logged out, `200` with mocked OAuth2 user, and `204` on logout.
- **Done When:** Browser flow redirects Landing → GitHub → Spring callback → SPA Homepage, `GET /api/me` returns the signed-in user, unauthenticated `/api/**` returns `401`, and logout invalidates the session.

---

### Slice 2: Organizations, Projects, Approval-Gated Deployments & Error Handling
- **What You Learn:**
  - How `DispatcherServlet` and Jackson bind HTTP JSON requests to Java `record` DTOs and back.
  - Declarative boundary validation (`@Valid`) and RFC 9457 error responses (`ProblemDetail` via `@RestControllerAdvice`).
  - Multi-tenant org-scoped authorization (`404` for non-members, `403` for `MEMBER` calling `ADMIN`-only actions, preventing removal of the last `ADMIN`).
  - HTTP semantics for approval vs async work (`201 Created` for `PENDING_APPROVAL`, `202 Accepted` + `Location` when queued).
- **What You Build:**
  - Flat Spring Boot classes (`com.prdeploy`) with in-memory `ConcurrentHashMap` stores matching `src/main/resources/schema.sql`.
  - Endpoints:
    - Organizations: `POST /api/orgs`, `GET /api/orgs`, `GET /api/orgs/{orgId}`
    - Members (`ADMIN` only): `POST /api/orgs/{orgId}/members`, `PATCH /api/orgs/{orgId}/members/{userId}`, `DELETE /api/orgs/{orgId}/members/{userId}`
    - Projects: `POST /api/orgs/{orgId}/projects` (`ADMIN`), `GET /api/orgs/{orgId}/projects`, `DELETE /api/orgs/{orgId}/projects/{projectId}` (`ADMIN`)
    - Deployments:
      - `POST /api/projects/{projectId}/deployments` (`MEMBER` → `201 PENDING_APPROVAL`; `ADMIN` → `202 QUEUED`, auto-approved)
      - `GET /api/projects/{projectId}/deployments`, `GET /api/deployments/{id}`
      - `POST /api/deployments/{id}/approve` (`ADMIN` → `202 QUEUED`), `POST /api/deployments/{id}/reject` (`ADMIN` → `200 REJECTED`)
      - `DELETE /api/deployments/{id}` (`ADMIN` → `204 No Content`)
  - Automated `MockMvc` tests covering validation (`400`), role enforcement (`403`), non-member isolation (`404`), and approval flow (`201` → `202`).
- **Done When:** Full org → member → project → request/approve workflow passes via `./mvnw test`.

---

### Slice 3: PostgreSQL, Spring Data JPA & State Machines
- **What You Learn:**
  - Running PostgreSQL cleanly with Docker Compose.
  - JPA/Hibernate `@Entity` mapping for the 6 tables in `src/main/resources/schema.sql`, composite keys (`organization_members`), persistence context ("dirty checking"), and `@Transactional` atomicity.
  - Database-enforced integrity (`UNIQUE` constraints, `CHECK` constraints, foreign keys).
  - Domain State Machines (`PENDING_APPROVAL` → `QUEUED` → `BUILDING` → `READY` / `FAILED` → `DESTROYED`, and `PENDING_APPROVAL` → `REJECTED`) using Java `enum` transitions.
- **What You Build:**
  - `docker-compose.yml` with PostgreSQL.
  - JPA entities + `JpaRepository` interfaces replacing the in-memory maps while keeping controller contracts and tests unchanged.
  - `DeploymentStatus` enum enforcing legal state transitions and rejecting invalid ones (e.g., `REJECTED` → `QUEUED` or `DESTROYED` → `READY`).
- **Done When:** Orgs, members, projects, and deployments survive app restarts in PostgreSQL, illegal state transitions throw domain errors, and DB constraints reject duplicates.

---

### Slice 4: JVM Thread Pools, Safe OS Processes & Container Isolation
- **What You Learn:**
  - Concurrency on the JVM: keeping blocking builds off Tomcat request threads with `@Async` + bounded `ThreadPoolTaskExecutor` (`maxPoolSize = 2`).
  - Spawning child processes safely with `ProcessBuilder(List<String>)`: streaming stdout/stderr logs, enforcing timeouts (`waitFor`), and preventing shell command injection.
  - Linux container isolation: cgroups (`--memory=256m`, `--cpus=0.5`, `--pids-limit=64`), `--cap-drop=ALL`, and isolated Docker networks.
- **What You Build:**
  - Async build pipeline triggered whenever a deployment enters `QUEUED` (either via `ADMIN` submit or `ADMIN` approval).
  - `DockerBuildRunner` that clones the project's repo (`git clone --depth 1`) into `/tmp`, builds its `Dockerfile`, starts a constrained container, captures build logs into `Deployment.buildLogs`, and cleans up `/tmp` in `finally`.
- **Done When:** Queuing a deployment for a real GitHub repo returns `202` immediately, transitions `QUEUED → BUILDING → READY` in the background, and runs the container cleanly.

---

### Slice 5: Nginx Subdomain Routing & Real GitHub Webhooks
- **What You Learn:**
  - How reverse proxies inspect the HTTP `Host` header (`pr-42.localhost`) to route port 80 traffic to internal container IPs over a Docker bridge network.
  - Webhook security: exempting `/api/webhooks/github` from session/CSRF auth while authenticating it via `HMAC-SHA256` (`X-Hub-Signature-256`) on raw request `byte[]` with timing-safe comparison (`MessageDigest.isEqual`).
  - Webhook idempotency: handling GitHub's at-least-once retries via `X-GitHub-Delivery` + `processed_webhooks`.
- **What You Build:**
  - Nginx container in `docker-compose.yml` loading per-PR `.conf` files written by Spring Boot + zero-downtime `nginx -s reload`.
  - `POST /api/webhooks/github` handling `pull_request` (`opened`, `synchronize`, `closed`)—creating/updating deployments and tearing down container/image/route on close.
- **Done When:** Opening a real PR on a connected GitHub repo automatically creates/updates `http://pr-<num>.localhost` once queued, and closing the PR tears everything down.
