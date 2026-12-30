import { BrowserRouter, Navigate, Route, Routes } from "react-router-dom";
import { AuthProvider, useAuth } from "./AuthContext";
import { HomePage } from "./pages/HomePage";
import { LandingPage } from "./pages/LandingPage";
import { OnboardingPage } from "./pages/OnboardingPage";
import { OrgDetailPage } from "./pages/OrgDetailPage";
import { ProjectDetailPage } from "./pages/ProjectDetailPage";

function RequireOnboarded({ children }: { children: React.ReactNode }) {
  const { loading, me } = useAuth();
  if (loading) {
    return (
      <div className="centered-screen">
        <p className="muted mono">Loading workspace...</p>
      </div>
    );
  }
  if (!me) {
    return <Navigate to="/" replace />;
  }
  if (!me.onboarded) {
    return <Navigate to="/onboarding" replace />;
  }
  return <>{children}</>;
}

export function App() {
  return (
    <AuthProvider>
      <BrowserRouter>
        <Routes>
          <Route path="/" element={<LandingPage />} />
          <Route path="/onboarding" element={<OnboardingPage />} />
          <Route
            path="/home"
            element={
              <RequireOnboarded>
                <HomePage />
              </RequireOnboarded>
            }
          />
          <Route
            path="/orgs/:orgId"
            element={
              <RequireOnboarded>
                <OrgDetailPage />
              </RequireOnboarded>
            }
          />
          <Route
            path="/orgs/:orgId/projects/:projectId"
            element={
              <RequireOnboarded>
                <ProjectDetailPage />
              </RequireOnboarded>
            }
          />
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </BrowserRouter>
    </AuthProvider>
  );
}
