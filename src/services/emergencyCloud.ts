import { doc, setDoc } from 'firebase/firestore';
import { getStorage, getMetadata, ref, uploadBytes } from 'firebase/storage';
import { app, auth, db } from '../lib/firebase';
import type { TranscriptItem } from '../types/evidence';
import { readCloudObject } from './cloudObjectRead';
import { digest, storedEvidenceZip } from './desktopEvidenceBackup';

const format = 'eviddex-web-emergency-v1';
type Piece = { index: number; sha256: string; bytes: number };
export type EmergencySnapshot = { manifestSha256: string; chunksCount: number; finished: boolean };
const mediaName = ({ index, sha256 }: Piece) => `chunk_${index}_${sha256}.mp4`;
const isHash = (value: unknown): value is string => typeof value === 'string' && /^[a-f0-9]{64}$/.test(value);
const isId = (value: string) => /^[A-Za-z0-9_-]{1,100}$/.test(value);

/** Live browser fragments are backed up as unsealed evidence. The local recorder owns final sealing. */
export class EmergencyCloudBackup {
  private readonly owner = auth.currentUser?.isAnonymous === false ? auth.currentUser.uid : undefined;
  private readonly chunks: Blob[] = [];
  private readonly pieces: Piece[] = [];
  private transcript: TranscriptItem[] = [];
  private revision = 0;
  private published = -1;
  private finished = false;
  private disposed = false;
  private pumping = false;
  private retry: ReturnType<typeof setTimeout> | undefined;
  private online = () => this.schedule(0);

  constructor(private id: string, private startedAt: number, private mimeType: string, private status: (value: string) => void) {
    if (!this.owner) status('Saved on this device. Sign in before capture for live cloud backup.');
    else if (mimeType.split(';')[0] !== 'video/mp4') status('Saved on this device. Live cloud backup needs browser MP4 recording.');
    else {
      status('Cloud backup is waiting for the first completed segment.');
      window.addEventListener('online', this.online);
    }
  }

  chunk(blob: Blob) { this.chunks.push(blob); this.changed(); }
  captions(transcript: TranscriptItem[]) { this.transcript = transcript; this.changed(); }
  finish() { this.finished = true; this.changed(); }

  dispose() {
    this.disposed = true;
    clearTimeout(this.retry);
    window.removeEventListener('online', this.online);
  }

  private changed() { this.revision++; this.schedule(); }

  private schedule(delay = 350) {
    if (!this.owner || this.mimeType.split(';')[0] !== 'video/mp4' || this.disposed || this.pumping || this.retry) return;
    if (!navigator.onLine) { this.status('Offline. Segments are saved on this device.'); return; }
    this.retry = setTimeout(() => { this.retry = undefined; void this.flush(); }, delay);
  }

  private requireOwner() {
    if (this.disposed || auth.currentUser?.uid !== this.owner) throw new Error('Cloud account changed.');
  }

  private async put(base: string, filename: string, bytes: Blob, sha256: string) {
    this.requireOwner();
    const target = ref(getStorage(app), base + filename);
    const found = await getMetadata(target).catch((error: { code?: string }) => {
      if (error.code !== 'storage/object-not-found') throw error;
      return null;
    });
    this.requireOwner();
    const metadata = found ?? (await uploadBytes(target, bytes, { contentType: bytes.type, customMetadata: { sha256 } })).metadata;
    if (metadata.size !== bytes.size || metadata.customMetadata?.sha256 !== sha256) throw new Error('Unexpected cloud object metadata.');
  }

