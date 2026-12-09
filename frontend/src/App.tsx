import { Link, Route, Routes, useNavigate } from "react-router";
import { AuthProvider, useAuth } from "./auth/AuthContext";
import { RequireRole, VisitorsOnly } from "./auth/guards";
import StatusPage from "./StatusPage";
import AdminHome from "./pages/AdminHome";
import CustomerHome from "./pages/CustomerHome";
import LoginPage from "./pages/LoginPage";
import RegisterPage from "./pages/RegisterPage";

function Header() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  return (
    <header className="flex items-center justify-between border-b border-slate-200 bg-white px-4 py-4">
      <h1 className="text-xl font-semibold"><Link to="/">store.io</Link></h1>
      {user && (
        <div className="flex items-center gap-3 text-sm">
          <span>{user.role === "ADMIN" ? "Admin" : "Customer"}</span>
          <button
            onClick={() => void logout().finally(() => navigate("/login", { replace: true }))}
            className="rounded border border-slate-300 px-3 py-1"
          >
            Log out
          </button>
        </div>
      )}
    </header>
  );
}

// Routes. Role redirects here are convenience only: the BFF and the services enforce the roles.
export default function App() {
  return (
    <AuthProvider>
      <div className="min-h-screen bg-slate-50 text-slate-900">
        <Header />
        <main className="mx-auto max-w-xl px-4 py-8">
          <Routes>
            <Route element={<VisitorsOnly />}>
              <Route path="/login" element={<LoginPage />} />
              <Route path="/register" element={<RegisterPage />} />
            </Route>
            <Route element={<RequireRole role="CUSTOMER" />}>
              <Route path="/" element={<CustomerHome />} />
            </Route>
            <Route element={<RequireRole role="ADMIN" />}>
              <Route path="/admin" element={<AdminHome />} />
            </Route>
            <Route path="/status" element={<StatusPage />} />
            <Route path="*" element={<p>Page not found.</p>} />
          </Routes>
        </main>
      </div>
    </AuthProvider>
  );
}
