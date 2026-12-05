import StatusPage from "./StatusPage";

export default function App() {
  return (
    <div className="min-h-screen bg-slate-50 text-slate-900">
      <header className="border-b border-slate-200 bg-white px-4 py-4">
        <h1 className="text-xl font-semibold">store.io</h1>
      </header>
      <main className="mx-auto max-w-xl px-4 py-8">
        <StatusPage />
      </main>
    </div>
  );
}
