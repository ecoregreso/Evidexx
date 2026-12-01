import type { EvidenceRecord } from '../types/evidence';

export interface DesktopBackupReceipt { owner: string; storageKey: string; packageSha256: string; mediaSha256: string; mediaBytes: number; verifiedAt: number; }
/** A legacy metadata-only flag is not a media-backup receipt. */
export function hasConfirmedCloudBackup(record: EvidenceRecord | null | undefined): boolean {
  const r=record?.cloudBackupReceipt;
  return !!(record?.cloudSynced && r && r.owner && r.mediaBytes>0 && /^[a-f0-9]{64}$/.test(r.mediaSha256) && /^[a-f0-9]{64}$/.test(r.packageSha256) &&
    r.storageKey===`users/${r.owner}/evidence/${record.id}/package_${r.packageSha256}.zip` && record.cloudStorageKey===r.storageKey);
}

export interface BackupTransport {
  owner(): string | undefined;
  put(key: string, bytes: Blob, hash: string): Promise<void>;
  read(key: string, maximum: number): Promise<Blob>;
  publish(record: EvidenceRecord, receipt: DesktopBackupReceipt): Promise<boolean>;
}
export async function digest(bytes: Blob): Promise<string> {
  const hash = await crypto.subtle.digest('SHA-256', await bytes.arrayBuffer());
  return Array.from(new Uint8Array(hash), b => b.toString(16).padStart(2, '0')).join('');
}
// ZIP's STORE method preserves exact media bytes and requires no recompression library.
function crc32(bytes: Uint8Array): number {
  let crc = 0xffffffff;
  for (const byte of bytes) { crc ^= byte; for (let n = 0; n < 8; n++) crc = (crc >>> 1) ^ (crc & 1 ? 0xedb88320 : 0); }
  return (crc ^ 0xffffffff) >>> 0;
}
export async function evidencePackage(record: EvidenceRecord): Promise<{ blob: Blob; mediaHash: string }> {
  if (!record.blobData?.size) throw new Error('Recorded media is missing. Backup remains pending.');
  if (!/^[A-Za-z0-9_-]{1,100}$/.test(record.id)) throw new Error('Invalid evidence identity.');
  const media = new Uint8Array(await record.blobData.arrayBuffer());
  const mediaHash = await digest(record.blobData);
  const { blobData, videoBlobUrl, audioBlobUrl, ...metadata } = record;
  // Backup flags are observations, not part of the original desktop seal.
  const manifest = new TextEncoder().encode(JSON.stringify({ format: 'eviddex-desktop-backup-v1', record: metadata, media: { file: 'media/recording', mimeType: record.mimeType, byteLength: media.length, sha256: mediaHash } }));
  return { blob: storedEvidenceZip([['manifest.json', manifest], ['media/recording', media]]), mediaHash };
}

export function storedEvidenceZip(files: readonly (readonly [string, Uint8Array])[]): Blob {
  const locals: Uint8Array<ArrayBuffer>[] = [], central: Uint8Array<ArrayBuffer>[] = [];
  let offset = 0;
  for (const [name, data] of files) {
    const encoded = new TextEncoder().encode(name), crc = crc32(data);
    const local = new Uint8Array(30 + encoded.length + data.length); const v = new DataView(local.buffer);
    v.setUint32(0, 0x04034b50, true); v.setUint16(4, 20, true); v.setUint32(14, crc, true); v.setUint32(18, data.length, true); v.setUint32(22, data.length, true); v.setUint16(26, encoded.length, true);
    local.set(encoded, 30); local.set(data, 30 + encoded.length); locals.push(local);
    const row = new Uint8Array(46 + encoded.length); const c = new DataView(row.buffer);
    c.setUint32(0, 0x02014b50, true); c.setUint16(4, 20, true); c.setUint16(6, 20, true); c.setUint32(16, crc, true); c.setUint32(20, data.length, true); c.setUint32(24, data.length, true); c.setUint16(28, encoded.length, true); c.setUint32(42, offset, true);
    row.set(encoded, 46); central.push(row); offset += local.length;
  }
  const size = central.reduce((n, row) => n + row.length, 0), end = new Uint8Array(22), v = new DataView(end.buffer);
  v.setUint32(0, 0x06054b50, true); v.setUint16(8, files.length, true); v.setUint16(10, files.length, true); v.setUint32(12, size, true); v.setUint32(16, offset, true);
  return new Blob([...locals, ...central, end], { type: 'application/zip' });
}
export async function confirmDesktopBackup(record: EvidenceRecord, transport: BackupTransport, requireCurrent: () => void): Promise<DesktopBackupReceipt> {
  requireCurrent(); const owner = transport.owner();
  if (!owner) throw new Error('Sign in to a permanent account before backing up recordings.');
  const check = () => { requireCurrent(); if (transport.owner() !== owner) throw new Error('Account changed; backup cancelled.'); };
  const { blob, mediaHash } = await evidencePackage(record); check();
  const hash = await digest(blob); check();
  const receipt: DesktopBackupReceipt = { owner, storageKey: `users/${owner}/evidence/${record.id}/package_${hash}.zip`, packageSha256: hash, mediaSha256: mediaHash, mediaBytes: record.blobData!.size, verifiedAt: Date.now() };
  await transport.put(receipt.storageKey, blob, hash); check();
  const downloaded = await transport.read(receipt.storageKey, blob.size + 1); check();
  if (downloaded.size !== blob.size || await digest(downloaded) !== hash) throw new Error('Cloud media readback did not match. Backup remains pending.');
  check(); if (!await transport.publish(record, receipt)) throw new Error('Cloud evidence metadata could not be confirmed. Backup remains pending.');
  check(); return receipt;
}
