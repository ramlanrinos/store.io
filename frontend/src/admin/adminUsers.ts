import { api, ApiError, describeError } from "../api";

// Account management through the BFF (/bff/admin/users). Auth decides who may be locked (not yourself, not another
// admin). The page only draws a Lock button where Auth would accept it; a wrong request is still answered with 409.

export type Role = "CUSTOMER" | "ADMIN";
export type AccountStatus = "ACTIVE" | "LOCKED";

export interface AdminUser {
  id: string;
  email: string;
  role: Role;
  status: AccountStatus;
  createdAt: string;
}

// Auth pages its lists differently from the other services: "items" and "totalItems".
export interface UserPage {
  items: AdminUser[];
  page: number; // starts at 0
  size: number;
  totalItems: number;
  totalPages: number;
}

export const ADMIN_USERS_PAGE_SIZE = 20;
const BASE = "/bff/admin/users";

export interface AdminUserSearch {
  role?: string;
  status?: string;
  page: number;
}

export function fetchAdminUsers(search: AdminUserSearch, signal?: AbortSignal) {
  const query = new URLSearchParams({ page: String(search.page), size: String(ADMIN_USERS_PAGE_SIZE) });
  if (search.role) query.set("role", search.role);
  if (search.status) query.set("status", search.status);
  return api<UserPage>(`${BASE}?${query}`, { signal });
}

export type UserAction = "lock" | "unlock";
export const runUserAction = (id: string, action: UserAction) =>
  api<AdminUser>(`${BASE}/${encodeURIComponent(id)}/${action}`, { method: "POST" });

// Lock: an active customer that is not the signed-in admin. Unlock: any locked account.
export function availableAction(user: AdminUser, myId: string | undefined): UserAction | null {
  if (user.status === "LOCKED") return "unlock";
  if (user.role === "CUSTOMER" && user.id !== myId) return "lock";
  return null;
}

export const ROLE_LABEL: Record<Role, string> = { CUSTOMER: "Customer", ADMIN: "Admin" };
export const STATUS_LABEL: Record<AccountStatus, string> = { ACTIVE: "Active", LOCKED: "Locked" };

// A 409 carries Auth's own explanation ("cannot lock an admin"), so the page shows that text.
export function describeUserError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 401) return "Your session has expired. Please log in again.";
    if (err.status === 403) return "You do not have permission to do this.";
    if (err.status === 404) return "This account was not found.";
    if (err.status === 409) {
      const why = err.problem.detail ?? err.problem.title;
      return `The account could not be changed${why ? `: ${why}` : ""}.`;
    }
  }
  return describeError(err);
}
