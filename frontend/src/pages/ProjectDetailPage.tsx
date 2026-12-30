import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import {
  ArrowSquareOut,
  Check,
  Copy,
  Prohibit,
  RocketLaunch,
  TerminalWindow,
  Trash,
  X,
} from "@phosphor-icons/react";
import { ApiError, api } from "../api";
import { AppShell } from "../components/AppShell";
import { ConfirmDialog } from "../components/ConfirmDialog";
import { FormErrorSummary } from "../components/FormErrorSummary";
import { ModalDialog } from "../components/ModalDialog";
import { StatusBadge, statusLabel } from "../components/StatusBadge";
import type { Deployment, DeploymentStatus, OrganizationDetail, Project } from "../types";

type FilterKey = "ALL" | "PENDING_APPROVAL" | "ACTIVE" | "READY" | "FAILED" | "ARCHIVED";

const COMMIT_SHA_RE = /^[0-9a-fA-F]{7,40}$/;

function matchesFilter(status: DeploymentStatus, filter: FilterKey): boolean {
  switch (filter) {
    case "ALL":
      return true;
    case "PENDING_APPROVAL":
      return status === "PENDING_APPROVAL";
    case "ACTIVE":
      return status === "QUEUED" || status === "BUILDING";
    case "READY":
      return status === "READY";
    case "FAILED":
      return status === "FAILED";
    case "ARCHIVED":
      return status === "REJECTED" || status === "DESTROYED";
  }
}

