import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { Confirm } from './Confirm';
import { texts } from './texts';

/** Where the browser is in its history; React Router keeps this number. */
const position = (): number => window.history.state?.idx ?? 0;

type Question = { text: string; onLeave: () => void };

/**
 * Asks before leaving while there are unsaved changes: by a link, with Back, or by closing the page (where the
 * browser asks in its own words).
 *
 * The app's router can't hold back a step in the history, and it hears of one before this does. So while there are
 * changes, this page is in the history twice: Back then leads to the same page, and nothing is lost by asking there.
 * Going back several pages at once is not caught.
 */
export function useLeaveGuard(unsaved: boolean) {
  const t = texts();
  const navigate = useNavigate();
  const [asking, setAsking] = useState<Question>();
  const leaving = useRef(false);

  /** Leaves this page without a question. */
  const go = (to: string) => {
    leaving.current = true;
    void navigate(to, { replace: unsaved });
  };
  const goNow = useRef(go);
  goNow.current = go;

  useEffect(() => {
    if (!unsaved) return;
    leaving.current = false;
    const page = position();
    void navigate(window.location.pathname + window.location.search);

    const onClick = (e: MouseEvent) => {
      const link = (e.target as Element | null)?.closest?.('a[href]');
      if (!link || e.ctrlKey || e.metaKey || e.shiftKey) return;
      e.preventDefault(); // the router then leaves it alone too
      const to = link.getAttribute('href')!;
      setAsking({ text: t.leaveText, onLeave: () => goNow.current(to) });
    };
    const onStep = () => {
      if (leaving.current || position() !== page) return;
      window.history.go(1);
      setAsking({
        text: t.leaveText,
        onLeave: () => {
          if (page === 0) return goNow.current('/dashboards'); // there is no page of ours before this one
          leaving.current = true;
          window.history.go(-2);
        },
      });
    };
    const onClose = (e: BeforeUnloadEvent) => { if (!leaving.current) e.preventDefault(); };
    document.addEventListener('click', onClick, true);
    window.addEventListener('popstate', onStep);
    window.addEventListener('beforeunload', onClose);
    return () => {
      document.removeEventListener('click', onClick, true);
      window.removeEventListener('popstate', onStep);
      window.removeEventListener('beforeunload', onClose);
      if (!leaving.current && position() === page + 1) window.history.go(-1);
    };
  }, [unsaved]); // navigate is only used to get to this same page

  const question = asking && (
    <Confirm
      title={t.leaveTitle} text={asking.text} yes={t.leave} no={t.stay} onClose={() => setAsking(undefined)}
      onYes={async () => { setAsking(undefined); asking.onLeave(); }}
    />
  );
  /** Runs `action` at once, or after asking when something would be lost. */
  const guarded = (action: () => void, loses: boolean, text = t.leaveText) => (loses ? setAsking({ text, onLeave: action }) : action());
  return { question, guarded, go };
}
