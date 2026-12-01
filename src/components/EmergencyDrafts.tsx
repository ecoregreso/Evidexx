import { useEffect, useState } from 'react';
import { dbService, type EmergencyDraft } from '../services/db';
import { digest, storedEvidenceZip } from '../services/desktopEvidenceBackup';
import { vaultMediaUrl, vaultSession } from '../services/vaultSession';

export function EmergencyDrafts({ sealedIds }: { sealedIds: string[] }) {
  const [drafts, setDrafts] = useState<EmergencyDraft[]>([]);
  const [message, setMessage] = useState('');
  useEffect(() => {
    const lease = vaultSession.lease();
    let current = true;
    dbService.getEmergencyDrafts().then(drafts => {
      if (current && vaultSession.current(lease)) setDrafts(drafts);
    }).catch(() => { if (current && vaultSession.current(lease)) setMessage('Could not read the emergency draft index.'); });
    return () => { current = false; };
  }, []);

  async function download(draft: EmergencyDraft) {
    const lease = vaultSession.lease();
    try {
      const chunks = await dbService.getLiveChunks(draft.id);
      vaultSession.require(lease);
      const mimeType = draft.mimeType.split(';')[0];
      const media = new Blob(chunks.map(chunk => chunk.blob), { type: mimeType });
      if (!media.size && !draft.transcript.length) { setMessage('This attempt has no committed media or captions.'); return; }
      const manifest = new TextEncoder().encode(JSON.stringify({ ...draft, mediaBytes: media.size,
        mediaSha256: media.size ? await digest(media) : null, captureState: 'partial', sealed: false }));
      const files: [string, Uint8Array][] = [['manifest.json', manifest]];
      if (media.size) files.push([mimeType === 'video/mp4' ? 'media/recording.mp4' : 'media/recording.webm', new Uint8Array(await media.arrayBuffer())]);
      vaultSession.require(lease);
      const url = vaultMediaUrl(storedEvidenceZip(files), lease);
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = `EVIDDEX_${draft.id}_partial.zip`;
      anchor.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
      setMessage('Downloaded committed material as an unsealed record.');
    } catch (error) {
      if (vaultSession.current(lease)) setMessage(error instanceof Error ? error.message : 'Emergency draft could not be downloaded.');
    }
  }

  const pending = drafts.filter(draft => !sealedIds.includes(draft.id));
  if (!pending.length && !message) return null;
  return <section className="space-y-3 rounded-xl border border-amber-500/30 bg-neutral-950 p-5">
    <h2 className="font-semibold">Local emergency drafts</h2>
    <p className="text-sm text-neutral-400">Download the portions the browser committed before capture stopped. Drafts are unsealed.</p>
    {pending.map(draft => <div key={draft.id} className="flex flex-wrap items-center justify-between gap-2">
      <span>{new Date(draft.startedAt).toLocaleString()}</span>
      <button type="button" className="rounded border border-neutral-700 px-3 py-2" onClick={() => void download(draft)}>Download local draft</button>
    </div>)}
    {message && <p role="status">{message}</p>}
  </section>;
}
