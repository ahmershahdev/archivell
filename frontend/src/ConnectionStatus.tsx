import { useEffect, useState } from 'react';
import { WifiOff } from 'lucide-react';

export function ConnectionStatus() {
  const [unavailable, setUnavailable] = useState(false);

  useEffect(() => {
    let pending: AbortController | undefined;
    let retry: number | undefined;

    async function probe() {
      window.clearTimeout(retry);
      pending?.abort();
      const controller = new AbortController();
      pending = controller;
      try {
        const response = await fetch('/api/health', {
          cache: 'no-store', signal: AbortSignal.any([controller.signal, AbortSignal.timeout(4000)]),
        });
        if (!response.ok) throw new Error();
        if (!controller.signal.aborted) {
          setUnavailable(false);
          retry = window.setTimeout(probe, 25_000);
        }
      } catch {
        if (!controller.signal.aborted) {
          setUnavailable(true);
          retry = window.setTimeout(probe, 5000);
        }
      }
    }

    void probe();
    for (const event of ['online', 'offline', 'focus']) window.addEventListener(event, probe);
    return () => {
      pending?.abort();
      window.clearTimeout(retry);
      for (const event of ['online', 'offline', 'focus']) window.removeEventListener(event, probe);
    };
  }, []);

  return unavailable ? <div className="connection-status" role="status"><WifiOff size={16} />
    {navigator.onLine ? 'Workspace unreachable. Retrying connection…' : 'You’re offline. Reconnecting when available…'}
  </div> : null;
}
