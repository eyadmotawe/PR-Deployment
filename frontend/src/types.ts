export interface User {
  id: string;
  githubId: number;
  username: string;
  displayName: string;
  avatarUrl: string | null;
  createdAt: string;
}

export interface MeResponse {
  onboarded: boolean;
  user: User | null;
  suggestedUsername: string | null;
  suggestedDisplayName: string | null;
  avatarUrl: string | null;
}

export type OrgRole = "ADMIN" | "MEMBER";

export interface Organization {
  id: string;
  name: string;
  slug: string;
  createdAt: string;
}

export interface MemberView {
  userId: string;
  username: string;
  displayName: string;
  avatarUrl: string | null;
  role: OrgRole;
  joinedAt: string;
}

export interface OrganizationDetail {
  id: string;
  name: string;
  slug: string;
  createdAt: string;
  myRole: OrgRole;
  members: MemberView[];
}

export interface Project {
  id: string;
  organizationId: string;
  name: string;
  repoUrl: string;
  createdAt: string;
}

export type DeploymentStatus =
  | "PENDING_APPROVAL"
  | "REJECTED"
  | "QUEUED"
  | "BUILDING"
  | "READY"
  | "FAILED"
  | "DESTROYED";

export interface Deployment {
  id: string;
  projectId: string;
  prNumber: number;
  commitSha: string;
  status: DeploymentStatus;
  requestedBy: string | null;
  approvedBy: string | null;
  previewUrl: string | null;
  buildLogs: string | null;
  createdAt: string;
}

export interface ProblemDetail {
  title?: string;
  status?: number;
  detail?: string;
  errors?: Record<string, string>;
}
