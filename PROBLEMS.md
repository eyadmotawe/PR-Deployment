# Engineering Problems & Trade-offs

A running log of real engineering problems encountered while building the PR Preview Deployment Platform, why naive implementations fail, how each is handled in the current code, and the remaining trade-offs.

---

## 1. Cross-Tenant Authorization, IDOR & Existence Leakage (Slices 1–2)

### Problem
In a multi-tenant platform (Organizations → Projects → Deployments), authentication (`SecurityFilterChain` verifying who you are) is not enough. Three distinct cross-tenant failure modes appear across nested and flat API routes:

1. **Tenant existence leakage (BOLA — `403` vs `404`):** If an authenticated user who does **not** belong to `org-123` calls `GET /api/orgs/org-123` or `DELETE /api/orgs/org-123/members/{userId}` and receives `403 Forbidden`, the API leaks that `org-123` exists.
2. **Nested-route IDOR:** On `DELETE /api/orgs/{orgId}/projects/{projectId}`, checking only that the caller is an `ADMIN` of `{orgId}` allows an `ADMIN` of **Org A** to pass a `projectId` belonging to **Org B** and delete Org B's project.
3. **Flat-route ownership chain & error-message side channels:** Endpoints like `GET /api/deployments/{id}`, `POST /api/deployments/{id}/approve`, and `POST /api/projects/{projectId}/deployments` do not include `{orgId}` in the URL. Even if both missing resources and unauthorized tenant lookups return HTTP `404`, returning `"Project not found"` for nonexistent IDs vs `"Organization not found"` for another tenant's project still leaks whether the ID exists.

### Root Cause
- Spring Security's URL rules (`.requestMatchers("/api/**").authenticated()`) operate before resource lookup and know nothing about tenant membership.
- Flat `Map<UUID, Project>` / `Map<UUID, Deployment>` lookups by primary key succeed regardless of which organization owns the record unless parent ownership is explicitly verified.
- Propagating inner-layer `404` detail strings directly exposes how far down the ownership chain a lookup got before failing.

### Current Solution
- **Centralized `404`-before-`403` guards** in `OrganizationService`:
  - `requireMember(orgId, userId)` throws `DomainException.notFound("Organization not found")` for both nonexistent orgs and non-members.
  - `requireAdmin(orgId, userId)` calls `requireMember` first, then throws `DomainException.forbidden("Admin role required")` only when the caller is already a confirmed `MEMBER`.
  - Admin checks run *before* looking up target users (`OrganizationService.addMember`), preventing non-members and `MEMBER`s from probing org endpoints.
- **Parent-child ownership check on nested routes** in `ProjectService.deleteProject`:
  - Verifies `organizationService.requireAdmin(orgId, callerId)` **and** checks `project == null || !project.organizationId().equals(orgId)` → `404 Not Found`.
  - Covered by `ProjectServiceTest.deleteProjectBlocksCrossOrgIdor` and `ProjectControllerTest.deleteProjectReturns404ForCrossOrgProjectId`.
- **Ownership-chain traversal + uniform `404` detail messages** on flat routes:
  - `ProjectService.requireProjectAccess` / `requireProjectAdmin` resolves `project → project.organizationId() → OrganizationService.requireMember`, remapping `NOT_FOUND` to `"Project not found"`.
  - `DeploymentService.requireDeploymentAccess` / `requireDeploymentAdmin` resolves `deployment → deployment.projectId() → ProjectService`, remapping `NOT_FOUND` to `"Deployment not found"`.

### Remaining Trade-offs
- **Cross-service TOCTOU window:** `ProjectService` and `DeploymentService` verify org role via `OrganizationService` *before* acquiring their own `lock`, leaving a narrow window where a mid-flight role demotion/removal could still let an in-flight write complete (to be tightened under a single `@Transactional` boundary in Slice 3).
- **Platform-wide username enumeration by org admins:** Any user can create their own org and call `POST /api/orgs/{orgId}/members` with arbitrary GitHub usernames; `404` vs `201` reveals whether that GitHub user has previously signed into the platform (deliberate KISS trade-off for skipping invite emails/tokens).

