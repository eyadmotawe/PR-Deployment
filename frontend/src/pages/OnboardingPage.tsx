import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { ArrowRight } from "@phosphor-icons/react";
import { ApiError, api } from "../api";
import { useAuth } from "../AuthContext";
import { FormErrorSummary } from "../components/FormErrorSummary";

const USERNAME_RE = /^[a-zA-Z0-9](?:[a-zA-Z0-9_-]*[a-zA-Z0-9])?$/;

export function OnboardingPage() {
  const { loading, me, refreshMe, logout } = useAuth();
  const navigate = useNavigate();

  const [username, setUsername] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [initialized, setInitialized] = useState(false);

  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [errorFocusKey, setErrorFocusKey] = useState(0);
  const [submitting, setSubmitting] = useState(false);

  useEffect(() => {
    if (loading) {
      return;
    }
    if (!me) {
      navigate("/", { replace: true });
      return;
    }
    if (me.onboarded) {
      navigate("/home", { replace: true });
      return;
    }
    if (!initialized) {
      setUsername(me.suggestedUsername ?? "");
      setDisplayName(me.suggestedDisplayName ?? me.suggestedUsername ?? "");
      setInitialized(true);
    }
  }, [loading, me, initialized, navigate]);

  function validateField(name: "username" | "displayName", value: string): string | null {
    const trimmed = value.trim();
    if (name === "username") {
      if (!trimmed) {
        return "Username is required";
      }
      if (trimmed.length < 2 || trimmed.length > 30 || !USERNAME_RE.test(trimmed)) {
        return "Must be 2-30 characters, start/end with a letter or digit, using only letters, digits, hyphens, or underscores";
      }
      return null;
    }
    if (!trimmed) {
      return "Display name is required";
    }
    if (trimmed.length > 100) {
      return "Display name must not exceed 100 characters";
    }
    return null;
  }

  function handleBlur(name: "username" | "displayName", value: string) {
    if (value.trim() === "") {
      return;
    }
    const err = validateField(name, value);
    setFieldErrors((prev) => {
      const next = { ...prev };
      if (err) {
        next[name] = err;
      } else {
        delete next[name];
      }
      return next;
    });
  }

  async function handleSubmit(event: React.FormEvent) {
    event.preventDefault();
    const nextErrors: Record<string, string> = {};
    const uErr = validateField("username", username);
    const dErr = validateField("displayName", displayName);
    if (uErr) nextErrors.username = uErr;
    if (dErr) nextErrors.displayName = dErr;

    if (Object.keys(nextErrors).length > 0) {
      setFieldErrors(nextErrors);
      setFormError(null);
      setErrorFocusKey((k) => k + 1);
      return;
    }

    setSubmitting(true);
    setFormError(null);
    setFieldErrors({});
    try {
      await api.completeOnboarding({
        username: username.trim(),
        displayName: displayName.trim(),
      });
      await refreshMe();
      navigate("/home", { replace: true });
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 401) {
          navigate("/", { replace: true });
          return;
        }
        setFieldErrors(err.fieldErrors);
        setFormError(Object.keys(err.fieldErrors).length > 0 ? null : err.detail);
      } else {
        setFormError("Unable to reach server. Please try again.");
      }
      setErrorFocusKey((k) => k + 1);
    } finally {
      setSubmitting(false);
    }
  }

  if (loading || !me) {
    return (
      <div className="centered-screen">
        <p className="muted mono">Checking session...</p>
      </div>
    );
  }

  return (
    <div className="centered-screen">
      <main className="onboarding-card">
        <div className="brand-mark">
          <span className="brand-dot" aria-hidden="true" />
          <span>PR Deploy</span>
        </div>

        <div className="onboarding-identity">
          {me.avatarUrl ? (
            <img
              src={me.avatarUrl}
              alt="GitHub profile avatar"
              width={56}
              height={56}
              className="avatar"
            />
          ) : (
            <span className="avatar-fallback" style={{ width: 56, height: 56 }} aria-hidden="true">
              GH
            </span>
          )}
          <div>
            <h1 style={{ fontSize: "1.375rem" }}>Complete your profile</h1>
            <p className="muted" style={{ fontSize: "0.9375rem" }}>
              Choose a unique platform handle for org memberships.
            </p>
          </div>
        </div>

        <FormErrorSummary
          formError={formError}
          fieldErrors={fieldErrors}
          fieldLabels={{ username: "Username", displayName: "Display Name" }}
          focusKey={errorFocusKey}
        />

        <form className="form-stack" onSubmit={handleSubmit} noValidate>
          <div className="field">
            <label htmlFor="field-username">
              Platform Username<span className="required-mark" aria-hidden="true">*</span>
            </label>
            <input
              id="field-username"
              name="username"
              type="text"
              autoComplete="username"
              required
              value={username}
              aria-invalid={Boolean(fieldErrors.username)}
              aria-describedby={fieldErrors.username ? "hint-username err-username" : "hint-username"}
              onChange={(e) => {
                const next = e.target.value;
                setUsername(next);
                if (fieldErrors.username && !validateField("username", next)) {
                  setFieldErrors((prev) => {
                    const copy = { ...prev };
                    delete copy.username;
                    return copy;
                  });
                }
              }}
              onBlur={() => handleBlur("username", username)}
            />
            <span id="hint-username" className="field-hint">
              2-30 characters: letters, digits, hyphens, or underscores. Independent of GitHub renames.
            </span>
            {fieldErrors.username ? (
              <span id="err-username" className="field-error">
                {fieldErrors.username}
              </span>
            ) : null}
          </div>

          <div className="field">
            <label htmlFor="field-displayName">
              Display Name<span className="required-mark" aria-hidden="true">*</span>
            </label>
            <input
              id="field-displayName"
              name="displayName"
              type="text"
              autoComplete="name"
              required
              value={displayName}
              aria-invalid={Boolean(fieldErrors.displayName)}
              aria-describedby={fieldErrors.displayName ? "err-displayName" : undefined}
              onChange={(e) => {
                const next = e.target.value;
                setDisplayName(next);
                if (fieldErrors.displayName && !validateField("displayName", next)) {
                  setFieldErrors((prev) => {
                    const copy = { ...prev };
                    delete copy.displayName;
                    return copy;
                  });
                }
              }}
              onBlur={() => handleBlur("displayName", displayName)}
            />
            {fieldErrors.displayName ? (
              <span id="err-displayName" className="field-error">
                {fieldErrors.displayName}
              </span>
            ) : null}
          </div>

          <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: 12 }}>
            <button
              type="button"
              className="btn btn-ghost btn-sm"
              onClick={async () => {
                await logout();
                navigate("/", { replace: true });
              }}
            >
              Sign out
            </button>
            <button type="submit" className="btn btn-primary" disabled={submitting}>
              <span>{submitting ? "Creating account..." : "Continue to workspace"}</span>
              <ArrowRight size={18} weight="regular" aria-hidden="true" />
            </button>
          </div>
        </form>
      </main>
    </div>
  );
}
