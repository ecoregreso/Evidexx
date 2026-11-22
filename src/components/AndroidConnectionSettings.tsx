import { useEffect, useState } from 'react';
import { androidCall } from '../services/android';

export function AndroidConnectionSettings() {
  const [url, setUrl] = useState('');
  const [status, setStatus] = useState('');
  const [busy, setBusy] = useState(false);
  useEffect(() => { void androidCall('configGet').then(config => setUrl(config.backendUrl)); }, []);
  const save = async () => {
    setBusy(true);
    setStatus('Checking connection…');
    try {
      await androidCall('configSet', { backendUrl: url.trim() });
      const response = await fetch('/api/health');
      const health = await response.json();
      if (!response.ok || health.status !== 'ok') throw new Error('The server did not return a valid EVIDDEX health check.');
      setStatus(health.aiEnabled ? 'Connected. AI services are available.' : 'Connected. AI is not configured on this server; local recording and exports remain available.');
    } catch (error) { setStatus(error instanceof Error ? error.message : 'Unable to connect.'); }
    finally { setBusy(false); }
  };
  return <section className="p-6 rounded-2xl bg-neutral-900 border border-neutral-800 space-y-4">
    <h2 className="text-sm font-bold text-white">Android Service Connection</h2>
    <p className="text-xs text-neutral-400">Connect to your EVIDDEX server for AI chat, transcription, and reports. Recording, vault access, verification, and exports work locally.</p>
    <label className="block text-xs text-neutral-300" htmlFor="android-backend-url">EVIDDEX server URL</label>
    <input id="android-backend-url" type="url" value={url} onChange={event => setUrl(event.target.value)}
      placeholder="https://your-eviddex-server.example" autoCapitalize="none" autoCorrect="off"
      className="w-full rounded-xl bg-neutral-950 border border-neutral-800 px-3.5 py-2.5 text-sm text-white focus:outline-none focus:border-emerald-500" />
    <button type="button" onClick={save} disabled={busy} className="rounded-xl px-4 py-2.5 bg-emerald-600 text-white text-xs font-semibold disabled:opacity-50">{busy ? 'Checking…' : 'Save & Check Connection'}</button>
    {status && <p role="status" className="text-xs text-neutral-300">{status}</p>}
  </section>;
}
