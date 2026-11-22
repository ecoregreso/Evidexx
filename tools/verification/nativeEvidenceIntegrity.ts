/** Verification of the native app's version-2 media/metadata seal, without changing its format. */
export const sha256Bytes = async (bytes: Uint8Array): Promise<string> =>
  Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', bytes as Uint8Array<ArrayBuffer>)), b => b.toString(16).padStart(2, '0')).join('');
const encode = (s: string) => new TextEncoder().encode(s);
export const sha256Text = (s: string) => sha256Bytes(encode(s));
const fields = (values: unknown[]) => values.map(v => { const s = String(v); return `${encode(s).length}:${s}`; }).join('');
function requireEvidence(ok: unknown, message: string): asserts ok { if (!ok) throw new Error(`Integrity check failed: ${message}`); }
export interface NativeManifest { [key: string]: any; chunks: any[]; bookmarks: any[]; transcript: string; }
function parseFields(payload: string): string[] {
  const bytes = encode(payload), result: string[] = []; let position = 0;
  while (position < bytes.length) {
    let colon = position; while (colon < bytes.length && bytes[colon] !== 58) colon++;
    const sizeText = new TextDecoder().decode(bytes.slice(position, colon));
    requireEvidence(/^\d+$/.test(sizeText), 'invalid canonical field length');
    const size = Number(sizeText); requireEvidence(Number.isSafeInteger(size) && colon + 1 + size <= bytes.length, 'truncated canonical metadata');
    result.push(new TextDecoder('utf-8', { fatal: true }).decode(bytes.slice(colon + 1, colon + 1 + size)));
    position = colon + 1 + size;
  }
  return result;
}
export async function verifyNativeEvidence(m: NativeManifest, loadChunk: (chunk: any) => Promise<Uint8Array>): Promise<{ sealed: boolean; verifiedChunks: number }> {
  requireEvidence(m && Array.isArray(m.chunks) && Array.isArray(m.bookmarks), 'invalid manifest');
  requireEvidence(m.chunks.length === m.totalChunks, 'chunk count');
  const genesis = await sha256Text('EVIDDEX_FORENSIC_GENESIS_ROOT_V1');
  requireEvidence(m.genesisHash === genesis, 'genesis hash');
  let previous = genesis, bytes = 0; const leaves: string[] = [];
  for (const [index, c] of m.chunks.entries()) {
    requireEvidence(c.chunkIndex === index && Number.isSafeInteger(c.byteLength) && c.byteLength > 0, 'media sequence or size');
    const media = await loadChunk(c);
    requireEvidence(media.length === c.byteLength && await sha256Bytes(media) === c.chunkContentHash, `recorded media segment ${index + 1}`);
    requireEvidence(c.prevChainHash === previous, 'previous media hash');
    const chain = await sha256Text(`${previous}:${index}:${c.byteLength}:${c.chunkContentHash}`);
    requireEvidence(chain === c.chainedHash, 'media hash chain');
    previous = chain; bytes += media.length; leaves.push(c.chunkContentHash);
  }
  requireEvidence(bytes === m.totalSizeBytes && previous === m.finalChainHash, 'media totals');
  if (!m.isSealed) return { sealed: false, verifiedChunks: m.chunks.length };
  const seal = m.seal;
  requireEvidence(seal?.sealVersion === 2 && typeof m.canonicalMetadata === 'string', 'unsupported or missing seal');
  const tokens = parseFields(m.canonicalMetadata);
  const expected: unknown[] = ['EVIDDEX_METADATA_V2', m.incidentId, m.caseNumber, m.title, m.timestamp,
    m.mediaType, m.durationMs, m.totalChunks, m.totalSizeBytes, m.genesisHash, m.finalChainHash,
    m.merkleRoot, m.isSealed, m.latitude, m.longitude, m.altitude, m.locationDescription, m.officerOrSubjectInfo, m.transcript, m.isDecoy];
  for (const c of m.chunks) expected.push('CHUNK', c.chunkId, m.incidentId, c.chunkIndex, c.byteLength, c.durationMs, c.timestamp, c.chunkContentHash, c.prevChainHash, c.chainedHash, c.latitude, c.longitude, c.motionIntensity, c.orientationDegrees);
  for (const b of m.bookmarks) {
    const start = expected.length;
    expected.push('BOOKMARK', b.bookmarkId, m.incidentId, b.timestampMs, b.elapsedDurationMs, b.tag, b.notes, b.latitude, b.longitude, b.bookmarkHash);
    // Java and JS format doubles differently; use the validated original canonical fields.
    const canonicalBookmark = ['EVIDDEX_BOOKMARK_V2', ...tokens.slice(start + 1, start + 9)];
    requireEvidence(await sha256Text(fields(canonicalBookmark)) === b.bookmarkHash, 'bookmark hash');
    leaves.push(b.bookmarkHash);
  }
  requireEvidence(expected.length === tokens.length, 'metadata fields');
  for (const [i, value] of expected.entries()) {
    requireEvidence(value !== undefined && (typeof value === 'number' ? Number.isFinite(value) && Number(tokens[i]) === value : String(value) === tokens[i]), `metadata field ${i}`);
  }
  requireEvidence(await sha256Text(m.canonicalMetadata) === seal.metadataHash, 'transcript or captured metadata');
  let level = leaves;
  if (level.length === 1) level = [await sha256Text(`SINGLE_LEAF:${level[0]}`)];
  while (level.length > 1) { const next = []; for (let i = 0; i < level.length; i += 2) next.push(await sha256Text(`${level[i]}:${level[i + 1] || level[i]}`)); level = next; }
  requireEvidence(level[0] === m.merkleRoot && seal.merkleRoot === m.merkleRoot, 'Merkle root');
  requireEvidence(seal.incidentId === m.incidentId && seal.caseNumber === m.caseNumber && seal.byteSize === m.totalSizeBytes && seal.chunkCount === m.totalChunks, 'seal totals');
  requireEvidence(await sha256Text(fields(['EVIDDEX_LEDGER_V2', seal.prevBlockHash, seal.incidentId, seal.caseNumber, seal.timestamp, seal.merkleRoot, seal.byteSize, seal.chunkCount, seal.metadataHash])) === seal.blockHash, 'seal hash');
  return { sealed: true, verifiedChunks: m.chunks.length };
}
