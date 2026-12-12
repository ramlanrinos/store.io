import { useState } from "react";
import { Link } from "react-router";
import { api } from "../api";

// Admin home: a link to product management. The button shows that the BFF and Auth really accept this admin session.
export default function AdminHome() {
  const [result, setResult] = useState<string | null>(null);

  async function ping() {
    try {
      const body = await api<{ status: string }>("/bff/admin/ping");
      setResult(`Admin API answered: ${body.status}`);
    } catch {
      setResult("Admin API refused the request.");
    }
  }

  return (
    <section>
      <h2 className="mb-2 text-lg font-medium">Admin</h2>
      <p className="mb-4">
        <Link to="/admin/products" className="underline">Manage products</Link>. Order management will appear here in a later milestone.
      </p>
      <button onClick={() => void ping()} className="rounded bg-slate-900 px-3 py-1 text-sm text-white">
        Check admin API
      </button>
      {result && <p role="status" className="mt-3">{result}</p>}
    </section>
  );
}
