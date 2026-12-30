import { useCallback, useEffect, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { ArrowRight, FolderSimple, Plus, Trash, UserPlus } from "@phosphor-icons/react";
import { ApiError, api } from "../api";
import { AppShell } from "../components/AppShell";
import { ConfirmDialog } from "../components/ConfirmDialog";
import { FormErrorSummary } from "../components/FormErrorSummary";
import { ModalDialog } from "../components/ModalDialog";
import type { MemberView, OrgRole, OrganizationDetail, Project } from "../types";

export function OrgDetailPage() {
  const { orgId } = useParams<{ orgId: string }>();
  const navigate = useNavigate();

  const [org, setOrg] = useState<OrganizationDetail | null>(null);
  const [projects, setProjects] = useState<Project[]>([]);
  const [loading, setLoading] = useState(true);
  const [pageError, setPageError] = useState<string | null>(null);
  const [actionBanner, setActionBanner] = useState<{ kind: "error" | "success"; text: string } | null>(null);

  // Create project modal state
  const [projectModalOpen, setProjectModalOpen] = useState(false);
  const [projectName, setProjectName] = useState("");
  const [repoUrl, setRepoUrl] = useState("");
  const [projectFieldErrors, setProjectFieldErrors] = useState<Record<string, string>>({});
  const [projectFormError, setProjectFormError] = useState<string | null>(null);
  const [projectFocusKey, setProjectFocusKey] = useState(0);
  const [creatingProject, setCreatingProject] = useState(false);

  // Add member modal state
  const [memberModalOpen, setMemberModalOpen] = useState(false);
  const [memberUsername, setMemberUsername] = useState("");
  const [memberRole, setMemberRole] = useState<OrgRole>("MEMBER");
  const [memberFieldErrors, setMemberFieldErrors] = useState<Record<string, string>>({});
  const [memberFormError, setMemberFormError] = useState<string | null>(null);
  const [memberFocusKey, setMemberFocusKey] = useState(0);
  const [addingMember, setAddingMember] = useState(false);

  // Confirmation dialogs
  const [projectToDelete, setProjectToDelete] = useState<Project | null>(null);
  const [memberToRemove, setMemberToRemove] = useState<MemberView | null>(null);
  const [confirmBusy, setConfirmBusy] = useState(false);
  const [updatingRoleId, setUpdatingRoleId] = useState<string | null>(null);

  const loadOrg = useCallback(async () => {
    if (!orgId) {
      return;
    }
    setLoading(true);
    setPageError(null);
    try {
      const [detail, projectList] = await Promise.all([api.getOrg(orgId), api.listProjects(orgId)]);
      setOrg(detail);
      setProjects(projectList);
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 401) {
          navigate("/", { replace: true });
          return;
        }
        setPageError(err.detail);
      } else {
        setPageError("Failed to load organization.");
      }
    } finally {
      setLoading(false);
    }
  }, [orgId, navigate]);

  useEffect(() => {
    loadOrg();
  }, [loadOrg]);

  const isAdmin = org?.myRole === "ADMIN";

  async function handleCreateProject(event: React.FormEvent) {
    event.preventDefault();
    if (!orgId) return;
    const errs: Record<string, string> = {};
    if (!projectName.trim()) errs.name = "Project name is required";
    if (!repoUrl.trim()) errs.repoUrl = "Repository URL is required";

    if (Object.keys(errs).length > 0) {
      setProjectFieldErrors(errs);
      setProjectFormError(null);
      setProjectFocusKey((k) => k + 1);
      return;
    }

    setCreatingProject(true);
    setProjectFieldErrors({});
    setProjectFormError(null);
    try {
      const created = await api.createProject(orgId, {
        name: projectName.trim(),
        repoUrl: repoUrl.trim(),
      });
      setProjects((prev) => [...prev, created]);
      setProjectModalOpen(false);
      setActionBanner({ kind: "success", text: `Project "${created.name}" created.` });
    } catch (err) {
      if (err instanceof ApiError) {
        setProjectFieldErrors(err.fieldErrors);
        setProjectFormError(Object.keys(err.fieldErrors).length > 0 ? null : err.detail);
      } else {
        setProjectFormError("Unable to create project.");
      }
      setProjectFocusKey((k) => k + 1);
    } finally {
      setCreatingProject(false);
    }
  }

  async function handleDeleteProject() {
    if (!orgId || !projectToDelete) return;
    setConfirmBusy(true);
    setActionBanner(null);
    try {
      await api.deleteProject(orgId, projectToDelete.id);
      setProjects((prev) => prev.filter((p) => p.id !== projectToDelete.id));
      setActionBanner({
        kind: "success",
        text: `Deleted project "${projectToDelete.name}" and scheduled preview cleanup.`,
      });
      setProjectToDelete(null);
    } catch (err) {
      setActionBanner({
        kind: "error",
        text: err instanceof ApiError ? err.detail : "Failed to delete project.",
      });
      setProjectToDelete(null);
    } finally {
      setConfirmBusy(false);
    }
  }

  async function handleAddMember(event: React.FormEvent) {
    event.preventDefault();
    if (!orgId) return;
    if (!memberUsername.trim()) {
      setMemberFieldErrors({ username: "Platform username is required" });
      setMemberFormError(null);
      setMemberFocusKey((k) => k + 1);
      return;
    }

    setAddingMember(true);
    setMemberFieldErrors({});
    setMemberFormError(null);
    try {
      const added = await api.addMember(orgId, {
        username: memberUsername.trim(),
        role: memberRole,
      });
      setOrg((prev) => (prev ? { ...prev, members: [...prev.members, added] } : prev));
      setMemberModalOpen(false);
      setActionBanner({ kind: "success", text: `Added @${added.username} as ${added.role}.` });
    } catch (err) {
      if (err instanceof ApiError) {
        setMemberFieldErrors(err.fieldErrors);
        setMemberFormError(Object.keys(err.fieldErrors).length > 0 ? null : err.detail);
      } else {
        setMemberFormError("Unable to add member.");
      }
      setMemberFocusKey((k) => k + 1);
    } finally {
      setAddingMember(false);
    }
  }

  async function handleToggleRole(member: MemberView) {
    if (!orgId) return;
    const nextRole: OrgRole = member.role === "ADMIN" ? "MEMBER" : "ADMIN";
    setUpdatingRoleId(member.userId);
    setActionBanner(null);
    try {
      const updated = await api.updateMemberRole(orgId, member.userId, nextRole);
      setOrg((prev) =>
        prev
          ? {
              ...prev,
              members: prev.members.map((m) => (m.userId === updated.userId ? updated : m)),
            }
          : prev
      );
      setActionBanner({ kind: "success", text: `Updated @${updated.username} to ${updated.role}.` });
    } catch (err) {
      setActionBanner({
        kind: "error",
        text: err instanceof ApiError ? err.detail : "Failed to update role.",
      });
    } finally {
      setUpdatingRoleId(null);
    }
  }

  async function handleRemoveMember() {
    if (!orgId || !memberToRemove) return;
    setConfirmBusy(true);
    setActionBanner(null);
    try {
      await api.removeMember(orgId, memberToRemove.userId);
      setOrg((prev) =>
        prev
          ? { ...prev, members: prev.members.filter((m) => m.userId !== memberToRemove.userId) }
          : prev
      );
      setActionBanner({ kind: "success", text: `Removed @${memberToRemove.username}.` });
      setMemberToRemove(null);
    } catch (err) {
      setActionBanner({
        kind: "error",
        text: err instanceof ApiError ? err.detail : "Failed to remove member.",
      });
      setMemberToRemove(null);
    } finally {
      setConfirmBusy(false);
    }
  }

  return (
    <AppShell
      breadcrumbs={[
        { label: "Organizations", to: "/home" },
        { label: org ? org.name : "Loading..." },
      ]}
      toolbarAction={
        isAdmin ? (
          <button
            type="button"
            className="btn btn-primary btn-sm"
            onClick={() => {
              setProjectName("");
              setRepoUrl("");
              setProjectFieldErrors({});
              setProjectFormError(null);
              setProjectModalOpen(true);
            }}
          >
            <Plus size={16} weight="regular" aria-hidden="true" />
            <span>New Project</span>
          </button>
        ) : undefined
      }
    >
      {loading ? (
        <p className="muted mono">Loading organization...</p>
      ) : pageError || !org ? (
        <div role="alert" className="inline-banner inline-banner-error">
          <span>{pageError ?? "Organization not found."}</span>
          <Link to="/home" className="btn btn-sm">
            Back to organizations
          </Link>
        </div>
      ) : (
        <>
          <div className="page-header">
            <div className="page-header-meta">
              <div style={{ display: "flex", alignItems: "center", gap: 12, flexWrap: "wrap" }}>
                <h1>{org.name}</h1>
                <span className={`badge ${isAdmin ? "badge-role-admin" : "badge-role-member"}`}>
                  {org.myRole}
                </span>
              </div>
              <span className="token muted">/{org.slug}</span>
            </div>
          </div>

          {actionBanner ? (
            <div
              role={actionBanner.kind === "error" ? "alert" : "status"}
              className={`inline-banner ${
                actionBanner.kind === "error" ? "inline-banner-error" : "inline-banner-success"
              }`}
            >
              <span>{actionBanner.text}</span>
              <button
                type="button"
                className="btn btn-ghost btn-sm"
                onClick={() => setActionBanner(null)}
              >
                Dismiss
              </button>
            </div>
          ) : null}

          <section aria-labelledby="projects-heading">
            <div className="section-header">
              <h2 id="projects-heading">Projects ({projects.length})</h2>
            </div>

            {projects.length === 0 ? (
              <div className="empty-state">
                <FolderSimple size={28} weight="regular" className="muted" aria-hidden="true" />
                <h3>No projects connected</h3>
                <p>
                  {isAdmin
                    ? "Add a GitHub repository URL to start deploying PR preview containers."
                    : "Ask an organization admin to connect a GitHub repository."}
                </p>
              </div>
            ) : (
              <div className="table-wrap">
                <table className="data-table">
                  <thead>
                    <tr>
                      <th scope="col">Project</th>
                      <th scope="col">Repository</th>
                      <th scope="col">Created</th>
                      <th scope="col" style={{ textAlign: "right" }}>
                        Actions
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    {projects.map((project) => (
                      <tr key={project.id}>
                        <td>
                          <Link
                            to={`/orgs/${org.id}/projects/${project.id}`}
                            style={{ fontWeight: 600 }}
                          >
                            {project.name}
                          </Link>
                        </td>
                        <td>
                          <span className="token muted" style={{ fontSize: "0.875rem" }}>
                            {project.repoUrl}
                          </span>
                        </td>
                        <td className="tabular muted" style={{ fontSize: "0.875rem", whiteSpace: "nowrap" }}>
                          {new Date(project.createdAt).toLocaleDateString()}
                        </td>
                        <td>
                          <div className="row-actions">
                            <Link
                              to={`/orgs/${org.id}/projects/${project.id}`}
                              className="btn btn-sm"
                            >
                              <span>Deployments</span>
                              <ArrowRight size={14} weight="regular" aria-hidden="true" />
                            </Link>
                            {isAdmin ? (
                              <button
                                type="button"
                                className="btn btn-sm btn-danger-outline btn-icon-sm"
                                aria-label={`Delete project ${project.name}`}
                                onClick={() => setProjectToDelete(project)}
                              >
                                <Trash size={16} weight="regular" aria-hidden="true" />
                              </button>
                            ) : null}
                          </div>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </section>

          <section aria-labelledby="members-heading">
            <div className="section-header">
              <h2 id="members-heading">Members ({org.members.length})</h2>
              {isAdmin ? (
                <button
                  type="button"
                  className="btn btn-sm"
                  onClick={() => {
                    setMemberUsername("");
                    setMemberRole("MEMBER");
                    setMemberFieldErrors({});
                    setMemberFormError(null);
                    setMemberModalOpen(true);
                  }}
                >
                  <UserPlus size={16} weight="regular" aria-hidden="true" />
                  <span>Add Member</span>
                </button>
              ) : null}
            </div>

            <div className="table-wrap">
              <table className="data-table">
                <thead>
                  <tr>
                    <th scope="col">Member</th>
                    <th scope="col">Role</th>
                    <th scope="col">Joined</th>
                    {isAdmin ? (
                      <th scope="col" style={{ textAlign: "right" }}>
                        Manage
                      </th>
                    ) : null}
                  </tr>
                </thead>
                <tbody>
                  {org.members.map((member) => (
                    <tr key={member.userId}>
                      <td>
                        <div className="user-chip">
                          {member.avatarUrl ? (
                            <img
                              src={member.avatarUrl}
                              alt={`${member.displayName} avatar`}
                              width={32}
                              height={32}
                              className="avatar"
                            />
                          ) : (
                            <span
                              className="avatar-fallback"
                              style={{ width: 32, height: 32 }}
                              aria-hidden="true"
                            >
                              {member.displayName.slice(0, 1).toUpperCase()}
                            </span>
                          )}
                          <div className="user-chip-text">
                            <span className="user-chip-name">{member.displayName}</span>
                            <span className="user-chip-handle">@{member.username}</span>
                          </div>
                        </div>
                      </td>
                      <td>
                        <span
                          className={`badge ${
                            member.role === "ADMIN" ? "badge-role-admin" : "badge-role-member"
                          }`}
                        >
                          {member.role}
                        </span>
                      </td>
                      <td className="tabular muted" style={{ fontSize: "0.875rem", whiteSpace: "nowrap" }}>
                        {new Date(member.joinedAt).toLocaleDateString()}
                      </td>
                      {isAdmin ? (
                        <td>
                          <div className="row-actions">
                            <button
                              type="button"
                              className="btn btn-sm"
                              disabled={updatingRoleId === member.userId}
                              onClick={() => handleToggleRole(member)}
                            >
                              {updatingRoleId === member.userId
                                ? "Updating..."
                                : member.role === "ADMIN"
                                  ? "Demote to Member"
                                  : "Promote to Admin"}
                            </button>
                            <button
                              type="button"
                              className="btn btn-sm btn-danger-outline"
                              onClick={() => setMemberToRemove(member)}
                            >
                              Remove
                            </button>
                          </div>
                        </td>
                      ) : null}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </section>
        </>
      )}

      <ModalDialog
        open={projectModalOpen}
        title="New Project"
        onClose={() => setProjectModalOpen(false)}
      >
        <FormErrorSummary
          formError={projectFormError}
          fieldErrors={projectFieldErrors}
          fieldLabels={{ name: "Project Name", repoUrl: "Repository URL" }}
          focusKey={projectFocusKey}
        />

        <form className="form-stack" onSubmit={handleCreateProject} noValidate>
          <div className="field">
            <label htmlFor="field-name">
              Project Name<span className="required-mark" aria-hidden="true">*</span>
            </label>
            <input
              id="field-name"
              type="text"
              required
              value={projectName}
              aria-invalid={Boolean(projectFieldErrors.name)}
              aria-describedby={projectFieldErrors.name ? "err-proj-name" : undefined}
              onChange={(e) => setProjectName(e.target.value)}
            />
            {projectFieldErrors.name ? (
              <span id="err-proj-name" className="field-error">
                {projectFieldErrors.name}
              </span>
            ) : null}
          </div>

          <div className="field">
            <label htmlFor="field-repoUrl">
              GitHub Repository URL<span className="required-mark" aria-hidden="true">*</span>
            </label>
            <input
              id="field-repoUrl"
              type="url"
              required
              className="mono"
              placeholder="https://github.com/owner/repo"
              value={repoUrl}
              aria-invalid={Boolean(projectFieldErrors.repoUrl)}
              aria-describedby={
                projectFieldErrors.repoUrl ? "hint-proj-repo err-proj-repo" : "hint-proj-repo"
              }
              onChange={(e) => setRepoUrl(e.target.value)}
            />
            <span id="hint-proj-repo" className="field-hint">
              Repository root must contain a Dockerfile listening on PORT (default 8080).
            </span>
            {projectFieldErrors.repoUrl ? (
              <span id="err-proj-repo" className="field-error">
                {projectFieldErrors.repoUrl}
              </span>
            ) : null}
          </div>

          <div className="dialog-actions">
            <button
              type="button"
              className="btn btn-sm"
              onClick={() => setProjectModalOpen(false)}
              disabled={creatingProject}
            >
              Cancel
            </button>
            <button type="submit" className="btn btn-primary btn-sm" disabled={creatingProject}>
              {creatingProject ? "Creating..." : "Create Project"}
            </button>
          </div>
        </form>
      </ModalDialog>

      <ModalDialog
        open={memberModalOpen}
        title="Add Organization Member"
        onClose={() => setMemberModalOpen(false)}
      >
        <FormErrorSummary
          formError={memberFormError}
          fieldErrors={memberFieldErrors}
          fieldLabels={{ username: "Username", role: "Role" }}
          focusKey={memberFocusKey}
        />

        <form className="form-stack" onSubmit={handleAddMember} noValidate>
          <div className="field">
            <label htmlFor="field-username">
              Platform Username<span className="required-mark" aria-hidden="true">*</span>
            </label>
            <input
              id="field-username"
              type="text"
              required
              className="mono"
              value={memberUsername}
              aria-invalid={Boolean(memberFieldErrors.username)}
              aria-describedby={
                memberFieldErrors.username ? "hint-member-u err-member-u" : "hint-member-u"
              }
              onChange={(e) => setMemberUsername(e.target.value)}
            />
            <span id="hint-member-u" className="field-hint">
              Teammate must have signed in with GitHub and completed onboarding first.
            </span>
            {memberFieldErrors.username ? (
              <span id="err-member-u" className="field-error">
                {memberFieldErrors.username}
              </span>
            ) : null}
          </div>

          <div className="field">
            <label htmlFor="field-role">Role</label>
            <select
              id="field-role"
              value={memberRole}
              onChange={(e) => setMemberRole(e.target.value as OrgRole)}
            >
              <option value="MEMBER">MEMBER (submits deployments for approval)</option>
              <option value="ADMIN">ADMIN (approves, deploys directly, manages org)</option>
            </select>
          </div>

          <div className="dialog-actions">
            <button
              type="button"
              className="btn btn-sm"
              onClick={() => setMemberModalOpen(false)}
              disabled={addingMember}
            >
              Cancel
            </button>
            <button type="submit" className="btn btn-primary btn-sm" disabled={addingMember}>
              {addingMember ? "Adding..." : "Add Member"}
            </button>
          </div>
        </form>
      </ModalDialog>

      <ConfirmDialog
        open={Boolean(projectToDelete)}
        title="Delete Project?"
        description={
          projectToDelete
            ? `Delete "${projectToDelete.name}" and tear down all active PR preview containers and Nginx routes? This cannot be undone.`
            : ""
        }
        confirmLabel="Delete Project"
        busy={confirmBusy}
        onConfirm={handleDeleteProject}
        onCancel={() => setProjectToDelete(null)}
      />

      <ConfirmDialog
        open={Boolean(memberToRemove)}
        title="Remove Member?"
        description={
          memberToRemove
            ? `Remove ${memberToRemove.displayName} (@${memberToRemove.username}) from this organization?`
            : ""
        }
        confirmLabel="Remove Member"
        busy={confirmBusy}
        onConfirm={handleRemoveMember}
        onCancel={() => setMemberToRemove(null)}
      />
    </AppShell>
  );
}
