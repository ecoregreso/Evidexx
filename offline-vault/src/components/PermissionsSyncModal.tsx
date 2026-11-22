import React, { useEffect, useState } from 'react';
import { PermissionSyncStatus } from '../types/evidence';

interface Props {
  isOpen: boolean;
  onClose: () => void;
  status: PermissionSyncStatus;
  onUpdateStatus: (status: PermissionSyncStatus) => void;
}
export const PermissionsSyncModal: React.FC<Props> = ({ isOpen, onClose, status, onUpdateStatus }) => {
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const update = (patch: Partial<PermissionSyncStatus>) => onUpdateStatus({ ...status, ...patch,
    phoneState: false, accessibilityService: false, batteryOptimizationIgnored: false, overlayPermission: false });
  useEffect(() => {
    if (!isOpen) return;
    let current = true;
    void navigator.permissions?.query({ name: 'microphone' as PermissionName }).then(result => {
      if (current) update({ microphone: result.state === 'granted', notifications: typeof Notification !== 'undefined' && Notification.permission === 'granted' });
    }).catch(() => {});
    return () => { current = false; };
  }, [isOpen]);
  if (!isOpen) return null;
  const requestMicrophone = async () => {
    setBusy(true); setError('');
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      stream.getTracks().forEach(track => track.stop());
      update({ microphone: true });
    } catch (e) { update({ microphone: false }); setError(e instanceof Error ? e.message : String(e)); }
    finally { setBusy(false); }
  };
  return <div className="fixed inset-0 z-50 bg-black/90 flex items-center justify-center p-4">
    <section role="dialog" aria-modal="true" aria-label="Browser recording permissions" className="bg-neutral-900 border border-neutral-700 rounded-3xl p-6 w-full max-w-lg space-y-4">
      <h2 className="font-mono font-bold">BROWSER RECORDING PERMISSIONS</h2>
      <p className="text-xs text-neutral-400">Microphone: {status.microphone ? 'permission granted' : 'not granted or not checked'}. Phone state, dialer accessibility, system overlays and battery exemptions are available only through native Android settings.</p>
      <button disabled={busy} onClick={() => void requestMicrophone()} className="rounded-xl p-3 bg-neutral-800">{busy ? 'Checking…' : 'Request microphone access'}</button>
      <p className="text-xs text-neutral-400">Notifications: {typeof Notification !== 'undefined' ? Notification.permission : 'unavailable'}</p>
      {typeof Notification !== 'undefined' && <button className="rounded-xl p-3 bg-neutral-800" onClick={() => void Notification.requestPermission().then(value => update({ notifications: value === 'granted' })).catch(e => setError(String(e)))}>Request notifications</button>}
      <label className="block text-xs">Consent preference
        <select className="block bg-neutral-800 p-3 rounded-xl mt-2" value={status.consentJurisdiction} onChange={e => update({ consentJurisdiction: e.target.value as PermissionSyncStatus['consentJurisdiction'] })}>
          <option value="one-party">One-party preference</option><option value="two-party">All-party preference</option>
        </select>
      </label>
      <label className="flex gap-3 text-xs"><input type="checkbox" checked={status.autoAudioDisclosure} onChange={e => update({ autoAudioDisclosure: e.target.checked })}/>Play a local notice tone</label>
      <p className="text-xs text-neutral-400">A local tone does not establish that another participant heard it or agreed. Recording remains manual.</p>
      {error && <p role="alert" className="text-xs text-rose-300">{error}</p>}
      <button onClick={onClose} className="rounded-xl p-3 bg-emerald-700">Done</button>
    </section>
  </div>;
};
