import { useState } from 'react';
import { defaultDispatcherMessage, defaultEmergencySetup, emergencyMessage, maxDispatcherMessageLength, requestEmergencyMedia, type EmergencySetup as Setup } from '../services/emergencyCapture';

export function EmergencySetup({ value, save }: { value?: Setup; save: (setup: Setup) => Promise<void> }) {
  const [draft, setDraft] = useState(() => ({ ...defaultEmergencySetup, ...value, messageTemplate: value?.messageTemplate || defaultDispatcherMessage }));
  const [message, setMessage] = useState('');
  const [checking, setChecking] = useState(false);

  async function prepare() {
    setChecking(true);
    try {
      const stream = await requestEmergencyMedia();
      stream.getTracks().forEach(track => track.stop());
      setMessage('Camera and microphone are ready. Sign in for live cloud backup.');
      navigator.geolocation?.getCurrentPosition(
        () => setMessage('Camera, microphone, and location are available. Sign in for live cloud backup.'),
        () => setMessage('Camera and microphone are ready. Location is unavailable.'),
        { enableHighAccuracy: true, timeout: 8000 }
      );
    } catch {
      setMessage('Allow camera and microphone access in this browser’s site settings, then try again.');
    } finally {
      setChecking(false);
    }
  }

  return <section className="space-y-4 rounded-2xl border border-amber-500/30 bg-neutral-900 p-5">
    <h2 className="font-bold text-white">Emergency Mode</h2>
    <p className="text-sm text-neutral-400">The home card starts recording after permissions are granted. Set a touch gesture on the Eviddex logo as a second way to start.</p>
    <label className="block space-y-1 text-sm">
      <span>Activation gesture</span>
      <select value={draft.gesture} onChange={e => setDraft({ ...draft, gesture: e.target.value as Setup['gesture'] })}
        className="block w-full rounded-lg border border-neutral-700 bg-neutral-950 p-2">
        <option value="card">Card only</option>
        <option value="double-tap">Double-tap the Eviddex logo</option>
        <option value="triple-tap">Triple-tap the Eviddex logo</option>
      </select>
    </label>
    <label className="block space-y-1 text-sm">
      <span>Name for the emergency message</span>
      <input value={draft.callerName} maxLength={120} onChange={e => setDraft({ ...draft, callerName: e.target.value })}
        className="block w-full rounded-lg border border-neutral-700 bg-neutral-950 p-2" />
    </label>
    <label className="block space-y-1 text-sm">
      <span>Spoken trigger word or phrase</span>
      <input value={draft.phrase} maxLength={120} onChange={e => setDraft({ ...draft, phrase: e.target.value })}
        className="block w-full rounded-lg border border-neutral-700 bg-neutral-950 p-2" />
    </label>
    <label className="block space-y-1 text-sm">
      <span>Dispatcher message</span>
      <textarea value={draft.messageTemplate} maxLength={maxDispatcherMessageLength} rows={4}
        onChange={e => setDraft({ ...draft, messageTemplate: e.target.value })}
        aria-describedby="dispatcher-message-help"
        className="block w-full rounded-lg border border-neutral-700 bg-neutral-950 p-2" />
    </label>
    <p id="dispatcher-message-help" className="text-sm text-neutral-400">
      Use <code>{'{name}'}</code> and <code>{'{location}'}</code> to place these details. Eviddex adds them automatically if you leave the placeholders out.
    </p>
    <button type="button" className="text-sm text-amber-300" onClick={() => setDraft({ ...draft, messageTemplate: defaultDispatcherMessage })}>Reset wording to default</button>
    <div className="space-y-1 rounded-lg border border-neutral-800 bg-neutral-950 p-3 text-sm">
      <h3 className="font-semibold">Message preview</h3>
      <p className="whitespace-pre-wrap break-words">{emergencyMessage(draft.callerName, null, Date.now(), draft.messageTemplate)}</p>
      <p className="text-neutral-400">A recent location reading fills in during capture. You can copy the message from Emergency Mode.</p>
    </div>
    <p className="text-sm text-neutral-400">When supported, speech recognition during capture highlights the 911 button. Keep this screen visible to record. On iPhone, configure the phone’s separate Emergency SOS in Settings → Emergency SOS.</p>
    <div className="flex flex-wrap gap-2">
      <button type="button" className="rounded-lg bg-amber-400 px-3 py-2 text-sm font-semibold text-neutral-950" onClick={() => {
        void save({ ...draft, callerName: draft.callerName.trim(), phrase: draft.phrase.trim(), messageTemplate: draft.messageTemplate.trim() })
          .then(() => setMessage('Emergency setup saved.'))
          .catch(() => setMessage('Emergency setup could not be saved. Unlock the vault and try again.'));
      }}>Save emergency setup</button>
      <button type="button" disabled={checking} onClick={() => void prepare()} className="rounded-lg border border-neutral-700 px-3 py-2 text-sm">
        {checking ? 'Checking access…' : 'Set up device permissions'}
      </button>
    </div>
    {message && <p role="status" className="text-sm text-neutral-300">{message}</p>}
  </section>;
}
