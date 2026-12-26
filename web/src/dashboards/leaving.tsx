import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { Confirm } from './Confirm';
import { texts } from './texts';

/** Where the browser is in its history; React Router keeps this number. */
const position = (): number => window.history.state?.idx ?? 0;

/**
 * Asks before leaving while there are unsaved changes: by a link, with Back or Forward, or by closing the page
 * (where the browser asks in its own words). The app's router has no way to hold back a navigation, so this
 * catches the click or the step before the router sees it.
 */
export function useLeaveGuard(unsaved: boolean) {
  const t = texts();
  const navigate = useNavigate();
  const [leave, setLeave] = useState<() => void>();
  const allowed = useRef(false);

  useEffect(() => {
    if (!unsaved) return;
    allowed.current = false;
    const here = position();
    let returning = false;
    const onClick = (e: MouseEvent) => {
      const link = (e.target as Element | null)?.closest?.('a[href]');
      if (!link || allowed.current || e.ctrlKey || e.metaKey || e.shiftKey) return;
      e.preventDefault();
      e.stopPropagation();
      const to = link.getAttribute('href')!;
      setLeave(() => () => void navigate(to));
    };
    const onStep = (e: PopStateEvent) => {
      if (allowed.current) return;
      e.stopImmediatePropagation();
      if (returning) { returning = false; return; }
      const steps = position() - here;
      if (steps === 0) return;
      returning = true;
      window.history.go(-steps);
      setLeave(() => () => window.history.go(steps));
    };
    const onClose = (e: BeforeUnloadEvent) => { if (!allowed.current) e.preventDefault(); };
    document.addEventListener('click', onClick, true);
    window.addEventListener('popstate', onStep, true);
    window.addEventListener('beforeunload', onClose);
    return () => {
      document.removeEventListener('click', onClick, true);
      window.removeEventListener('popstate', onStep, true);
      window.removeEventListener('beforeunload', onClose);
    };
  }, [unsaved, navigate]);

  const question = leave && (
    <Confirm
      title={t.leaveTitle} text={t.leaveText} yes={t.leave} no={t.stay} onClose={() => setLeave(undefined)}
      onYes={async () => { allowed.current = true; setLeave(undefined); leave(); }}
    />
  );
  /** Runs `action` at once, or after asking when there are changes. */
  const guarded = (action: () => void) => (unsaved ? setLeave(() => action) : action());
  return { question, guarded };
}
