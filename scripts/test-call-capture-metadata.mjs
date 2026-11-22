import assert from 'node:assert/strict';
import { webcrypto } from 'node:crypto';
import { CALL_CAPTURE_MODE, CALL_CAPTURE_PREFIX, parseCallCaptureMetadata } from '../src/services/callCaptureMetadata.ts';
import { sha256Bytes, sha256Text, verifyNativeEvidence } from '../src/services/nativeEvidenceIntegrity.ts';
import { readableNativeEvents } from '../src/services/nativeEvidenceEvents.ts';

globalThis.crypto ??= webcrypto;
const metadata = {
  callerName: 'María Example', callerNumber: '+1 555 0100', direction: 'INCOMING',
  consentAffirmed: true, noticeRequested: true, consentAffirmedAtMs: 1791850000000,
  captureMode: CALL_CAPTURE_MODE,
};
const encode = value => CALL_CAPTURE_PREFIX + JSON.stringify(value);
let assertions = 0;
function check(condition, message) { assert.ok(condition, message); assertions++; }
function rejectsMetadata(value, message) { check(parseCallCaptureMetadata(value) === null, message); }
assert.deepEqual(parseCallCaptureMetadata(encode(metadata)), metadata); assertions++;
for (const direction of ['INCOMING', 'OUTGOING', 'UNKNOWN']) {
  check(parseCallCaptureMetadata(encode({ ...metadata, direction }))?.direction === direction, `Supported direction ${direction}`);
}
check(parseCallCaptureMetadata(encode({ ...metadata, callerName: 'x'.repeat(200), callerNumber: '9'.repeat(64) })) !== null, 'Maximum caller lengths remain supported');
check(parseCallCaptureMetadata(encode({ ...metadata, noticeRequested: false, consentAffirmedAtMs: 0 })) !== null, 'Explicit notice opt-out and draft timestamp are understood');
rejectsMetadata('Officer/subject legacy text', 'Legacy text stays uninterpreted');
rejectsMetadata(null, 'Missing metadata stays uninterpreted');
rejectsMetadata('EVIDDEX_CALL_V2\n' + JSON.stringify(metadata), 'Future versions stay uninterpreted');
rejectsMetadata(CALL_CAPTURE_PREFIX + '{', 'Malformed JSON is rejected');
rejectsMetadata(encode(metadata) + '{}', 'Trailing JSON is rejected');
rejectsMetadata(CALL_CAPTURE_PREFIX + JSON.stringify([metadata]), 'An array is not call context');
for (const [field, value] of [
  ['captureMode', 'VOICE_CALL'], ['direction', 'FAKE'], ['callerName', 'x'.repeat(201)],
  ['callerNumber', '9'.repeat(65)], ['callerName', 'Name\nForged log'],
  ['callerNumber', '\u202e555'], ['callerName', 5], ['consentAffirmed', false],
  ['consentAffirmed', 'true'], ['noticeRequested', 'true'], ['consentAffirmedAtMs', -1],
  ['consentAffirmedAtMs', 1.5], ['consentAffirmedAtMs', Number.MAX_SAFE_INTEGER + 1],
]) rejectsMetadata(encode({ ...metadata, [field]: value }), `Invalid ${field}: ${String(value).slice(0, 40)}`);
rejectsMetadata(encode({ ...metadata, newUnspecifiedField: true }), 'Unknown fields are rejected');
const missing = { ...metadata }; delete missing.callerNumber;
rejectsMetadata(encode(missing), 'Missing required fields are rejected');
rejectsMetadata(CALL_CAPTURE_PREFIX + ' '.repeat(4096) + JSON.stringify(metadata), 'Oversized metadata is rejected');

// A pending manifest's media can verify without a final metadata seal. Malformed
// bookmark JSON must not become a React child or hide valid neighboring events.
const event = { bookmarkId: 'test-event', tag: 'LOCAL_NOTICE_REQUESTED',
  notes: 'Remote audibility remains unverified.', elapsedDurationMs: 65000 };
const eventResult = readableNativeEvents([event, { ...event, tag: { fake: true } },
  { ...event, notes: ['invalid'] }, null, [], { ...event, elapsedDurationMs: -1 },
  { ...event, elapsedDurationMs: 0.5 }, { ...event, elapsedDurationMs: Number.MAX_SAFE_INTEGER + 1 },
  { ...event, bookmarkId: '' }, { ...event, bookmarkId: 'other', tag: '', notes: '', elapsedDurationMs: 0 }]);
assert.deepEqual(eventResult, { events: [
  { key: 'test-event-0', tag: event.tag, notes: event.notes, elapsedLabel: '+1:05' },
  { key: 'other-9', tag: 'Bookmark', notes: '', elapsedLabel: '+0:00' },
], invalidCount: 8 }); assertions++;
assert.deepEqual(readableNativeEvents(undefined), { events: [], invalidCount: 0 }); assertions++;
assert.deepEqual(readableNativeEvents({ invalid: true }), { events: [], invalidCount: 1 }); assertions++;
check(event.tag === 'LOCAL_NOTICE_REQUESTED' && event.notes === 'Remote audibility remains unverified.', 'Formatter preserves the original evidence object');

