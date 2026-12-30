import { useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { ArrowRight, Buildings, Plus } from "@phosphor-icons/react";
import { ApiError, api } from "../api";
import { useAuth } from "../AuthContext";
import { AppShell } from "../components/AppShell";
import { FormErrorSummary } from "../components/FormErrorSummary";
import { ModalDialog } from "../components/ModalDialog";

const SLUG_RE = /^[a-z0-9]+(?:-[a-z0-9]+)*$/;

function slugify(input: string): string {
  return input
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "");
}

export function HomePage() {
  const { orgs, refreshOrgs } = useAuth();
  const navigate = useNavigate();

  const [createOpen, setCreateOpen] = useState(false);
  const [name, setName] = useState("");
  const [slug, setSlug] = useState("");
  const [slugEdited, setSlugEdited] = useState(false);
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [errorFocusKey, setErrorFocusKey] = useState(0);
  const [submitting, setSubmitting] = useState(false);

  function openModal() {
    setName("");
    setSlug("");
    setSlugEdited(false);
    setFieldErrors({});
    setFormError(null);
    setCreateOpen(true);
  }

  async function handleCreateOrg(event: React.FormEvent) {
    event.preventDefault();
    const cleanName = name.trim();
    const cleanSlug = slug.trim().toLowerCase();
    const errs: Record<string, string> = {};

    if (!cleanName) {
      errs.name = "Organization name is required";
    }
    if (!cleanSlug) {
      errs.slug = "Slug is required";
    } else if (cleanSlug.length < 2 || cleanSlug.length > 50 || !SLUG_RE.test(cleanSlug)) {
      errs.slug = "Must be 2-50 chars, lowercase letters/digits with single hyphens";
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
      const created = await api.createOrg({ name: cleanName, slug: cleanSlug });
      await refreshOrgs();
      setCreateOpen(false);
      navigate(`/orgs/${created.id}`);
    } catch (err) {
      if (err instanceof ApiError) {
        setFieldErrors(err.fieldErrors);
        setFormError(Object.keys(err.fieldErrors).length > 0 ? null : err.detail);
      } else {
        setFormError("Unable to create organization. Please try again.");
      }
      setErrorFocusKey((k) => k + 1);
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <AppShell
      breadcrumbs={[{ label: "Organizations" }]}
      toolbarAction={
        <button type="button" className="btn btn-primary btn-sm" onClick={openModal}>
          <Plus size={16} weight="regular" aria-hidden="true" />
          <span>New Organization</span>
        </button>
      }
    >
      <div className="page-header">
        <div className="page-header-meta">
          <h1>Organizations</h1>
          <p className="muted">
            Select an organization to manage members, connected GitHub repositories, and PR previews.
          </p>
        </div>
      </div>

      {orgs.length === 0 ? (
        <section className="empty-state" aria-label="No organizations">
          <Buildings size={32} weight="regular" className="muted" aria-hidden="true" />
          <h2>No organizations yet</h2>
          <p>
            Create an organization to add teammates, connect GitHub repositories, and approve PR
            preview builds.
          </p>
          <button type="button" className="btn btn-primary" onClick={openModal}>
            <Plus size={18} weight="regular" aria-hidden="true" />
            <span>Create your first organization</span>
          </button>
        </section>
      ) : (
        <section className="org-grid" aria-label="Your organizations">
          {orgs.map((org) => (
            <Link key={org.id} to={`/orgs/${org.id}`} className="card card-interactive">
              <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: 8 }}>
                <h2 style={{ fontSize: "1.0625rem" }}>{org.name}</h2>
                <ArrowRight size={16} weight="regular" className="muted" aria-hidden="true" />
              </div>
              <span className="token muted" style={{ fontSize: "0.875rem" }}>
                /{org.slug}
              </span>
              <span className="tabular muted" style={{ fontSize: "0.75rem", marginTop: "auto" }}>
                Created {new Date(org.createdAt).toLocaleDateString()}
              </span>
            </Link>
          ))}
        </section>
      )}

      <ModalDialog open={createOpen} title="New Organization" onClose={() => setCreateOpen(false)}>
        <FormErrorSummary
          formError={formError}
          fieldErrors={fieldErrors}
          fieldLabels={{ name: "Name", slug: "Slug" }}
          focusKey={errorFocusKey}
        />

        <form className="form-stack" onSubmit={handleCreateOrg} noValidate>
          <div className="field">
            <label htmlFor="field-name">
              Organization Name<span className="required-mark" aria-hidden="true">*</span>
            </label>
            <input
              id="field-name"
              type="text"
              required
              value={name}
              aria-invalid={Boolean(fieldErrors.name)}
              aria-describedby={fieldErrors.name ? "err-org-name" : undefined}
              onChange={(e) => {
                const next = e.target.value;
                setName(next);
                if (!slugEdited) {
                  setSlug(slugify(next));
                }
              }}
            />
            {fieldErrors.name ? (
              <span id="err-org-name" className="field-error">
                {fieldErrors.name}
              </span>
            ) : null}
          </div>

          <div className="field">
            <label htmlFor="field-slug">
              Slug<span className="required-mark" aria-hidden="true">*</span>
            </label>
            <input
              id="field-slug"
              type="text"
              required
              className="mono"
              value={slug}
              aria-invalid={Boolean(fieldErrors.slug)}
              aria-describedby={fieldErrors.slug ? "hint-org-slug err-org-slug" : "hint-org-slug"}
              onChange={(e) => {
                setSlugEdited(true);
                setSlug(e.target.value);
              }}
            />
            <span id="hint-org-slug" className="field-hint">
              Lowercase letters, digits, and single hyphens (e.g. acme-platform).
            </span>
            {fieldErrors.slug ? (
              <span id="err-org-slug" className="field-error">
                {fieldErrors.slug}
              </span>
            ) : null}
          </div>

          <div className="dialog-actions">
            <button
              type="button"
              className="btn btn-sm"
              onClick={() => setCreateOpen(false)}
              disabled={submitting}
            >
              Cancel
            </button>
            <button type="submit" className="btn btn-primary btn-sm" disabled={submitting}>
              {submitting ? "Creating..." : "Create Organization"}
            </button>
          </div>
        </form>
      </ModalDialog>
    </AppShell>
  );
}