  private async flush() {
    if (!this.owner || !this.chunks.length || this.disposed || this.pumping || this.published === this.revision) return;
    this.pumping = true;
    let retry = 350;
    try {
      this.requireOwner();
      const owner = this.owner;
      const base = `users/${owner}/evidence/${this.id}/`;
      const revision = this.revision;
      const count = this.chunks.length;
      const transcript = this.transcript;
      const finished = this.finished;
      while (this.pieces.length < count) {
        const raw = this.chunks[this.pieces.length];
        const bytes = raw.slice(0, raw.size, 'video/mp4');
        const piece = { index: this.pieces.length + 1, bytes: raw.size, sha256: await digest(bytes) };
        await this.put(base, mediaName(piece), bytes, piece.sha256);
        this.pieces.push(piece);
      }
      const manifest = new Blob([JSON.stringify({ format, id: this.id, startedAt: this.startedAt, finished, pieces: this.pieces, transcript })], { type: 'application/json' });
      const manifestSha256 = await digest(manifest);
      await this.put(base, `manifest_${manifestSha256}.json`, manifest, manifestSha256);
      this.requireOwner();
      await setDoc(doc(db, 'users', owner, 'evidence', this.id), {
        id: this.id, userId: owner, title: 'Emergency Mode', timestamp: this.startedAt, mediaType: 'video',
        emergencySnapshot: { manifestSha256, chunksCount: count, finished } satisfies EmergencySnapshot
      }, { merge: true });
      this.requireOwner();
      this.published = revision;
      this.status(`Cloud saved ${count} video and audio ${count === 1 ? 'segment' : 'segments'} and ${transcript.length} caption ${transcript.length === 1 ? 'line' : 'lines'}.`);
      if (finished && revision === this.revision) this.dispose();
    } catch {
      if (auth.currentUser?.uid !== this.owner) { this.status('Account changed. Cloud backup stopped; device evidence is retained.'); this.dispose(); }
      else if (!this.disposed) { this.status('Cloud backup is pending. Segments are saved on this device.'); retry = 15_000; }
    } finally {
      this.pumping = false;
      if (this.published !== this.revision) this.schedule(retry);
    }
  }
}

export async function downloadEmergencySnapshot(owner: string, id: string, snapshot: EmergencySnapshot) {
  if (!/^[A-Za-z0-9_-]{1,128}$/.test(owner) || !isId(id) || !isHash(snapshot.manifestSha256) ||
    !Number.isSafeInteger(snapshot.chunksCount) || snapshot.chunksCount < 1) throw new Error('Invalid emergency cloud snapshot.');
  const base = `users/${owner}/evidence/${id}/`;
  const manifest = await readCloudObject(`${base}manifest_${snapshot.manifestSha256}.json`, 16 * 1024 * 1024);
  if (await digest(manifest) !== snapshot.manifestSha256) throw new Error('Emergency manifest SHA-256 mismatch.');
  const raw = JSON.parse(await manifest.text());
  if (raw.format !== format || raw.id !== id || raw.finished !== snapshot.finished || !Array.isArray(raw.transcript) ||
    !Array.isArray(raw.pieces) || raw.pieces.length !== snapshot.chunksCount) throw new Error('Invalid emergency manifest.');
  let total = 0;
  const pieces: Uint8Array<ArrayBuffer>[] = [];
  for (const [i, piece] of (raw.pieces as Piece[]).entries()) {
    if (!piece || piece.index !== i + 1 || !isHash(piece.sha256) || !Number.isSafeInteger(piece.bytes) || piece.bytes < 1) throw new Error('Invalid emergency segment.');
    total += piece.bytes;
    if (total > 512 * 1024 * 1024) throw new Error('Emergency snapshot exceeds the browser’s download size limit.');
    const bytes = await readCloudObject(base + mediaName(piece), piece.bytes);
    if (bytes.size !== piece.bytes || await digest(bytes) !== piece.sha256) throw new Error('Emergency media segment SHA-256 mismatch.');
    pieces.push(new Uint8Array(await bytes.arrayBuffer()));
  }
  const media = new Uint8Array(total);
  let offset = 0;
  for (const piece of pieces) { media.set(piece, offset); offset += piece.length; }
  return storedEvidenceZip([['manifest.json', new Uint8Array(await manifest.arrayBuffer())], ['media/recording.mp4', media]]);
}
