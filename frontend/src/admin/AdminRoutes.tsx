import { Route, Routes } from "react-router";
import AdminDashboard from "./AdminDashboard";
import AdminAuditPage from "./AdminAuditPage";
import AdminLayout from "./AdminLayout";
import AdminOrderDetailPage from "./AdminOrderDetailPage";
import AdminOrdersPage from "./AdminOrdersPage";
import { AdminProductEditPage, AdminProductNewPage } from "./AdminProductFormPage";
import AdminProductsPage from "./AdminProductsPage";
import AdminUsersPage from "./AdminUsersPage";
import LowStockPage from "./LowStockPage";

// The whole admin area in one module. App loads this file with React.lazy, so it is a separate chunk that only
// admins download. The role guard is in App (a convenience); the BFF and the services enforce the role.
export default function AdminRoutes() {
  return (
    <Routes>
      <Route element={<AdminLayout />}>
        <Route index element={<AdminDashboard />} />
        <Route path="orders" element={<AdminOrdersPage />} />
        <Route path="orders/:id" element={<AdminOrderDetailPage />} />
        <Route path="users" element={<AdminUsersPage />} />
        <Route path="audit" element={<AdminAuditPage />} />
        <Route path="low-stock" element={<LowStockPage />} />
        <Route path="products" element={<AdminProductsPage />} />
        <Route path="products/new" element={<AdminProductNewPage />} />
        <Route path="products/:id/edit" element={<AdminProductEditPage />} />
        <Route path="*" element={<p>Page not found.</p>} />
      </Route>
    </Routes>
  );
}