---

## 2. GitHub Username Collision & Mutable External Handles (Slices 1–2)

### Problem
GitHub's immutable identifier is `github_id`, while a GitHub `username` is mutable and can be reclaimed by another user after a rename. In the initial Slice 1 design (`UserService.upsertFromGitHub` keyed by `githubId` with a non-unique `username`):

1. Alice (`github_id = 101`, handle `octocat`) logs in and is stored with `username = "octocat"`.
2. Alice renames her GitHub account to `alice-dev` without logging back into this platform.
3. Bob (`github_id = 202`) claims `octocat` on GitHub and logs in.
4. Both `101` and `202` now hold `username = "octocat"`. When an org `ADMIN` calls `POST /api/orgs/{orgId}/members` with `"username": "octocat"`, `UserService.findByUsername` iterates `ConcurrentHashMap.values().stream().filter(...).findFirst()` in arbitrary bucket order—risking granting org access to the **wrong person** (and throwing `IncorrectResultSizeDataAccessException` in Spring Data JPA).

### Why the Naive Fix Fails
Adding `UNIQUE (LOWER(username))` while still blindly syncing GitHub handles on every OAuth login causes Bob's login to fail with a unique-constraint violation because Alice's stale row still holds `"octocat"`.

### Options Evaluated
| Approach | Fixes collision bug? | Supports inviting non-users? | Trade-off |
| :--- | :--- | :--- | :--- |
| Synced GitHub username + clear stale holder on login | Yes | No | Stale user loses displayed handle until next login |
| **Platform-owned unique `username` + onboarding** *(chosen)* | **Yes (`UNIQUE` on `LOWER(username)`)** | No | Requires a post-OAuth onboarding step to collect `username` and `display_name` |
| Invite links (hashed, single-use TTL tokens) | Yes (binds to live `github_id` on accept) | Yes | Extra invites table, TTL/revocation, atomic redemption race handling, and token leakage risk |

### Current Solution
Decouple **authentication identity** (`github_id`) from **platform identity** (`username`, `display_name`):

- **Schema (`src/main/resources/schema.sql`):**
  - Changed `idx_users_username_lower` to `CREATE UNIQUE INDEX ... ON users (LOWER(username))` to enforce case-insensitive uniqueness.
  - Added `display_name TEXT NOT NULL` to `users`.
- **OAuth & Onboarding (`SecurityConfig`, `AuthController`, `UserService`):**
  - `SecurityConfig.oauth2UserService` refreshes only `avatar_url` for returning users (`syncAvatarIfExists`) and never auto-creates a user or overwrites `username`/`display_name`.
  - `SecurityConfig.oauth2SuccessHandler` redirects returning `github_id`s to `/home` and new `github_id`s to `/onboarding`.
  - `GET /api/me` returns `MeResponse(onboarded, user, suggestedUsername, suggestedDisplayName, avatarUrl)` so the SPA distinguishes unauthenticated (`401`) from signed-in-but-not-onboarded (`200`, `onboarded: false`).
  - `POST /api/onboarding` validates and atomically registers `(githubId, username, displayName)` via `UserService.registerUser` (`409 Conflict` on duplicate `githubId` or case-insensitive duplicate `username`), keeping `username` and `display_name` strictly `NOT NULL`.
  - `UserService.requireUser` returns `403 Forbidden ("Account onboarding required")` if an un-onboarded session calls `/api/orgs/**`, `/api/projects/**`, or `/api/deployments/**`.
  - `OrganizationService.MemberView` includes `displayName` alongside `username` and `avatarUrl`.

### Remaining Trade-offs
- **Teammates must sign up before being added:** Adding by platform `username` still cannot pre-add users who haven't completed onboarding yet.
- **GitHub handle vs. platform handle drift:** Because admins may associate teammates with their GitHub handle, the UI should show `display_name` and `avatar_url` alongside `username` to avoid human mix-ups.
- **Public handle discovery:** Org admins can still tell whether a platform `username` exists (`404` vs `201`), which is acceptable when platform usernames are treated as public handles.

