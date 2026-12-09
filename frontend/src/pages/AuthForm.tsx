import { useState, type FormEvent } from "react";
import { describeError } from "../api";
import { validateCredentials } from "../auth/validation";

interface Props {
  title: string;
  submitLabel: string;
  checkRules: boolean; // register checks the password rules; login lets Auth decide
  onSubmit: (email: string, password: string) => Promise<void>;
  footer: React.ReactNode;
}

export default function AuthForm({ title, submitLabel, checkRules, onSubmit, footer }: Props) {
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function handle(e: FormEvent) {
    e.preventDefault();
    setError(null);
    if (checkRules) {
      const message = validateCredentials(email.trim(), password);
      if (message) return setError(message);
    }
    setBusy(true);
    try {
      await onSubmit(email.trim(), password);
    } catch (err) {
      setError(describeError(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section>
      <h2 className="mb-4 text-lg font-medium">{title}</h2>
      <form onSubmit={handle} noValidate className="space-y-4 rounded border border-slate-200 bg-white p-4">
        <div>
          <label htmlFor="email" className="mb-1 block text-sm font-medium">Email</label>
          <input id="email" type="email" autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)}
            className="w-full rounded border border-slate-300 px-3 py-2" />
        </div>
        <div>
          <label htmlFor="password" className="mb-1 block text-sm font-medium">Password</label>
          <input id="password" type="password" autoComplete={checkRules ? "new-password" : "current-password"}
            value={password} onChange={(e) => setPassword(e.target.value)}
            className="w-full rounded border border-slate-300 px-3 py-2" />
        </div>
        <p role="alert" className="min-h-5 text-sm text-red-700">{error}</p>
        <button type="submit" disabled={busy} className="rounded bg-slate-900 px-4 py-2 text-white disabled:opacity-50">
          {submitLabel}
        </button>
      </form>
      <p className="mt-4 text-sm">{footer}</p>
    </section>
  );
}
