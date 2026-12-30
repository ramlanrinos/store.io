import { Link, Outlet, Route, Routes, useNavigate } from "react-router";
import { AdminProductEditPage, AdminProductNewPage } from "./admin/AdminProductFormPage";
import AdminProductsPage from "./admin/AdminProductsPage";
import { AuthProvider, useAuth } from "./auth/AuthContext";
import { RequireRole, VisitorsOnly } from "./auth/guards";
import { CartProvider, useCart } from "./cart/CartContext";
import StatusPage from "./StatusPage";
import AdminHome from "./pages/AdminHome";
import CheckoutPage from "./pages/CheckoutPage";
import OrderConfirmationPage from "./pages/OrderConfirmationPage";
import PaymentPage from "./pages/PaymentPage";
import OrderDetailPage from "./pages/OrderDetailPage";
import OrdersPage from "./pages/OrdersPage";
import CartPage from "./pages/CartPage";
import LoginPage from "./pages/LoginPage";
import ProductDetailPage from "./pages/ProductDetailPage";
import ProductListPage from "./pages/ProductListPage";
import RegisterPage from "./pages/RegisterPage";

function Header() {
  const { user, logout } = useAuth();
  const { cart } = useCart();
  const navigate = useNavigate();
  return (
    <header className="flex items-center justify-between border-b border-slate-200 bg-white px-4 py-4">
      <h1 className="text-xl font-semibold"><Link to="/">store.io</Link></h1>
      {!user && (
        <nav className="flex items-center gap-3 text-sm">
          <Link to="/login" className="underline">Sign in</Link>
          <Link to="/register" className="underline">Register</Link>
        </nav>
      )}
      {user && (
        <div className="flex items-center gap-3 text-sm">
          <span>{user.role === "ADMIN" ? "Admin" : "Customer"}</span>
          {user.role === "ADMIN" && <Link to="/admin" className="underline">Admin area</Link>}
          {user.role === "CUSTOMER" && <Link to="/cart" className="underline">Cart ({cart?.itemCount ?? 0})</Link>}
            {user.role === "CUSTOMER" && <Link to="/orders" className="underline">My orders</Link>}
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

// Login, register, admin and status pages are narrow forms; the catalog pages use the full width.
function Narrow() {
  return (
    <div className="mx-auto max-w-xl">
      <Outlet />
    </div>
  );
}

// Routes. Role redirects here are convenience only: the BFF and the services enforce the roles.
export default function App() {
  return (
    <AuthProvider>
      <CartProvider>
        <div className="min-h-screen bg-slate-50 text-slate-900">
          <Header />
          <main className="mx-auto max-w-5xl px-4 py-8">
            <Routes>
              {/* The storefront is public: visitors, customers and admins all browse here. */}
              <Route path="/" element={<ProductListPage />} />
              <Route path="/products/:id" element={<ProductDetailPage />} />
              {/* The cart, checkout and orders: customers only (the BFF and Cart enforce the role again). */}
              <Route element={<RequireRole role="CUSTOMER" />}>
                <Route path="/cart" element={<CartPage />} />
              <Route path="/checkout" element={<CheckoutPage />} />
              <Route path="/orders" element={<OrdersPage />} />
              <Route path="/orders/:id" element={<OrderDetailPage />} />
              <Route path="/orders/:id/pay" element={<PaymentPage />} />
              <Route path="/orders/:id/confirmation" element={<OrderConfirmationPage />} />
              </Route>
              {/* Admin product management: wide pages, admin only (the BFF and Catalog enforce the role again). */}
              <Route element={<RequireRole role="ADMIN" />}>
                <Route path="/admin/products" element={<AdminProductsPage />} />
                <Route path="/admin/products/new" element={<AdminProductNewPage />} />
                <Route path="/admin/products/:id/edit" element={<AdminProductEditPage />} />
              </Route>
              <Route element={<Narrow />}>
                <Route element={<VisitorsOnly />}>
                  <Route path="/login" element={<LoginPage />} />
                  <Route path="/register" element={<RegisterPage />} />
                </Route>
                <Route element={<RequireRole role="ADMIN" />}>
                  <Route path="/admin" element={<AdminHome />} />
                </Route>
                <Route path="/status" element={<StatusPage />} />
                <Route path="*" element={<p>Page not found.</p>} />
              </Route>
            </Routes>
          </main>
        </div>
      </CartProvider>
    </AuthProvider>
  );
}
