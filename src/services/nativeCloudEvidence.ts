import { vaultSession } from './vaultSession';
import { collection, onSnapshot, query, where } from 'firebase/firestore';
import { readCloudObject } from './cloudObjectRead';
import { app, db, auth } from '../lib/firebase';
import { NativeManifest, sha256Bytes, verifyNativeEvidence, recoveryArtifacts } from './nativeEvidenceIntegrity';
export interface NativeCloudRecord { id: string; title: string; timestamp: number; mediaType: string; captureState: string; chunksCount: number; manifestStorageKey: string; manifestSha256: string; cloudStorageKey?: string; packageSha256?: string; blockHash?: string; }
export interface DownloadedNativeRecord { key: string; uid: string; index: NativeCloudRecord; manifest: NativeManifest; media: Blob[]; originals?: Blob[]; sealed: boolean; savedLocally?: boolean; }
export function watchNativeCloud(uid: string, next: (records: NativeCloudRecord[]) => void, failed: (error: Error) => void) {
  const lease = vaultSession.lease(); checkOwner(uid);
  return onSnapshot(query(collection(db, 'users', uid, 'evidence'), where('userId', '==', uid)), snap => { if (!vaultSession.current(lease) || auth.currentUser?.uid !== uid) return; next(snap.docs.filter(d => d.data().schema === 'eviddex-native-v2').map(d => ({ ...d.data(), id: d.id }) as NativeCloudRecord).sort((a, b) => b.timestamp - a.timestamp)); }, failed);
}
function checkOwner(uid: string, lease = vaultSession.lease()) { vaultSession.require(lease); if (auth.currentUser?.uid !== uid || auth.currentUser.isAnonymous) throw new Error('Sign in to the original evidence account.'); }
function checkPath(uid: string, id: string, path: string) {
  if (!/^[a-zA-Z0-9_-]{1,100}$/.test(id) || !path.startsWith(`users/${uid}/evidence/${id}/`) || path.slice(`users/${uid}/evidence/${id}/`.length).includes('/')) throw new Error('Invalid cloud evidence location.');
}
async function localDB(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open('eviddex-native-cloud-cache', 1);
    request.onupgradeneeded = () => request.result.createObjectStore('records', { keyPath: 'key' });
    request.onsuccess = () => resolve(request.result); request.onerror = () => reject(request.error);
  });
}
async function saveLocal(record: DownloadedNativeRecord, lease: number) {
  const local = await localDB();
  try { checkOwner(record.uid, lease); await new Promise<void>((resolve, reject) => { const tx = local.transaction('records', 'readwrite'); const unsubscribe = vaultSession.subscribe(() => { if (!vaultSession.current(lease)) { try { tx.abort(); } catch {} } }); tx.objectStore('records').put(record); tx.oncomplete = () => { unsubscribe(); try { checkOwner(record.uid, lease); resolve(); } catch(e) { reject(e); } }; tx.onabort = () => { unsubscribe(); reject(tx.error || new Error('Vault locked before cache write completed.')); }; tx.onerror = () => { unsubscribe(); reject(tx.error); }; }); }
  finally { local.close(); }
}
export async function localNativeRecords(uid: string): Promise<DownloadedNativeRecord[]> {
  const lease = vaultSession.lease(); checkOwner(uid, lease);
  const local = await localDB();
  try { checkOwner(uid, lease); return await new Promise((resolve, reject) => { const request = local.transaction('records').objectStore('records').getAll(); request.onsuccess = () => { try { checkOwner(uid, lease); resolve(request.result.filter(r => r.uid === uid)); } catch(e) { reject(e); } }; request.onerror = () => reject(request.error); }); }
  finally { local.close(); }
}
export async function downloadNativeEvidence(uid: string, index: NativeCloudRecord, progress: (message: string) => void): Promise<DownloadedNativeRecord> {
  const lease = vaultSession.lease(); checkOwner(uid, lease); checkPath(uid, index.id, index.manifestStorageKey);

  const manifestBytes = new Uint8Array(await (await readCloudObject(index.manifestStorageKey,32*1024*1024)).arrayBuffer());
  if (await sha256Bytes(manifestBytes) !== index.manifestSha256) throw new Error('Integrity check failed: cloud manifest hash.');
  const manifest: NativeManifest = JSON.parse(new TextDecoder().decode(manifestBytes));
  if (manifest.incidentId !== index.id) throw new Error('Cloud record identity mismatch.');
  const media: Blob[] = []; const originals: Blob[] = [];
  const verification = await verifyNativeEvidence(manifest, async chunk => {
    checkOwner(uid, lease);
    const extension = manifest.mediaType === 'VIDEO' ? 'mp4' : 'wav';
    if (!/^[a-f0-9]{64}$/.test(chunk.chunkContentHash)) throw new Error('Invalid media hash.');
    progress(`Downloading and checking segment ${chunk.chunkIndex + 1} of ${manifest.chunks.length}…`);
    const path = `users/${uid}/evidence/${index.id}/chunk_${chunk.chunkIndex}_${chunk.chunkContentHash}.${extension}`;
    const blob = await readCloudObject(path,chunk.byteLength+1); media.push(blob);
    return new Uint8Array(await blob.arrayBuffer());
  }, async row => {
    checkOwner(uid, lease);
    const sourceIndex = row.sourceFile.slice('audio_chunk_'.length, -4);
    const blob = await readCloudObject(`users/${uid}/evidence/${index.id}/chunk_${sourceIndex}_${row.sourceHash}.wav`,row.sourceBytes+1);
    originals.push(blob); return new Uint8Array(await blob.arrayBuffer());
  });
  if ((index.captureState === 'sealed') !== verification.sealed) throw new Error('Cloud index and manifest disagree about the seal.');
  if (verification.sealed && manifest.seal.blockHash !== index.blockHash) throw new Error('Cloud index does not match the downloaded seal.');
  checkOwner(uid, lease);
  const record: DownloadedNativeRecord = { key: `${uid}:${index.id}`, uid, index, manifest, media, originals, sealed: verification.sealed };
  try { await saveLocal(record, lease); record.savedLocally = true; } catch { record.savedLocally = false; }
  checkOwner(uid, lease); return record;
}
export async function verifyDownloadedNative(record: DownloadedNativeRecord) {
  const rows = recoveryArtifacts(record.manifest);
  const result = await verifyNativeEvidence(record.manifest, async chunk => new Uint8Array(await record.media[chunk.chunkIndex].arrayBuffer()), async row => {
    const blob = record.originals?.[rows.findIndex(r => r.sourceHash === row.sourceHash)]; if (!blob) throw new Error('Retained recovery original is missing from the desktop copy. Reopen the cloud recording.');
    return new Uint8Array(await blob.arrayBuffer());
  });
  if (result.sealed !== record.sealed || (record.index.captureState === 'sealed') !== result.sealed || (result.sealed && record.manifest.seal.blockHash !== record.index.blockHash)) throw new Error('Desktop copy no longer matches its saved seal.');
  return result;
}
export async function downloadNativePackage(uid: string, index: NativeCloudRecord): Promise<Blob> {
  const lease = vaultSession.lease(); checkOwner(uid, lease);
  if (!index.cloudStorageKey || !index.packageSha256) throw new Error('The complete package is available after sealing.');
  checkPath(uid, index.id, index.cloudStorageKey);
  const blob = await readCloudObject(index.cloudStorageKey);
  if (await sha256Bytes(new Uint8Array(await blob.arrayBuffer())) !== index.packageSha256) throw new Error('Downloaded package hash mismatch.');
  checkOwner(uid, lease); return blob;
}
