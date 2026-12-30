import { createContext, useCallback, useContext, useEffect, useState } from "react";
import { ApiError, api } from "./api";
import type { MeResponse, Organization } from "./types";

interface AuthContextValue {
  loading: boolean;
  me: MeResponse | null;
  orgs: Organization[];
  refreshMe: () => Promise<MeResponse | null>;
  refreshOrgs: () => Promise<Organization[]>;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const [loading, setLoading] = useState(true);
  const [me, setMe] = useState<MeResponse | null>(null);
  const [orgs, setOrgs] = useState<Organization[]>([]);

  const refreshOrgs = useCallback(async () => {
    try {
      const list = await api.listOrgs();
      setOrgs(list);
      return list;
    } catch (err) {
      if (err instanceof ApiError && (err.status === 401 || err.status === 403)) {
        setOrgs([]);
        return [];
      }
      throw err;
    }
  }, []);

  const refreshMe = useCallback(async () => {
    try {
      const next = await api.getMe();
      setMe(next);
      if (next.onboarded) {
        await refreshOrgs();
      } else {
        setOrgs([]);
      }
      return next;
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        setMe(null);
        setOrgs([]);
        return null;
      }
      throw err;
    }
  }, [refreshOrgs]);

  const logout = useCallback(async () => {
    try {
      await api.logout();
    } finally {
      setMe(null);
      setOrgs([]);
    }
  }, []);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        await refreshMe();
      } catch {
        // Surface network failures inside individual views when needed.
      } finally {
        if (!cancelled) {
          setLoading(false);
        }
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [refreshMe]);

  return (
    <AuthContext.Provider value={{ loading, me, orgs, refreshMe, refreshOrgs, logout }}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error("useAuth must be used inside AuthProvider");
  }
  return ctx;
}
