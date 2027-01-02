import { NavLink, Outlet } from "react-router";
import { useAuth } from "../auth/AuthContext";
import { shortId } from "./adminOverview";

const LINKS = [
  { to: "/admin", label: "Dashboard", end: true },
  { to: "/admin/orders", label: "Orders" },
  { to: "/admin/users", label: "Users" },
  { to: "/admin/products", label: "Products" },
  { to: "/admin/audit", label: "Audit log" },
];

// The frame of every admin page: navigation on the left, the page on the right. Only admins get here (the route
// guard is a convenience, the BFF and the services enforce the role).
export default function AdminLayout() {
  const { user } = useAuth();
  return (
    <div className="flex flex-col gap-6 md:flex-row">
      <aside className="md:w-48 md:shrink-0">
        {user && (
          <p className="mb-3 text-sm text-slate-600">
            Admin <span className="font-mono">{shortId(user.id)}</span>
          </p>
        )}
        <nav aria-label="Admin" className="flex gap-3 text-sm md:flex-col">
          {LINKS.map((l) => (
            <NavLink
              key={l.to}
              to={l.to}
              end={l.end}
              className={({ isActive }) => (isActive ? "font-semibold underline" : "underline-offset-2 hover:underline")}
            >
              {l.label}
            </NavLink>
          ))}
        </nav>
      </aside>
      <div className="min-w-0 flex-1">
        <Outlet />
      </div>
    </div>
  );
}
