import { createContext, useContext, useRef, useState } from 'react';
import { ApiError, type Me } from './api';
import type { ErrorCode } from './wire';

export type Session = { me: Me; signedOut: () => void };

export const SessionContext = createContext<Session | null>(null);

export function useSession(): Session {
  const session = useContext(SessionContext);
  if (!session) throw new Error('Only available when signed in');
  return session;
}

/**
 * Runs one request at a time and tracks its progress, so a double click sends it once. A 401 means
 * the session ended, which returns to the login page instead of showing an error.
 */
export function useAction() {
  const session = useContext(SessionContext);
  const running = useRef(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ErrorCode>();

  async function run(action: () => Promise<void>) {
    if (running.current) return;
    running.current = true;
    setBusy(true);
    setError(undefined);
    try {
      await action();
    } catch (e) {
      const { status, code } = e instanceof ApiError ? e : { status: 0, code: 'unknown' as const };
      if (status === 401 && session) session.signedOut();
      else setError(code);
    } finally {
      running.current = false;
      setBusy(false);
    }
  }
  return { busy, error, run };
}
