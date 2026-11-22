import { vaultSession, vaultMediaUrl } from '../services/vaultSession';
import React, { useEffect, useRef, useState } from 'react';
import { onAuthStateChanged, User } from 'firebase/auth';
import { auth } from '../lib/firebase';
import { Cloud, Download, ShieldCheck } from 'lucide-react';
import { watchNativeCloud, localNativeRecords, downloadNativeEvidence, downloadNativePackage, verifyDownloadedNative, NativeCloudRecord, DownloadedNativeRecord } from '../services/nativeCloudEvidence';
import { CALL_CAPTURE_PREFIX, parseCallCaptureMetadata } from '../services/callCaptureMetadata';
import { readableNativeEvents } from '../services/nativeEvidenceEvents';

function readableTime(timestamp: number) {
  const value = new Date(timestamp);
  return Number.isNaN(value.getTime()) ? `Unix milliseconds: ${timestamp}` : value.toLocaleString();
}

function NativeCallContext({ record }: { record: DownloadedNativeRecord }) {
  const raw = record.manifest.officerOrSubjectInfo;
  const call = parseCallCaptureMetadata(raw);
  if (!call) return typeof raw === 'string' && raw.startsWith(CALL_CAPTURE_PREFIX)
    ? <p className="text-sm text-amber-300" data-testid="cloud-call-context-unreadable">Stored call context is unreadable or unsupported. Original metadata is retained in the evidence package.</p>
    : null;
  return <section className="rounded-lg border border-neutral-800 p-4 space-y-2" data-testid="cloud-call-context">
    <h4 className="text-sm font-semibold text-emerald-300">Saved call context</h4>
    <p className="text-xs text-neutral-400">{record.sealed && record.manifest.seal?.sealVersion === 2 ? 'Protected by the verified recording seal.' : record.sealed ? 'Legacy seal: captured context is not authenticated.' : 'Captured context; the final recording seal is pending.'}</p>
    <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-2 text-sm text-neutral-300">
      <dt>Source</dt><dd>Microphone / speakerphone sound; capture of both parties is unverified.</dd>
      <dt>Caller name</dt><dd>{call.callerName.trim() ? call.callerName : 'Not provided'} · user provided</dd>
      <dt>Caller number</dt><dd>{call.callerNumber.trim() ? call.callerNumber : 'Not provided'} · user provided</dd>
      <dt>Direction</dt><dd>{call.direction[0] + call.direction.slice(1).toLowerCase()} · user provided</dd>
      <dt>Consent</dt><dd>User affirmation recorded; consent and participant identity are unverified.</dd>
      {call.consentAffirmedAtMs > 0 && <><dt>Affirmed</dt><dd>{readableTime(call.consentAffirmedAtMs)}</dd></>}
      <dt>Audible notice</dt><dd>{call.noticeRequested ? 'Requested' : 'Not requested'}. Remote audibility is unverified; any playback events appear in the evidence log.</dd>
    </dl>
  </section>;
}

