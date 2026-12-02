import { useEffect, useRef, useState } from 'react';
import { MapPinOff } from 'lucide-react';

type LocationState = 'unchecked' | 'ready' | 'blocked' | 'unavailable' | 'timeout' | 'unsupported';
const reminder = { tag: 'eviddex-location-access', body: 'Check Location Services and allow location access for Eviddex.' };
const supportsNotifications = () => typeof Notification !== 'undefined' && 'serviceWorker' in navigator;

async function clearReminder() {
  const registration = await navigator.serviceWorker?.getRegistration();
  const notifications = await registration?.getNotifications({ tag: reminder.tag });
  notifications?.forEach(notification => notification.close());
}

function testLocation(): Promise<LocationState> {
  return new Promise(resolve => navigator.geolocation.getCurrentPosition(
    () => resolve('ready'),
    error => resolve(error.code === 1 ? 'blocked' : error.code === 3 ? 'timeout' : 'unavailable'),
    { maximumAge: 0, timeout: 8000 },
  ));
}

// Mounted once per signed-in browser account. Only the permission and availability are retained.
export function LocationReminder({ active, inSettings }: { active: boolean; inSettings: boolean }) {
  const [state, setState] = useState<LocationState>('unchecked');
  const [notificationPermission, setNotificationPermission] = useState<NotificationPermission>('default');
  const [notificationStatus, setNotificationStatus] = useState('');
  const [checking, setChecking] = useState(false);
  const asked = useRef(false);
  const blockedWithoutPermissionStatus = useRef(false);
  const notified = useRef(false);
  const check = useRef<(explicit?: boolean) => void>(() => {});

  useEffect(() => {
    if (!active) return;
    let disposed = false;
    let pending = false;
    let permissionStatus: PermissionStatus | undefined;

    async function refresh(explicit = false) {
      if (disposed || document.visibilityState !== 'visible' || pending) return;
      if (supportsNotifications()) setNotificationPermission(Notification.permission);
      if (!navigator.geolocation) {
        setState('unsupported');
        return;
      }
      pending = true;
      setChecking(true);
      try {
        if (!permissionStatus) {
          permissionStatus = await navigator.permissions?.query({ name: 'geolocation' }).catch(() => undefined);
          if (disposed) return;
          permissionStatus?.addEventListener('change', recheck);
        }
        if (document.visibilityState !== 'visible') return;
        const canAsk = explicit || !asked.current;
        asked.current = true;
        const permission = permissionStatus?.state;
        const blocked = permission === 'denied' || (permission === 'prompt' && !canAsk) ||
          (!permission && blockedWithoutPermissionStatus.current && !canAsk);
        const result = blocked ? 'blocked' : await testLocation();
        if (disposed) return;
        blockedWithoutPermissionStatus.current = !permission && result === 'blocked';
        setState(result);
      } catch {
        if (!disposed) setState('unavailable');
      } finally {
        pending = false;
        if (!disposed) setChecking(false);
      }
    }

    function recheck() { void refresh(); }
    check.current = (explicit) => { void refresh(explicit); };
    recheck();
    window.addEventListener('focus', recheck);
    document.addEventListener('visibilitychange', recheck);
    const interval = window.setInterval(recheck, 60_000);
    return () => {
      disposed = true;
      check.current = () => {};
      permissionStatus?.removeEventListener('change', recheck);
      window.removeEventListener('focus', recheck);
      document.removeEventListener('visibilitychange', recheck);
      window.clearInterval(interval);
    };
  }, [active]);

  useEffect(() => {
    if (state === 'ready') {
      notified.current = false;
      void clearReminder().catch(() => {});
    }
  }, [state]);
  useEffect(() => () => { void clearReminder().catch(() => {}); }, []);

  const shouldNotify = state === 'blocked' || state === 'unavailable';
  useEffect(() => {
    if (!active || !shouldNotify || notificationPermission !== 'granted' || notified.current) return;
    let cancelled = false;
    async function send() {
      const registration = await navigator.serviceWorker.ready;
      if (cancelled) return;
      const existing = await registration.getNotifications({ tag: reminder.tag });
      if (cancelled) return;
      if (!existing.length) await registration.showNotification('Eviddex location reminder', reminder);
      notified.current = true;
    }
    void send().catch(() => { if (!cancelled) setNotificationStatus('Your browser could not show the reminder. Check its notification settings.'); });
    return () => { cancelled = true; };
  }, [active, shouldNotify, notificationPermission]);

  const hasIssue = state !== 'unchecked' && state !== 'ready';
  const showSettings = inSettings && supportsNotifications();
  if (!active || (!hasIssue && !showSettings)) return null;

  return <section className="flex flex-wrap items-center justify-between gap-2 border-b border-amber-800/70 bg-amber-950/70 px-4 py-2 text-sm text-amber-100" aria-label="Location access">
    <p className="flex items-center gap-2" role="status">
      {hasIssue && <MapPinOff className="h-4 w-4 shrink-0" aria-hidden="true" />}
      {!hasIssue ? `Location reminders ${notificationPermission === 'granted' ? 'enabled' : 'off'}.` : state === 'unsupported' ? 'Location access is unavailable in this browser.' : state === 'timeout'
        ? 'A location fix timed out. Check again when your phone has a signal.'
        : 'Location is unavailable. Check Location Services and allow location access for Eviddex.'}
    </p>
    {state !== 'unsupported' && <div className="flex flex-wrap gap-2">
      {hasIssue && <button type="button" disabled={checking} onClick={() => check.current(true)} className="rounded-lg border border-amber-700 px-3 py-1 text-xs font-semibold disabled:opacity-50">{checking ? 'Checking…' : 'Check location'}</button>}
      {supportsNotifications() && notificationPermission === 'default' && <button type="button" className="rounded-lg bg-amber-300 px-3 py-1 text-xs font-semibold text-neutral-950" onClick={async () => {
        try {
          const permission = await Notification.requestPermission();
          setNotificationPermission(permission);
          setNotificationStatus(permission === 'denied' ? 'Allow notifications in your browser or system settings to get reminders.' : '');
        } catch {
          setNotificationStatus('Install Eviddex on your Home Screen to enable reminders on iPhone.');
        }
      }}>Enable reminders</button>}
    </div>}
    {notificationStatus && <p className="basis-full text-xs" role="status">{notificationStatus}</p>}
  </section>;
}
