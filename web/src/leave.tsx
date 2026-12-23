import { useEffect, useState } from 'react';
import { useLocation, useNavigate } from 'react-router';
import type { Translate } from './api/client';
import { discard, useUnsaved } from './drafts';
import { ConfirmDialog } from './ui/ConfirmDialog';

/** The place of the current entry in the history of the browser, which the router numbers. */
const entry = () => (window.history.state as { idx?: number } | null)?.idx ?? 0;

/**
 * The address the screens are drawn for, and the question to ask when there is one. A person who leaves a listing with text that is not saved is asked first: the
 * router of the app cannot hold a navigation back, so the page stays drawn for the address it had until they answer. The tabs of the listing, and the rows of its set,
 * are not a leave. The browser asks for itself when the whole page goes.
 */
export function useLeaving(t: Translate) {
  const location = useLocation();
  const navigate = useNavigate();
  const unsaved = useUnsaved();
  const [held, setHeld] = useState(() => ({ location, entry: entry() }));
  const [, screen, listing] = location.pathname.split('/');
  const free = !unsaved || (screen === 'listings' && unsaved.includes(listing));
  if (free && held.location !== location) setHeld({ location, entry: entry() });
  useEffect(() => {
    if (!unsaved) return;
    const onLeave = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener('beforeunload', onLeave);
    return () => window.removeEventListener('beforeunload', onLeave);
  }, [unsaved]);
  // back to the entry of the listing, by as many steps as were made away from it; an address that took its place gives it back
  const stay = () => {
    const steps = held.entry - entry();
    if (steps !== 0) void navigate(steps);
    else void navigate(held.location, { replace: true, state: held.location.state });
  };
  return {
    location: free ? location : held.location,
    question: free ? null : <ConfirmDialog danger title={t('app.listing.leave.title')} detail={t('app.listing.leave.detail')}
      confirm={t('app.listing.leave.go')} cancel={t('app.listing.leave.stay')} onConfirm={discard} onCancel={stay} />,
  };
}
