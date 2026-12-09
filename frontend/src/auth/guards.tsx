import { Navigate, Outlet } from "react-router";
import { homePath, useAuth, type Role } from "./AuthContext";

// Convenience only: these redirects improve the experience. The real checks are in the BFF and the services.

// Only for signed-in users with the given role. A visitor goes to /login, the other role goes to its own home.
export function RequireRole({ role }: { role: Role }) {
  const { user, loading } = useAuth();
  if (loading) return <p>Loading…</p>;
  if (!user) return <Navigate to="/login" replace />;
  if (user.role !== role) return <Navigate to={homePath(user.role)} replace />;
  return <Outlet />;
}

// Login and register are for visitors. A signed-in user is sent to their home page.
export function VisitorsOnly() {
  const { user, loading } = useAuth();
  if (loading) return <p>Loading…</p>;
  if (user) return <Navigate to={homePath(user.role)} replace />;
  return <Outlet />;
}