export function NativeCloudVault() {
  const [user, setUser] = useState<User | null>(auth.currentUser);
  const [records, setRecords] = useState<NativeCloudRecord[]>([]);
  const [local, setLocal] = useState<DownloadedNativeRecord[]>([]);
  const [selected, setSelected] = useState<DownloadedNativeRecord | null>(null);
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  const [urls, setUrls] = useState<string[]>([]);
  const [segment, setSegment] = useState(0);
  const player = useRef<HTMLVideoElement>(null);
  const resumeOnLoad = useRef(false);
  const [playbackMessage, setPlaybackMessage] = useState('');
  const generation = useRef(0);
  const accountId = useRef(user?.uid);
  useEffect(() => onAuthStateChanged(auth, user => {
    if (accountId.current !== user?.uid) { generation.current++; accountId.current = user?.uid; }
    setUser(user);
  }), []);
  useEffect(() => {
    const token = ++generation.current;
    setSelected(null); setRecords([]); setLocal([]); setMessage(''); setBusy(false);
    if (!vaultSession.snapshot().unlocked || !user || user.isAnonymous) return;
    const lease = vaultSession.lease();
    localNativeRecords(user.uid).then(value => { if (generation.current === token) setLocal(value); }).catch(() => {});
    const stop = watchNativeCloud(user.uid, value => { if (generation.current === token) setRecords(value); }, error => { if (generation.current === token) setMessage(`Cloud unavailable: ${error.message}. Saved desktop copies remain available.`); });
    return () => { ++generation.current; stop(); player.current?.pause(); }; 
  }, [user?.uid]);
  useEffect(() => {
    resumeOnLoad.current = false; setPlaybackMessage('');
    const next = selected?.media.map(blob => vaultMediaUrl(blob)) || []; setUrls(next); setSegment(0);
    return () => next.forEach(url => URL.revokeObjectURL(url));
  }, [selected]);
  const all = [...records, ...local.filter(r => !records.some(c => c.id === r.index.id)).map(r => r.index)];
  const evidenceEvents = readableNativeEvents(selected?.manifest.bookmarks);
  async function open(index: NativeCloudRecord, saved = false) {
    if (!user || !vaultSession.snapshot().unlocked) return;
    const lease = vaultSession.lease();
    const token = generation.current;
    setBusy(true); setMessage('Checking evidence…');
    try {
      const cached = saved ? local.find(r => r.index.id === index.id) : null;
      const record = cached || await downloadNativeEvidence(user.uid, index, value => { if (token === generation.current) setMessage(value); });
      if (cached) await verifyDownloadedNative(cached);
      if (token !== generation.current || !vaultSession.current(lease) || auth.currentUser?.uid !== user.uid) return;
      setSelected(record);
      setMessage(record.sealed && record.manifest.seal?.sealVersion === 1 ? "Original media seal verified. Legacy transcript and captured metadata are not authenticated by that seal." : record.sealed ? `Integrity verified: media, transcript, bookmarks and seal.${record.savedLocally === false ? ' Desktop storage is full; this copy is available until you close the page.' : ' Saved on this desktop.'}` : 'Captured segments checked. Recording is unfinished; no final seal exists yet.');
      const savedRecords = await localNativeRecords(user.uid);
      if (token === generation.current) setLocal(savedRecords);
    } catch (error) { if (token === generation.current) setMessage(error instanceof Error ? error.message : 'Cloud evidence could not be opened.'); }
    finally { if (token === generation.current) setBusy(false); }
  }
  async function exportPackage(index: NativeCloudRecord) {
    if (!user || !vaultSession.snapshot().unlocked) return;
    const lease = vaultSession.lease();
    const token = generation.current;
    setBusy(true);
    try {
      const blob = await downloadNativePackage(user.uid, index);
      if (token !== generation.current || !vaultSession.current(lease) || auth.currentUser?.uid !== user.uid) return;
      const url = vaultMediaUrl(blob); const link = document.createElement('a'); link.href = url; link.download = `EVIDDEX-${index.id}.zip`; link.click(); setTimeout(() => URL.revokeObjectURL(url), 60000);
    } catch (error) { if (token === generation.current) setMessage(error instanceof Error ? error.message : 'Download failed.'); }
    finally { if (token === generation.current) setBusy(false); }
  }
  if (!vaultSession.snapshot().unlocked) return null;
  return <section data-testid="native-cloud-vault" className="rounded-xl border border-neutral-800 bg-neutral-950 p-5 space-y-4">
    <div className="flex items-center gap-2"><Cloud className="text-emerald-400" size={20}/><h2 className="font-semibold text-white">Android cloud evidence</h2></div>
    <p className="text-sm text-neutral-400">{!user || user.isAnonymous ? 'Sign in with the same permanent account used on Android to open your cloud evidence.' : `Signed in as ${user.email}. Recording updates appear here as segments reach cloud storage.`}</p>
    {user && !user.isAnonymous && all.length === 0 && <p className="text-sm text-neutral-500">No Android evidence has reached this account yet.</p>}
    <div className="grid gap-3 sm:grid-cols-2">{all.map(record => <article key={record.id} className="rounded-lg border border-neutral-800 p-4 space-y-2" data-testid={`cloud-record-${record.id}`}>
      <h3 className="text-white font-medium">{record.title}</h3><p className="text-xs text-neutral-400">{record.captureState === 'sealed' ? 'Sealed' : record.captureState === 'recording' ? 'Recording in progress' : 'Needs recovery on Android'} · {record.chunksCount} segments</p>
      <div className="flex flex-wrap gap-2"><button disabled={busy} onClick={() => open(record)} className="px-3 py-2 rounded bg-emerald-600 text-white text-sm disabled:opacity-40">Open & verify</button>
      {local.some(r => r.index.id === record.id) && <button disabled={busy} onClick={() => open(record, true)} className="px-3 py-2 rounded border border-neutral-700 text-sm">Open desktop copy</button>}
      {record.cloudStorageKey && <button aria-label={`Download ${record.title}`} disabled={busy} onClick={() => exportPackage(record)} className="px-3 py-2 rounded border border-neutral-700"><Download size={16}/></button>}</div>
    </article>)}</div>
    {message && <p role="status" data-testid="cloud-evidence-status" className="text-sm text-neutral-300">{message}</p>}
    {selected && <div className="border-t border-neutral-800 pt-4 space-y-3" data-testid="cloud-evidence-detail">
      <h3 className="text-white font-medium flex gap-2 items-center">{selected.sealed && <ShieldCheck size={18} className="text-emerald-400"/>}{selected.index.title}</h3>
      <NativeCallContext record={selected}/>
      {urls.length > 0 && <video data-vault-media ref={player} src={urls[segment]} controls onCanPlay={event => { if (resumeOnLoad.current) { resumeOnLoad.current = false; void event.currentTarget.play().catch(() => setPlaybackMessage('Press Play to continue the next segment.')); } }} onEnded={() => { if (segment + 1 < urls.length) { resumeOnLoad.current = true; setSegment(segment + 1); } }} className={`w-full ${selected.manifest.mediaType === 'VIDEO' ? 'max-h-96' : 'h-16'} bg-black rounded`} data-testid="cloud-media-player"/>}
      {urls.length > 1 && <label className="text-sm text-neutral-400">Segment <select aria-label="Evidence segment" value={segment} onChange={e => { resumeOnLoad.current = player.current?.paused === false; setPlaybackMessage(''); setSegment(Number(e.target.value)); }} className="bg-neutral-900 p-2 ml-2">{urls.map((_, i) => <option key={i} value={i}>{i + 1} of {urls.length}</option>)}</select></label>}
      {playbackMessage && <p role="status" className="text-sm text-neutral-400">{playbackMessage}</p>}
      {(evidenceEvents.events.length > 0 || evidenceEvents.invalidCount > 0) && <section className="space-y-2" data-testid="cloud-evidence-bookmarks">
        <h4 className="text-sm font-semibold text-neutral-300">Bookmarked events</h4>
        <ol className="space-y-2 text-sm text-neutral-300">{evidenceEvents.events.map(bookmark => <li key={bookmark.key} className="rounded border border-neutral-800 p-3">
          <span className="text-emerald-300">{bookmark.elapsedLabel}</span>{' '}<strong>{bookmark.tag}</strong>
          {bookmark.notes && <p className="mt-1 whitespace-pre-wrap text-neutral-400">{bookmark.notes}</p>}
        </li>)}</ol>
        {evidenceEvents.invalidCount > 0 && <p className="text-sm text-amber-300" data-testid="cloud-evidence-events-unreadable">{evidenceEvents.invalidCount} bookmark event{evidenceEvents.invalidCount === 1 ? '' : 's'} could not be displayed because the saved values are invalid. Original metadata is retained in the evidence package.</p>}
      </section>}
      <h4 className="text-sm font-semibold text-neutral-300">Complete speech and evidence log</h4><pre className="whitespace-pre-wrap max-h-96 overflow-auto text-sm text-neutral-300" data-testid="cloud-transcript">{selected.manifest.transcript}</pre>
    </div>}
  </section>;
}
