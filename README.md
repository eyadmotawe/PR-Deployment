# PR Preview Deployment Platform (`v1.5`)

A Vercel / GitHub-org-style PR preview deployment platform built with Spring Boot 4, PostgreSQL, Docker CLI isolation, Nginx subdomain routing, GitHub webhooks, and a React + Vite SPA.

Org `MEMBER`s and external GitHub pull requests enter `PENDING_APPROVAL`; org `ADMIN`s explicitly approve them (or trigger directly as `QUEUED`), and bounded background workers build each commit's `Dockerfile` into an isolated container routed at `http://pr-<prNumber>-<shortProjectId>.localhost`.

---

## Architecture & Stack

- **Backend:** Java 21, Spring Boot 4.2 (Web MVC, Validation, Spring Security + GitHub OAuth2 Client, Spring Data JPA, `@Async`)
- **Database:** PostgreSQL 17 ([schema.sql](src/main/resources/schema.sql): `users`, `organizations`, `organization_members`, `projects`, `deployments`, `processed_webhooks`)
- **Containers & Routing:** Docker CLI via `ProcessBuilder` (`--memory=256m`, `--cpus=0.5`, `--pids-limit=64`, `--cap-drop=ALL`, `--security-opt=no-new-privileges`) + `nginx:1.27-alpine` on shared bridge network `prdeploy-preview`
- **Frontend:** React 19 + TypeScript + Vite SPA (`frontend/`) with `HttpOnly` session cookies + `XSRF-TOKEN` CSRF protection, styled with the `ui-ux-pro-max` Dark Mode OLED design system ([design-system/pr-deploy/MASTER.md](design-system/pr-deploy/MASTER.md))

---

## Local Setup

### 1. Environment Variables
Copy `.env.example` to `.env` and fill in your GitHub OAuth App credentials and webhook secret:

```bash
cp .env.example .env
```

In your GitHub OAuth App settings, set the authorization callback URL to:
```text
http://localhost:8080/login/oauth2/code/github
```

### 2. Start PostgreSQL & Nginx
```bash
docker compose up -d
```
- PostgreSQL listens on `localhost:5433` (`prdeploy` and `prdeploy_test` databases).
- Nginx listens on `http://localhost:80` (configurable via `NGINX_PORT`) with `/healthz` health check and catch-all `404` for unknown subdomains.

### 3. Run the Spring Boot Backend
```bash
./mvnw spring-boot:run
```
Backend runs on `http://localhost:8080`.

### 4. Run the React + Vite SPA Frontend
```bash
npm --prefix frontend install
npm --prefix frontend run dev
```
Frontend runs on `http://localhost:5173`.

---

## Testing Real GitHub Webhooks Locally

1. Push [examples/sample-preview-app](examples/sample-preview-app) (a minimal non-root `Dockerfile` listening on `PORT=8080`) to a GitHub test repository.
2. Expose `localhost:8080` via a tunnel, e.g. with Cloudflare Tunnel via Docker:
   ```bash
   docker run --rm --network host cloudflare/cloudflared:latest tunnel --url http://localhost:8080
   ```
3. In the test repository's **Settings → Webhooks**, add:
   - **Payload URL:** `https://<tunnel-host>/api/webhooks/github`
   - **Content type:** `application/json`
   - **Secret:** same value as `GITHUB_WEBHOOK_SECRET` in `.env`
   - **Events:** Pull requests
4. Add the repository as a Project in the SPA, then open, push to (`synchronize`), and close a PR.

---

## Running Tests & Builds

```bash
# Full backend unit + PostgreSQL + MockMvc test suite (fast, builds disabled)
./mvnw test

# Live Docker build + isolated container + Nginx subdomain routing + teardown test
# (requires `docker compose up -d nginx`)
./mvnw test -De2e.docker=true -Dtest=DockerNginxEndToEndTest

# Frontend strict TypeScript check + production bundle
npm --prefix frontend run build
```

See [PROBLEMS.md](PROBLEMS.md) for engineering trade-offs and solved concurrency, security, and routing edge cases across Slices 1–6.