// A deterministic V2 fixture uses the native canonical field order. It has no new
// schema or new verifier: every integrity assertion runs the desktop production verifier.
const canonical = values => values.map(value => {
  const text = String(value); return `${new TextEncoder().encode(text).length}:${text}`;
}).join('');
const bytes = new TextEncoder().encode('test-only recorded media bytes');
const genesis = await sha256Text('EVIDDEX_FORENSIC_GENESIS_ROOT_V1');
const contentHash = await sha256Bytes(bytes);
const chain = await sha256Text(`${genesis}:0:${bytes.length}:${contentHash}`);
const chunk = {
  chunkId: 'test-call-chunk', chunkIndex: 0, byteLength: bytes.length, durationMs: 5000,
  timestamp: metadata.consentAffirmedAtMs, chunkContentHash: contentHash,
  prevChainHash: genesis, chainedHash: chain, latitude: 0, longitude: 0,
  motionIntensity: 0, orientationDegrees: 0,
};
const manifest = {
  incidentId: 'test-call-context', caseNumber: 'CALL-TEST', title: 'Call microphone capture test',
  timestamp: metadata.consentAffirmedAtMs, mediaType: 'AUDIO', durationMs: 5000,
  totalChunks: 1, totalSizeBytes: bytes.length, genesisHash: genesis, finalChainHash: chain,
  merkleRoot: await sha256Text(`SINGLE_LEAF:${contentHash}`), isSealed: true,
  latitude: 0, longitude: 0, altitude: 0, locationDescription: '',
  officerOrSubjectInfo: encode(metadata), transcript: 'Speaker 1 [English]: Test fixture speech.',
  isDecoy: false, chunks: [chunk], bookmarks: [],
};
function metadataBody(m) {
  return canonical(['EVIDDEX_METADATA_V2', m.incidentId, m.caseNumber, m.title, m.timestamp,
    m.mediaType, m.durationMs, m.totalChunks, m.totalSizeBytes, m.genesisHash, m.finalChainHash,
    m.merkleRoot, m.isSealed, '0.0', '0.0', '0.0', m.locationDescription,
    m.officerOrSubjectInfo, m.transcript, m.isDecoy,
    'CHUNK', chunk.chunkId, m.incidentId, chunk.chunkIndex, chunk.byteLength, chunk.durationMs,
    chunk.timestamp, chunk.chunkContentHash, chunk.prevChainHash, chunk.chainedHash,
    '0.0', '0.0', '0.0', '0.0']);
}
manifest.canonicalMetadata = metadataBody(manifest);
manifest.seal = {
  sealVersion: 2, prevBlockHash: genesis, incidentId: manifest.incidentId,
  caseNumber: manifest.caseNumber, timestamp: metadata.consentAffirmedAtMs + 5000,
  merkleRoot: manifest.merkleRoot, byteSize: bytes.length, chunkCount: 1,
  metadataHash: await sha256Text(manifest.canonicalMetadata),
};
manifest.seal.blockHash = await sha256Text(canonical(['EVIDDEX_LEDGER_V2', manifest.seal.prevBlockHash,
  manifest.seal.incidentId, manifest.seal.caseNumber, manifest.seal.timestamp,
  manifest.seal.merkleRoot, manifest.seal.byteSize, manifest.seal.chunkCount, manifest.seal.metadataHash]));
assert.deepEqual(await verifyNativeEvidence(manifest, async () => bytes), { sealed: true, verifiedChunks: 1 }); assertions++;
const unfinished = structuredClone(manifest);
unfinished.isSealed = false;
unfinished.bookmarks = [event, { ...event, notes: { malformedPendingValue: true } }];
assert.deepEqual(await verifyNativeEvidence(unfinished, async () => bytes), { sealed: false, verifiedChunks: 1 }); assertions++;
check(readableNativeEvents(unfinished.bookmarks).events.length === 1 && readableNativeEvents(unfinished.bookmarks).invalidCount === 1,
  'A media-verified unfinished record keeps its valid event and safely reports malformed neighboring JSON');
for (const [field, value] of [
  ['callerName', 'Changed caller'], ['callerNumber', '+1 555 9999'], ['direction', 'OUTGOING'],
  ['consentAffirmed', false], ['noticeRequested', false], ['consentAffirmedAtMs', metadata.consentAffirmedAtMs + 1],
  ['captureMode', 'VOICE_CALL'],
]) {
  const altered = structuredClone(manifest);
  altered.officerOrSubjectInfo = encode({ ...metadata, [field]: value });
  await assert.rejects(verifyNativeEvidence(altered, async () => bytes), /Integrity check failed/); assertions++;
}
const alteredCanonical = structuredClone(manifest);
alteredCanonical.officerOrSubjectInfo = encode({ ...metadata, callerName: 'Changed caller' });
alteredCanonical.canonicalMetadata = metadataBody(alteredCanonical);
alteredCanonical.seal.metadataHash = await sha256Text(alteredCanonical.canonicalMetadata);
await assert.rejects(verifyNativeEvidence(alteredCanonical, async () => bytes), /seal hash/); assertions++;
const alteredTranscript = structuredClone(manifest); alteredTranscript.transcript += '\nForged speaker.';
await assert.rejects(verifyNativeEvidence(alteredTranscript, async () => bytes), /Integrity check failed/); assertions++;
await assert.rejects(verifyNativeEvidence(manifest, async () => new Uint8Array(bytes.length)), /recorded media/); assertions++;
console.log(JSON.stringify({ checksPassed: assertions, sealedFixtureVerified: true, rawCallMetadataTamperingRejected: true, canonicalRewriteRejected: true }));
