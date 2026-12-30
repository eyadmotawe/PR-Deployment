import { useEffect, useRef, useState } from "react";
import { Link, useLocation, useNavigate } from "react-router-dom";
import { Buildings, House, List, SignOut, X } from "@phosphor-icons/react";
import { useAuth } from "../AuthContext";

export interface BreadcrumbItem {
  label: string;
  to?: string;
}

interface AppShellProps {
  breadcrumbs: BreadcrumbItem[];
  toolbarAction?: React.ReactNode;
  children: React.ReactNode;
}

export function AppShell({ breadcrumbs, toolbarAction, children }: AppShellProps) {
  const { me, orgs, logout } = useAuth();
  const location = useLocation();
  const navigate = useNavigate();
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [loggingOut, setLoggingOut] = useState(false);
  const mainRef = useRef<HTMLElement>(null);
  const prevPathRef = useRef(location.pathname);

  useEffect(() => {
    setDrawerOpen(false);
    if (prevPathRef.current !== location.pathname) {
      prevPathRef.current = location.pathname;
      mainRef.current?.focus();
    }
  }, [location.pathname]);

  const user = me?.user;

  async function handleLogout() {
    setLoggingOut(true);
    try {
      await logout();
      navigate("/", { replace: true });
    } finally {
      setLoggingOut(false);
    }
  }

  return (
    <div className="app-shell">
      <a className="skip-link" href="#main-content">
        Skip to main content
      </a>

      {drawerOpen ? (
        <div
          className="drawer-backdrop"
          aria-hidden="true"
          onClick={() => setDrawerOpen(false)}
        />
      ) : null}

      <aside className={`sidebar ${drawerOpen ? "open" : ""}`} aria-label="Workspace navigation">
        <div className="sidebar-top">
          <div className="sidebar-header">
            <Link to="/home" className="brand-mark">
              <span className="brand-dot" aria-hidden="true" />
              <span>PR Deploy</span>
            </Link>
            <button
              type="button"
              className="btn btn-ghost btn-icon-sm mobile-close-btn"
              aria-label="Close navigation menu"
              onClick={() => setDrawerOpen(false)}
            >
              <X size={18} weight="regular" aria-hidden="true" />
            </button>
          </div>

          <nav aria-label="Primary">
            <ul className="nav-list">
              <li>
                <Link
                  to="/home"
                  className="nav-link"
                  aria-current={location.pathname === "/home" ? "page" : undefined}
                >
                  <House size={18} weight="regular" aria-hidden="true" />
                  <span className="nav-link-label">Organizations</span>
                </Link>
              </li>
            </ul>
          </nav>

          <div>
            <p className="sidebar-section-label">Your Orgs</p>
            <ul className="nav-list" style={{ marginTop: "6px" }}>
              {orgs.length === 0 ? (
                <li className="muted" style={{ fontSize: "0.8125rem", padding: "6px 10px" }}>
                  No organizations yet
                </li>
              ) : (
                orgs.map((org) => {
                  const active = location.pathname.startsWith(`/orgs/${org.id}`);
                  return (
                    <li key={org.id}>
                      <Link
                        to={`/orgs/${org.id}`}
                        className="nav-link"
                        aria-current={active ? "page" : undefined}
                      >
                        <Buildings size={18} weight="regular" aria-hidden="true" />
                        <span className="nav-link-label">{org.name}</span>
                      </Link>
                    </li>
                  );
                })
              )}
            </ul>
          </div>
        </div>

        <div className="sidebar-footer">
          {user ? (
            <div className="user-chip">
              {user.avatarUrl ? (
                <img
                  src={user.avatarUrl}
                  alt={`${user.displayName} avatar`}
                  width={32}
                  height={32}
                  className="avatar"
                />
              ) : (
                <span className="avatar-fallback" style={{ width: 32, height: 32 }} aria-hidden="true">
                  {user.displayName.slice(0, 1).toUpperCase()}
                </span>
              )}
              <div className="user-chip-text">
                <span className="user-chip-name">{user.displayName}</span>
                <span className="user-chip-handle">@{user.username}</span>
              </div>
            </div>
          ) : null}

          <button
            type="button"
            className="btn btn-sm btn-ghost"
            style={{ justifyContent: "flex-start" }}
            onClick={handleLogout}
            disabled={loggingOut}
          >
            <SignOut size={16} weight="regular" aria-hidden="true" />
            <span>{loggingOut ? "Signing out..." : "Log out"}</span>
          </button>
        </div>
      </aside>

      <div className="shell-content">
        <header className="topbar">
          <div className="topbar-left">
            <button
              type="button"
              className="btn btn-ghost btn-icon-sm mobile-menu-btn"
              aria-label="Open navigation menu"
              aria-expanded={drawerOpen}
              onClick={() => setDrawerOpen(true)}
            >
              <List size={20} weight="regular" aria-hidden="true" />
            </button>

            <nav aria-label="Breadcrumb" className="breadcrumbs">
              {breadcrumbs.map((crumb, idx) => {
                const isLast = idx === breadcrumbs.length - 1;
                return (
                  <span key={`${crumb.label}-${idx}`} style={{ display: "inline-flex", alignItems: "center", gap: 6 }}>
                    {idx > 0 ? <span aria-hidden="true">/</span> : null}
                    {isLast || !crumb.to ? (
                      <strong aria-current={isLast ? "page" : undefined}>{crumb.label}</strong>
                    ) : (
                      <Link to={crumb.to}>{crumb.label}</Link>
                    )}
                  </span>
                );
              })}
            </nav>
          </div>

          {toolbarAction ? <div>{toolbarAction}</div> : null}
        </header>

        <main id="main-content" ref={mainRef} tabIndex={-1} className="page-main">
          {children}
        </main>
      </div>
    </div>
  );
}