export function ProjectDetailPage() {
  const { orgId, projectId } = useParams<{ orgId: string; projectId: string }>();
  const navigate = useNavigate();

  const [org, setOrg] = useState<OrganizationDetail | null>(null);
  const [project, setProject] = useState<Project | null>(null);
  const [deployments, setDeployments] = useState<Deployment[]>([]);
  const [loading, setLoading] = useState(true);
  const [pageError, setPageError] = useState<string | null>(null);

  const [filter, setFilter] = useState<FilterKey>("ALL");
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [liveAnnouncement, setLiveAnnouncement] = useState("");
  const [actionBanner, setActionBanner] = useState<{ kind: "error" | "success"; text: string } | null>(null);
  const [copiedId, setCopiedId] = useState<string | null>(null);

  // Trigger deployment modal
  const [deployOpen, setDeployOpen] = useState(false);
  const [prNumber, setPrNumber] = useState("");
  const [commitSha, setCommitSha] = useState("");
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [errorFocusKey, setErrorFocusKey] = useState(0);
  const [submitting, setSubmitting] = useState(false);

  // Action states
  const [approvingId, setApprovingId] = useState<string | null>(null);
  const [rejectTarget, setRejectTarget] = useState<Deployment | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<Deployment | null>(null);
  const [confirmBusy, setConfirmBusy] = useState(false);

  const prevStatusesRef = useRef<Map<string, DeploymentStatus>>(new Map());

  const applyDeployments = useCallback((next: Deployment[]) => {
    const prevMap = prevStatusesRef.current;
    if (prevMap.size > 0) {
      for (const dep of next) {
        const old = prevMap.get(dep.id);
        if (old && old !== dep.status) {
          setLiveAnnouncement(`PR #${dep.prNumber} deployment is now ${statusLabel(dep.status)}.`);
          break;
        }
      }
    }
    const nextMap = new Map<string, DeploymentStatus>();
    for (const dep of next) {
      nextMap.set(dep.id, dep.status);
    }
    prevStatusesRef.current = nextMap;
    setDeployments(next);
  }, []);

  const loadInitial = useCallback(async () => {
    if (!orgId || !projectId) {
      return;
    }
    setLoading(true);
    setPageError(null);
    try {
      const [orgDetail, projectList, depList] = await Promise.all([
        api.getOrg(orgId),
        api.listProjects(orgId),
        api.listDeployments(projectId),
      ]);
      const found = projectList.find((p) => p.id === projectId) ?? null;
      if (!found) {
        setPageError("Project not found in this organization.");
        return;
      }
      setOrg(orgDetail);
      setProject(found);
      applyDeployments(depList);
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 401) {
          navigate("/", { replace: true });
          return;
        }
        setPageError(err.detail);
      } else {
        setPageError("Failed to load project deployments.");
      }
    } finally {
      setLoading(false);
    }
  }, [orgId, projectId, navigate, applyDeployments]);

  useEffect(() => {
    loadInitial();
  }, [loadInitial]);

  const hasInFlight = useMemo(
    () => deployments.some((d) => d.status === "QUEUED" || d.status === "BUILDING"),
    [deployments]
  );

  // Poll every 3 seconds ONLY while at least one deployment is QUEUED or BUILDING.
  useEffect(() => {
    if (!projectId || !hasInFlight) {
      return;
    }
    const id = window.setInterval(async () => {
      if (document.visibilityState !== "visible") {
        return;
      }
      try {
        const refreshed = await api.listDeployments(projectId);
        applyDeployments(refreshed);
      } catch {
        // Ignore transient poll errors; next tick retries.
      }
    }, 3000);
    return () => window.clearInterval(id);
  }, [projectId, hasInFlight, applyDeployments]);

  const memberMap = useMemo(() => {
    const map = new Map<string, string>();
    for (const m of org?.members ?? []) {
      map.set(m.userId, `@${m.username}`);
    }
    return map;
  }, [org]);

  const isAdmin = org?.myRole === "ADMIN";
  const selected = useMemo(
    () => deployments.find((d) => d.id === selectedId) ?? null,
    [deployments, selectedId]
  );

  const filtered = useMemo(
    () => deployments.filter((d) => matchesFilter(d.status, filter)),
    [deployments, filter]
  );

  const counts = useMemo(() => {
    let pending = 0;
    let active = 0;
    let ready = 0;
    let failed = 0;
    for (const d of deployments) {
      if (d.status === "PENDING_APPROVAL") pending++;
      else if (d.status === "QUEUED" || d.status === "BUILDING") active++;
      else if (d.status === "READY") ready++;
      else if (d.status === "FAILED") failed++;
    }
    return { pending, active, ready, failed };
  }, [deployments]);

  function resolveActor(userId: string | null, fallback: string): string {
    if (!userId) {
      return fallback;
    }
    return memberMap.get(userId) ?? userId.slice(0, 8);
  }

  async function handleTriggerDeploy(event: React.FormEvent) {
    event.preventDefault();
    if (!projectId) return;

    const errs: Record<string, string> = {};
    const parsedPr = Number.parseInt(prNumber.trim(), 10);
    const cleanSha = commitSha.trim();

    if (!prNumber.trim() || !Number.isInteger(parsedPr) || parsedPr <= 0) {
      errs.prNumber = "PR number must be a positive integer";
    }
    if (!cleanSha || !COMMIT_SHA_RE.test(cleanSha)) {
      errs.commitSha = "Must be a 7-40 character hexadecimal Git SHA";
    }

    if (Object.keys(errs).length > 0) {
      setFieldErrors(errs);
      setFormError(null);
      setErrorFocusKey((k) => k + 1);
      return;
    }

    setSubmitting(true);
    setFieldErrors({});
    setFormError(null);
    try {
      const created = await api.createDeployment(projectId, {
        prNumber: parsedPr,
        commitSha: cleanSha,
      });
      applyDeployments([created, ...deployments]);
      setSelectedId(created.id);
      setDeployOpen(false);
      setActionBanner({
        kind: "success",
        text:
          created.status === "QUEUED"
            ? `PR #${created.prNumber} queued for build.`
            : `PR #${created.prNumber} submitted for admin approval.`,
      });
    } catch (err) {
      if (err instanceof ApiError) {
        setFieldErrors(err.fieldErrors);
        setFormError(Object.keys(err.fieldErrors).length > 0 ? null : err.detail);
      } else {
        setFormError("Unable to submit deployment.");
      }
      setErrorFocusKey((k) => k + 1);
    } finally {
      setSubmitting(false);
    }
  }

  async function handleApprove(dep: Deployment) {
    setApprovingId(dep.id);
    setActionBanner(null);
    try {
      const updated = await api.approveDeployment(dep.id);
      applyDeployments(deployments.map((d) => (d.id === updated.id ? updated : d)));
      setSelectedId(updated.id);
      setActionBanner({ kind: "success", text: `Approved PR #${updated.prNumber}; build queued.` });
    } catch (err) {
      setActionBanner({
        kind: "error",
        text: err instanceof ApiError ? err.detail : "Failed to approve deployment.",
      });
    } finally {
      setApprovingId(null);
    }
  }

  async function handleReject() {
    if (!rejectTarget) return;
    setConfirmBusy(true);
    setActionBanner(null);
    try {
      const updated = await api.rejectDeployment(rejectTarget.id);
      applyDeployments(deployments.map((d) => (d.id === updated.id ? updated : d)));
      setActionBanner({ kind: "success", text: `Rejected PR #${updated.prNumber}.` });
      setRejectTarget(null);
    } catch (err) {
      setActionBanner({
        kind: "error",
        text: err instanceof ApiError ? err.detail : "Failed to reject deployment.",
      });
      setRejectTarget(null);
    } finally {
      setConfirmBusy(false);
    }
  }

  async function handleDelete() {
    if (!deleteTarget) return;
    setConfirmBusy(true);
    setActionBanner(null);
    try {
      await api.deleteDeployment(deleteTarget.id);
      applyDeployments(deployments.filter((d) => d.id !== deleteTarget.id));
      if (selectedId === deleteTarget.id) {
        setSelectedId(null);
      }
      setActionBanner({ kind: "success", text: `Deleted deployment for PR #${deleteTarget.prNumber}.` });
      setDeleteTarget(null);
    } catch (err) {
      setActionBanner({
        kind: "error",
        text: err instanceof ApiError ? err.detail : "Failed to delete deployment.",
      });
      setDeleteTarget(null);
    } finally {
      setConfirmBusy(false);
    }
  }

  async function copySha(dep: Deployment) {
    try {
      await navigator.clipboard.writeText(dep.commitSha);
      setCopiedId(dep.id);
      window.setTimeout(() => setCopiedId((cur) => (cur === dep.id ? null : cur)), 1500);
    } catch {
      // Ignore clipboard failures in restricted contexts.
    }
  }

  return (
    <AppShell
      breadcrumbs={[
        { label: "Organizations", to: "/home" },
        { label: org ? org.name : "Org", to: org ? `/orgs/${org.id}` : undefined },
        { label: project ? project.name : "Project" },
      ]}
      toolbarAction={
        project ? (
          <button
            type="button"
            className="btn btn-primary btn-sm"
            onClick={() => {
              setPrNumber("");
              setCommitSha("");
              setFieldErrors({});
              setFormError(null);
              setDeployOpen(true);
            }}
          >
            <RocketLaunch size={16} weight="regular" aria-hidden="true" />
            <span>Deploy PR</span>
          </button>
        ) : undefined
      }
    >
      {/* Single atomic live region for deployment status changes */}
      <span role="status" aria-atomic="true" className="sr-only">
        {liveAnnouncement}
      </span>

      {loading ? (
        <p className="muted mono">Loading deployments...</p>
      ) : pageError || !project || !org ? (
        <div role="alert" className="inline-banner inline-banner-error">
          <span>{pageError ?? "Project not found."}</span>
          <Link to={orgId ? `/orgs/${orgId}` : "/home"} className="btn btn-sm">
            Back
          </Link>
        </div>
      ) : (
        <>
          <div className="page-header">
            <div className="page-header-meta">
              <div style={{ display: "flex", alignItems: "center", gap: 12, flexWrap: "wrap" }}>
                <h1>{project.name}</h1>
                <span className={`badge ${isAdmin ? "badge-role-admin" : "badge-role-member"}`}>
                  {org.myRole}
                </span>
                {hasInFlight ? (
                  <span className="muted mono" style={{ fontSize: "0.75rem" }}>
                    Auto-refreshing every 3s
                  </span>
                ) : null}
              </div>
              <span className="token muted" style={{ fontSize: "0.875rem" }}>
                {project.repoUrl}
              </span>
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

          <section className="kpi-strip" aria-label="Deployment summary">
            <div className="kpi-card">
              <span className="kpi-label">Pending Approval</span>
              <span className="kpi-value">{counts.pending}</span>
            </div>
            <div className="kpi-card">
              <span className="kpi-label">Queued / Building</span>
              <span className="kpi-value">{counts.active}</span>
            </div>
            <div className="kpi-card">
              <span className="kpi-label">Ready Previews</span>
              <span className="kpi-value" style={{ color: "var(--status-ready-fg)" }}>
                {counts.ready}
              </span>
            </div>
            <div className="kpi-card">
              <span className="kpi-label">Failed</span>
              <span className="kpi-value" style={{ color: counts.failed > 0 ? "var(--status-failed-fg)" : undefined }}>
                {counts.failed}
              </span>
            </div>
          </section>

          <div className="filter-bar" role="group" aria-label="Filter deployments by status">
            {(
              [
                ["ALL", `All (${deployments.length})`],
                ["PENDING_APPROVAL", `Pending (${counts.pending})`],
                ["ACTIVE", `Active (${counts.active})`],
                ["READY", `Ready (${counts.ready})`],
                ["FAILED", `Failed (${counts.failed})`],
                ["ARCHIVED", "Archived"],
              ] as [FilterKey, string][]
            ).map(([key, label]) => (
              <button
                key={key}
                type="button"
                className="filter-chip"
                aria-pressed={filter === key}
                onClick={() => setFilter(key)}
              >
                {label}
              </button>
            ))}
          </div>

          <div className={`workspace-grid ${selected ? "has-detail" : ""}`}>
            <section aria-label="Deployments list" style={{ minInlineSize: 0 }}>
              {filtered.length === 0 ? (
                <div className="empty-state">
                  <RocketLaunch size={28} weight="regular" className="muted" aria-hidden="true" />
                  <h2>No matching deployments</h2>
                  <p>
                    {deployments.length === 0
                      ? "Submit a pull request deployment manually or connect a GitHub webhook to POST /api/webhooks/github."
                      : "No deployments match the selected status filter."}
                  </p>
                </div>
              ) : (
                <div className="table-wrap">
                  <table className="data-table">
                    <thead>
                      <tr>
                        <th scope="col">PR / Commit</th>
                        <th scope="col">Status</th>
                        <th scope="col">Preview</th>
                        <th scope="col">Requested By</th>
                        <th scope="col" style={{ textAlign: "right" }}>
                          Actions
                        </th>
                      </tr>
                    </thead>
                    <tbody>
                      {filtered.map((dep) => (
                        <tr
                          key={dep.id}
                          className={selectedId === dep.id ? "row-selected" : undefined}
                        >
                          <td>
                            <div style={{ display: "flex", flexDirection: "column", gap: 4 }}>
                              <strong className="tabular">PR #{dep.prNumber}</strong>
                              <span
                                style={{
                                  display: "inline-flex",
                                  alignItems: "center",
                                  gap: 6,
                                  fontSize: "0.8125rem",
                                }}
                                className="mono muted"
                              >
                                {dep.commitSha.slice(0, 7)}
                                <button
                                  type="button"
                                  className="btn btn-ghost btn-icon-sm"
                                  style={{ minWidth: 28, minHeight: 28 }}
                                  aria-label={`Copy full commit SHA for PR #${dep.prNumber}`}
                                  onClick={() => copySha(dep)}
                                >
                                  {copiedId === dep.id ? (
                                    <Check size={14} weight="regular" aria-hidden="true" />
                                  ) : (
                                    <Copy size={14} weight="regular" aria-hidden="true" />
                                  )}
                                </button>
                              </span>
                            </div>
                          </td>
                          <td>
                            <StatusBadge status={dep.status} />
                          </td>
                          <td style={{ maxWidth: 240 }}>
                            {dep.status === "READY" && dep.previewUrl ? (
                              <a
                                href={dep.previewUrl}
                                target="_blank"
                                rel="noreferrer"
                                className="token"
                                style={{
                                  display: "inline-flex",
                                  alignItems: "center",
                                  gap: 4,
                                  fontSize: "0.8125rem",
                                }}
                              >
                                <span>{dep.previewUrl}</span>
                                <ArrowSquareOut size={14} weight="regular" aria-hidden="true" />
                              </a>
                            ) : (
                              <span className="muted" style={{ fontSize: "0.8125rem" }}>
                                —
                              </span>
                            )}
                          </td>
                          <td className="mono muted" style={{ fontSize: "0.8125rem", whiteSpace: "nowrap" }}>
                            {resolveActor(dep.requestedBy, "GitHub Webhook")}
                          </td>
                          <td>
                            <div className="row-actions">
                              {isAdmin && dep.status === "PENDING_APPROVAL" ? (
                                <>
                                  <button
                                    type="button"
                                    className="btn btn-primary btn-sm"
                                    disabled={approvingId === dep.id}
                                    onClick={() => handleApprove(dep)}
                                  >
                                    {approvingId === dep.id ? "Approving..." : "Approve"}
                                  </button>
                                  <button
                                    type="button"
                                    className="btn btn-sm btn-danger-outline"
                                    onClick={() => setRejectTarget(dep)}
                                  >
                                    <Prohibit size={14} weight="regular" aria-hidden="true" />
                                    <span>Reject</span>
                                  </button>
                                </>
                              ) : null}
                              <button
                                type="button"
                                className="btn btn-sm"
                                aria-expanded={selectedId === dep.id}
                                onClick={() =>
                                  setSelectedId((cur) => (cur === dep.id ? null : dep.id))
                                }
                              >
                                <TerminalWindow size={15} weight="regular" aria-hidden="true" />
                                <span>Logs</span>
                              </button>
                              {isAdmin ? (
                                <button
                                  type="button"
                                  className="btn btn-sm btn-danger-outline btn-icon-sm"
                                  aria-label={`Delete deployment for PR #${dep.prNumber}`}
                                  onClick={() => setDeleteTarget(dep)}
                                >
                                  <Trash size={15} weight="regular" aria-hidden="true" />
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

            {selected ? (
              <aside className="detail-panel" aria-label="Deployment details and build logs">
                <div className="dialog-header">
                  <div style={{ display: "flex", alignItems: "center", gap: 10, flexWrap: "wrap" }}>
                    <h2 className="tabular">PR #{selected.prNumber}</h2>
                    <StatusBadge status={selected.status} />
                  </div>
                  <button
                    type="button"
                    className="btn btn-ghost btn-icon-sm"
                    aria-label="Close detail panel"
                    onClick={() => setSelectedId(null)}
                  >
                    <X size={18} weight="regular" aria-hidden="true" />
                  </button>
                </div>

                <div className="detail-meta">
                  <div className="detail-meta-item">
                    <span className="detail-meta-label">Commit SHA</span>
                    <span className="token" style={{ fontSize: "0.8125rem" }}>
                      {selected.commitSha}
                    </span>
                  </div>
                  <div className="detail-meta-item">
                    <span className="detail-meta-label">Requested By</span>
                    <span className="mono" style={{ fontSize: "0.8125rem" }}>
                      {resolveActor(selected.requestedBy, "GitHub Webhook")}
                    </span>
                  </div>
                  <div className="detail-meta-item">
                    <span className="detail-meta-label">Approved By</span>
                    <span className="mono" style={{ fontSize: "0.8125rem" }}>
                      {resolveActor(selected.approvedBy, "—")}
                    </span>
                  </div>
                  <div className="detail-meta-item">
                    <span className="detail-meta-label">Created</span>
                    <span className="tabular" style={{ fontSize: "0.8125rem" }}>
                      {new Date(selected.createdAt).toLocaleString()}
                    </span>
                  </div>
                </div>

                {selected.status === "READY" && selected.previewUrl ? (
                  <a
                    href={selected.previewUrl}
                    target="_blank"
                    rel="noreferrer"
                    className="btn btn-primary btn-sm"
                    style={{ alignSelf: "flex-start" }}
                  >
                    <span>Open Preview</span>
                    <ArrowSquareOut size={16} weight="regular" aria-hidden="true" />
                  </a>
                ) : null}

                <div>
                  <span className="detail-meta-label" style={{ display: "block", marginBottom: 6 }}>
                    Build Logs
                  </span>
                  <pre className="log-terminal">
                    {selected.buildLogs
                      ? selected.buildLogs
                      : selected.status === "PENDING_APPROVAL"
                        ? "Waiting for an organization ADMIN to approve this deployment."
                        : selected.status === "QUEUED" || selected.status === "BUILDING"
                          ? "Build in progress... polling for captured Docker output."
                          : "No build logs recorded."}
                  </pre>
                </div>
              </aside>
            ) : null}
          </div>
        </>
      )}

      <ModalDialog
        open={deployOpen}
        title="Trigger PR Deployment"
        onClose={() => setDeployOpen(false)}
      >
        <FormErrorSummary
          formError={formError}
          fieldErrors={fieldErrors}
          fieldLabels={{ prNumber: "PR Number", commitSha: "Commit SHA" }}
          focusKey={errorFocusKey}
        />

        <form className="form-stack" onSubmit={handleTriggerDeploy} noValidate>
          <div className="field">
            <label htmlFor="field-prNumber">
              Pull Request Number<span className="required-mark" aria-hidden="true">*</span>
            </label>
            <input
              id="field-prNumber"
              type="number"
              min={1}
              inputMode="numeric"
              required
              className="tabular"
              value={prNumber}
              aria-invalid={Boolean(fieldErrors.prNumber)}
              aria-describedby={fieldErrors.prNumber ? "err-pr-num" : undefined}
              onChange={(e) => setPrNumber(e.target.value)}
            />
            {fieldErrors.prNumber ? (
              <span id="err-pr-num" className="field-error">
                {fieldErrors.prNumber}
              </span>
            ) : null}
          </div>

          <div className="field">
            <label htmlFor="field-commitSha">
              Commit SHA<span className="required-mark" aria-hidden="true">*</span>
            </label>
            <input
              id="field-commitSha"
              type="text"
              required
              className="mono"
              placeholder="e.g. a1b2c3d"
              value={commitSha}
              aria-invalid={Boolean(fieldErrors.commitSha)}
              aria-describedby={
                fieldErrors.commitSha ? "hint-sha err-sha" : "hint-sha"
              }
              onChange={(e) => setCommitSha(e.target.value)}
            />
            <span id="hint-sha" className="field-hint">
              7-40 character hexadecimal Git commit SHA.{" "}
              {isAdmin
                ? "As ADMIN, this will queue immediately."
                : "As MEMBER, an ADMIN must approve before it builds."}
            </span>
            {fieldErrors.commitSha ? (
              <span id="err-sha" className="field-error">
                {fieldErrors.commitSha}
              </span>
            ) : null}
          </div>

          <div className="dialog-actions">
            <button
              type="button"
              className="btn btn-sm"
              onClick={() => setDeployOpen(false)}
              disabled={submitting}
            >
              Cancel
            </button>
            <button type="submit" className="btn btn-primary btn-sm" disabled={submitting}>
              {submitting ? "Submitting..." : isAdmin ? "Queue Build" : "Request Approval"}
            </button>
          </div>
        </form>
      </ModalDialog>

      <ConfirmDialog
        open={Boolean(rejectTarget)}
        title="Reject Deployment?"
        description={
          rejectTarget
            ? `Reject PR #${rejectTarget.prNumber} (${rejectTarget.commitSha.slice(0, 7)})? Rejected deployments cannot be approved later.`
            : ""
        }
        confirmLabel="Reject Deployment"
        busy={confirmBusy}
        onConfirm={handleReject}
        onCancel={() => setRejectTarget(null)}
      />

      <ConfirmDialog
        open={Boolean(deleteTarget)}
        title="Delete Deployment?"
        description={
          deleteTarget
            ? `Delete deployment record for PR #${deleteTarget.prNumber} and tear down its container and Nginx route if active?`
            : ""
        }
        confirmLabel="Delete Deployment"
        busy={confirmBusy}
        onConfirm={handleDelete}
        onCancel={() => setDeleteTarget(null)}
      />
    </AppShell>
  );
}
