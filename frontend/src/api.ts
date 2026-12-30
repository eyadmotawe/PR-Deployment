import type {
  Deployment,
  MeResponse,
  MemberView,
  OrgRole,
  Organization,
  OrganizationDetail,
  ProblemDetail,
  Project,
  User,
} from "./types";

export const API_URL = ((import.meta.env.VITE_API_URL as string | undefined) ?? "http://localhost:8080").replace(
  /\/+$/,
  ""
);

export const GITHUB_LOGIN_URL = `${API_URL}/oauth2/authorization/github`;

export class ApiError extends Error {
  readonly status: number;
  readonly detail: string;
  readonly fieldErrors: Record<string, string>;

  constructor(status: number, problem: ProblemDetail | null) {
    const detail = problem?.detail || problem?.title || `Request failed (${status})`;
    super(detail);
    this.name = "ApiError";
    this.status = status;
    this.detail = detail;
    this.fieldErrors = problem?.errors ?? {};
  }
}

function readCookie(name: string): string | null {
  const prefix = `${encodeURIComponent(name)}=`;
  for (const part of document.cookie.split(";")) {
    const trimmed = part.trim();
    if (trimmed.startsWith(prefix)) {
      return decodeURIComponent(trimmed.slice(prefix.length));
    }
  }
  return null;
}

async function apiFetch<T>(path: string, init: RequestInit = {}): Promise<T> {
  const method = (init.method ?? "GET").toUpperCase();
  const headers = new Headers(init.headers);

  if (init.body !== undefined && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }

  if (method !== "GET" && method !== "HEAD" && method !== "OPTIONS") {
    const xsrf = readCookie("XSRF-TOKEN");
    if (xsrf) {
      headers.set("X-XSRF-TOKEN", xsrf);
    }
  }

  const response = await fetch(`${API_URL}${path}`, {
    ...init,
    method,
    headers,
    credentials: "include",
  });

  if (!response.ok) {
    let problem: ProblemDetail | null = null;
    try {
      problem = (await response.json()) as ProblemDetail;
    } catch {
      problem = null;
    }
    throw new ApiError(response.status, problem);
  }

  if (response.status === 204) {
    return undefined as T;
  }

  const text = await response.text();
  if (!text) {
    return undefined as T;
  }
  return JSON.parse(text) as T;
}

export const api = {
  getMe: () => apiFetch<MeResponse>("/api/me"),

  completeOnboarding: (payload: { username: string; displayName: string }) =>
    apiFetch<User>("/api/onboarding", {
      method: "POST",
      body: JSON.stringify(payload),
    }),

  logout: () => apiFetch<void>("/api/logout", { method: "POST" }),

  listOrgs: () => apiFetch<Organization[]>("/api/orgs"),

  createOrg: (payload: { name: string; slug: string }) =>
    apiFetch<Organization>("/api/orgs", {
      method: "POST",
      body: JSON.stringify(payload),
    }),

  getOrg: (orgId: string) => apiFetch<OrganizationDetail>(`/api/orgs/${orgId}`),

  addMember: (orgId: string, payload: { username: string; role: OrgRole }) =>
    apiFetch<MemberView>(`/api/orgs/${orgId}/members`, {
      method: "POST",
      body: JSON.stringify(payload),
    }),

  updateMemberRole: (orgId: string, userId: string, role: OrgRole) =>
    apiFetch<MemberView>(`/api/orgs/${orgId}/members/${userId}`, {
      method: "PATCH",
      body: JSON.stringify({ role }),
    }),

  removeMember: (orgId: string, userId: string) =>
    apiFetch<void>(`/api/orgs/${orgId}/members/${userId}`, { method: "DELETE" }),

  listProjects: (orgId: string) => apiFetch<Project[]>(`/api/orgs/${orgId}/projects`),

  createProject: (orgId: string, payload: { name: string; repoUrl: string }) =>
    apiFetch<Project>(`/api/orgs/${orgId}/projects`, {
      method: "POST",
      body: JSON.stringify(payload),
    }),

  deleteProject: (orgId: string, projectId: string) =>
    apiFetch<void>(`/api/orgs/${orgId}/projects/${projectId}`, { method: "DELETE" }),

  listDeployments: (projectId: string) =>
    apiFetch<Deployment[]>(`/api/projects/${projectId}/deployments`),

  getDeployment: (deploymentId: string) => apiFetch<Deployment>(`/api/deployments/${deploymentId}`),

  createDeployment: (projectId: string, payload: { prNumber: number; commitSha: string }) =>
    apiFetch<Deployment>(`/api/projects/${projectId}/deployments`, {
      method: "POST",
      body: JSON.stringify(payload),
    }),

  approveDeployment: (deploymentId: string) =>
    apiFetch<Deployment>(`/api/deployments/${deploymentId}/approve`, { method: "POST" }),

  rejectDeployment: (deploymentId: string) =>
    apiFetch<Deployment>(`/api/deployments/${deploymentId}/reject`, { method: "POST" }),

  deleteDeployment: (deploymentId: string) =>
    apiFetch<void>(`/api/deployments/${deploymentId}`, { method: "DELETE" }),
};
