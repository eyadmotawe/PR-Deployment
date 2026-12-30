import { useEffect } from "react";
import { useNavigate } from "react-router-dom";
import { Cube, GitBranch, Globe, ShieldCheck } from "@phosphor-icons/react";
import { GITHUB_LOGIN_URL } from "../api";
import { useAuth } from "../AuthContext";

export function LandingPage() {
  const { loading, me } = useAuth();
  const navigate = useNavigate();

  useEffect(() => {
    if (loading || !me) {
      return;
    }
    navigate(me.onboarded ? "/home" : "/onboarding", { replace: true });
  }, [loading, me, navigate]);

  return (
    <div className="landing-page">
      <a className="skip-link" href="#landing-main">
        Skip to main content
      </a>

      <main id="landing-main" className="landing-main">
        <div className="brand-mark">
          <span className="brand-dot" aria-hidden="true" />
          <span>PR Deploy</span>
        </div>

        <section className="landing-hero" aria-labelledby="landing-title">
          <h1 id="landing-title">Approval-gated PR preview environments, built on Docker.</h1>
          <p className="landing-lead">
            Connect GitHub repositories inside multi-tenant organizations, review incoming pull
            request deployments before code executes, and inspect live previews on isolated
            subdomains.
          </p>
        </section>

        <ul className="landing-bullets" aria-label="Platform capabilities">
          <li>
            <ShieldCheck size={22} weight="regular" className="landing-bullet-icon" aria-hidden="true" />
            <div>
              <strong>Org RBAC &amp; Approval Gate</strong>
              <p className="muted">
                Members and external PRs queue in <code>PENDING_APPROVAL</code> until an org{" "}
                <code>ADMIN</code> explicitly approves execution.
              </p>
            </div>
          </li>
          <li>
            <Cube size={22} weight="regular" className="landing-bullet-icon" aria-hidden="true" />
            <div>
              <strong>Isolated Container Builds</strong>
              <p className="muted">
                Bounded background workers build each commit with strict CPU, memory, PID, and
                Linux capability limits and stream captured build logs.
              </p>
            </div>
          </li>
          <li>
            <Globe size={22} weight="regular" className="landing-bullet-icon" aria-hidden="true" />
            <div>
              <strong>Automatic Subdomain Routing &amp; Teardown</strong>
              <p className="muted">
                Ready previews route to deterministic <code>pr-&lt;num&gt;-&lt;id&gt;.localhost</code>{" "}
                URLs via Nginx and tear down automatically when PRs close.
              </p>
            </div>
          </li>
        </ul>

        <div className="landing-cta-wrap">
          <a href={GITHUB_LOGIN_URL} className="btn btn-primary landing-cta">
            <GitBranch size={20} weight="regular" aria-hidden="true" />
            <span>Continue with GitHub</span>
          </a>
          <p className="field-hint">
            Signs in with GitHub OAuth2 using an HttpOnly session cookie.
          </p>
        </div>
      </main>

      <footer className="landing-footer">
        <span className="mono">PR Deploy · v1.5</span>
        <span>Spring Boot 4 · PostgreSQL · Docker · Nginx</span>
      </footer>
    </div>
  );
}
