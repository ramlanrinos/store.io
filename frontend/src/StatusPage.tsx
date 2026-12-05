import { useCallback, useEffect, useState } from "react";

type ServiceState = "UP" | "DOWN";
type Services = Record<string, ServiceState>;

// Relative path: the browser talks to the BFF on its own origin (Vite proxy in dev, Nginx later).
async function fetchStatus(): Promise<Services> {
  const res = await fetch("/bff/status");
  if (!res.ok) throw new Error(`BFF answered ${res.status}`);
  const body = (await res.json()) as { services: Services };
  return body.services;
}

export default function StatusPage() {
  const [services, setServices] = useState<Services | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setServices(await fetchStatus());
    } catch {
      setServices(null);
      setError("BFF unreachable");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  return (
    <section>
      <div className="mb-4 flex items-center justify-between">
        <h2 className="text-lg font-medium">System status</h2>
        <button
          onClick={() => void load()}
          disabled={loading}
          className="rounded bg-slate-900 px-3 py-1 text-sm text-white disabled:opacity-50"
        >
          Refresh
        </button>
      </div>
      {loading && <p>Loading…</p>}
      {error && <p role="alert" className="text-red-700">{error}</p>}
      {services && (
        <ul className="divide-y divide-slate-200 rounded border border-slate-200 bg-white">
          {Object.entries(services).map(([name, state]) => (
            <li key={name} className="flex items-center justify-between px-4 py-3">
              <span className="capitalize">{name}</span>
              <span
                className={`rounded px-2 py-0.5 text-sm font-medium ${
                  state === "UP" ? "bg-green-100 text-green-800" : "bg-red-100 text-red-800"
                }`}
              >
                {state}
              </span>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
