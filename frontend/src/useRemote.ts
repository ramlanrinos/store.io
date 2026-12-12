import { useEffect, useState } from "react";

interface Remote<T> {
  data?: T;
  error?: unknown;
  loading: boolean;
}

// Loads data when `key` changes. If the key changes again (or the page closes) before the answer arrives, the old
// request is cancelled, so a slow old answer can never replace a newer one. The previous data stays on screen
// while the next page loads, so the list does not flash empty.
export function useRemote<T>(load: (signal: AbortSignal) => Promise<T>, key: string): Remote<T> {
  const [state, setState] = useState<Remote<T>>({ loading: true });

  useEffect(() => {
    const controller = new AbortController();
    setState((s) => ({ data: s.data, loading: true }));
    // A cancelled request is ignored whether it ends in success or in failure.
    load(controller.signal).then(
      (data) => {
        if (!controller.signal.aborted) setState({ data, loading: false });
      },
      (error: unknown) => {
        if (!controller.signal.aborted) setState({ error, loading: false });
      },
    );
    return () => controller.abort();
    // Only `key` decides when to load again; `load` is a new function on every render.
  }, [key]);

  return state;
}
