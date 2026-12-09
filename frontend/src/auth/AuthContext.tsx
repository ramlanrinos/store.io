import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { api, ApiError } from "../api";

export type Role = "CUSTOMER" | "ADMIN";
export interface User {
  id: string;
  role: Role;
}

interface AuthState {
  user: User | null; // null = visitor
  loading: boolean; // true until the first /me answer
  login: (email: string, password: string) => Promise<User>;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthState | null>(null);

export const homePath = (role: Role) => (role === "ADMIN" ? "/admin" : "/");

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const [loading, setLoading] = useState(true);

  // On start, ask the BFF who the cookie belongs to. 401 simply means "visitor".
  useEffect(() => {
    let cancelled = false;
    api<User>("/bff/auth/me")
      .then((u) => !cancelled && setUser(u))
      .catch((err) => {
        if (!cancelled && !(err instanceof ApiError)) console.error(err);
        if (!cancelled) setUser(null);
      })
      .finally(() => !cancelled && setLoading(false));
    return () => {
      cancelled = true;
    };
  }, []);

  const login = useCallback(async (email: string, password: string) => {
    const u = await api<User>("/bff/auth/login", { method: "POST", body: { email, password } });
    setUser(u);
    return u;
  }, []);

  const logout = useCallback(async () => {
    try {
      await api("/bff/auth/logout", { method: "POST" });
    } finally {
      setUser(null);
    }
  }, []);

  const value = useMemo(() => ({ user, loading, login, logout }), [user, loading, login, logout]);
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthState {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth must be used inside AuthProvider");
  return ctx;
}
