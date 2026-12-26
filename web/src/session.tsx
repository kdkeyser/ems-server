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

export const errorCodeOf = (e: unknown): ErrorCode => (e instanceof ApiError ? e.code : 'unknown');

/**
 * Runs one request at a time and tracks its progress, so a double click sends it once. A 401 means
 * the session ended, which returns to the login page instead of showing an error. A part of the app with
 * error codes of its own says with `codeOf` which one a failure is.
 */
export const useAction = () => useActionOf(errorCodeOf);

export function useActionOf<Code>(codeOf: (e: unknown) => Code) {
  const session = useContext(SessionContext);
  const running = useRef(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<Code>();

  async function run(action: () => Promise<void>) {
    if (running.current) return;
    running.current = true;
    setBusy(true);
    setError(undefined);
    try {
      await action();
    } catch (e) {
      if (e instanceof ApiError && e.status === 401 && session) session.signedOut();
      else setError(codeOf(e));
    } finally {
      running.current = false;
      setBusy(false);
    }
  }
  return { busy, error, run };
}
