import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { verifyNativeEvidence } from '/home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/services/nativeEvidenceIntegrity.ts';
import { CALL_CAPTURE_PREFIX, CALL_CAPTURE_MODE, parseCallCaptureMetadata } from '/home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/services/callCaptureMetadata.ts';

// Run from the desktop repository:
// node --import tsx /tmp/eviddex-call-verify-desktop.mjs CLOUD_PROOF_DIR EXTRACTED_SEALED_ZIP_DIR RESULT_JSON
// This reads downloaded proof and uses production desktop modules. It never imports,
// modifies or deletes evidence, and writes only the requested verification result.
const [proofArgument, packageArgument, resultArgument] = process.argv.slice(2);
assert.ok(proofArgument && packageArgument && resultArgument,
  'Usage: node --import tsx SCRIPT CLOUD_PROOF_DIR EXTRACTED_SEALED_ZIP_DIR RESULT_JSON');
const proofDirectory = await fs.realpath(proofArgument);
const packageDirectory = await fs.realpath(packageArgument);
const outputFile = path.resolve(resultArgument);
const verifierSource = '/home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/services/nativeEvidenceIntegrity.ts';
const parserSource = '/home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/services/callCaptureMetadata.ts';
const digest = data => createHash('sha256').update(data).digest('hex');
const readJson = async file => JSON.parse(await fs.readFile(file, 'utf8'));
const clone = object => JSON.parse(JSON.stringify(object));
const underDirectory = (directory, candidate) => candidate.startsWith(directory + path.sep);
assert.ok(!underDirectory(proofDirectory, outputFile) && !underDirectory(packageDirectory, outputFile),
  'Write verification results outside the immutable downloaded proof and extracted evidence directories');
const checks = [];
const rejected = [];
const cachedMedia = new Map();

async function loadPackageChunk(chunk) {
  assert.equal(chunk.file, `media/chunk_${chunk.chunkIndex}.wav`, 'Call evidence must use its exact WAV archive entry');
  if (!cachedMedia.has(chunk.file)) {
    const file = await fs.realpath(path.resolve(packageDirectory, chunk.file));
    assert.ok(underDirectory(packageDirectory, file), 'Media must remain inside the extracted package');
    const bytes = await fs.readFile(file);
    assert.equal(bytes.subarray(0, 4).toString('ascii'), 'RIFF', 'Media must be a WAV');
    assert.equal(bytes.subarray(8, 12).toString('ascii'), 'WAVE', 'Media must have a WAV header');
    cachedMedia.set(chunk.file, bytes);
  }
  return cachedMedia.get(chunk.file);
}

const pendingFile = path.join(proofDirectory, 'pending-manifest.json');
const manifestFile = path.join(packageDirectory, 'manifest.json');
const result = {
  passed: false,
  scope: 'Actual downloaded call cloud evidence verified by production desktop integrity/parser modules',
  checkedAtUtc: new Date().toISOString(),
  proofDirectory,
  packageDirectory,
  verifierSource,
  verifierSourceSha256: digest(await fs.readFile(verifierSource)),
  callParserSource: parserSource,
  callParserSourceSha256: digest(await fs.readFile(parserSource)),
  pendingManifestSha256: digest(await fs.readFile(pendingFile)),
  sealedManifestSha256: digest(await fs.readFile(manifestFile)),
  checks,
  tamperingRejected: rejected,
  physicalTelephoneCaptureVerified: false,
  remoteNoticeAudibilityVerified: false,
  liveHumanSpeechVerified: false,
  browserCloudAccessVerified: false
};

try {
  const pending = await readJson(pendingFile);
  const sealed = await readJson(manifestFile);
  const nativeResult = await readJson(path.join(proofDirectory, 'result.json'));
  const progressiveReceipt = await readJson(path.join(proofDirectory, 'progressive-receipt.json'));
  const archive = await fs.readFile(path.join(proofDirectory, 'sealed-cloud-package.zip'));
  const firstCloudMedia = await fs.readFile(path.join(proofDirectory, 'cloud-first-segment.wav'));
  assert.equal(digest(archive), nativeResult.packageSha256, 'Downloaded final archive must match native verified digest');
  assert.equal(digest(await fs.readFile(pendingFile)), progressiveReceipt.manifestSha256, 'Pending manifest must match live server receipt');
  assert.equal(digest(firstCloudMedia), progressiveReceipt.firstMediaSha256, 'Downloaded first WAV must match live server receipt');
  assert.equal(progressiveReceipt.recordingActiveDuringDownload, true);
  assert.equal(progressiveReceipt.captureState, 'recording');
  assert.equal(progressiveReceipt.cloudSynced, false);
  assert.equal(nativeResult.progressiveCloudBeforeStop, true);
  assert.equal(nativeResult.callContextSavedToCloud, true);
  assert.equal(nativeResult.noticeEventsSavedToCloud, true);
  assert.equal(nativeResult.sealedCloudPackageVerified, true);
  assert.equal(sealed.incidentId, nativeResult.incidentId);
  assert.equal(pending.incidentId, sealed.incidentId);
  assert.equal(progressiveReceipt.incidentId, sealed.incidentId);
  checks.push('Downloaded pending/final digests match native server-read receipts and exact incident identity');

  assert.equal(pending.mediaType, 'AUDIO');
  assert.equal(pending.isSealed, false);
  assert.equal(pending.metadataProtected, false, 'Pending metadata must not claim seal protection');
  assert.ok(pending.chunks.length > 0);
  assert.equal(sealed.mediaType, 'AUDIO');
  assert.equal(sealed.isSealed, true);
  assert.equal(sealed.metadataProtected, true);
  assert.equal(sealed.seal.sealVersion, 2);
  assert.equal(sealed.localIntegrityCheck, 'passed');
  assert.ok(sealed.chunks.length >= pending.chunks.length);
  for (const original of pending.chunks) {
    const final = sealed.chunks.find(chunk => chunk.chunkIndex === original.chunkIndex);
    assert.ok(final, 'Every pending segment must survive in the final package');
    assert.equal(final.chunkId, original.chunkId);
    assert.equal(final.chunkContentHash, original.chunkContentHash);
    assert.equal(final.byteLength, original.byteLength);
    assert.equal(final.chainedHash, original.chainedHash);
  }
  const pendingVerified = await verifyNativeEvidence(pending, loadPackageChunk);
  assert.equal(pendingVerified.sealed, false);
  assert.equal(pendingVerified.verifiedChunks, pending.chunks.length);
  assert.deepEqual(firstCloudMedia, await loadPackageChunk(sealed.chunks[0]), 'Final package must retain the already-downloaded cloud WAV exactly');
  checks.push(`Pending manifest media hash/sequence/totals verified for all ${pendingVerified.verifiedChunks} listed segments; metadata explicitly pending`);

  const sealedVerified = await verifyNativeEvidence(sealed, loadPackageChunk);
  assert.equal(sealedVerified.sealed, true);
  assert.equal(sealedVerified.verifiedChunks, sealed.chunks.length);
  assert.equal(await fs.readFile(path.join(packageDirectory, 'transcript.txt'), 'utf8'), sealed.transcript);
  checks.push(`Final V2 media, transcript, bookmark and metadata seal verified across all ${sealedVerified.verifiedChunks} WAV segments`);

  assert.equal(sealed.officerOrSubjectInfo, pending.officerOrSubjectInfo);
  const call = parseCallCaptureMetadata(sealed.officerOrSubjectInfo);
  assert.ok(call, 'Production parser must recognize saved call context');
  assert.deepEqual(parseCallCaptureMetadata(pending.officerOrSubjectInfo), call);
  assert.equal(call.direction, 'INCOMING');
  assert.equal(call.consentAffirmed, true);
  assert.equal(call.noticeRequested, true);
  assert.equal(call.captureMode, CALL_CAPTURE_MODE);
  assert.equal(call.consentAffirmedAtMs, sealed.timestamp, 'Draft consent must be stamped with actual engine admission time');
  assert.ok(call.callerName.startsWith('María disposable caller '));
  assert.ok(call.callerNumber.startsWith('+1 555 010 '));
  for (const manifest of [pending, sealed]) {
    assert.ok(manifest.transcript.startsWith('CALL CONTEXT: Manual microphone / speakerphone capture; both-party audio capture is unverified.\n'));
    assert.ok(manifest.transcript.includes(`Caller name provided by user: ${call.callerName}.`));
    assert.ok(manifest.transcript.includes(`Caller number provided by user: ${call.callerNumber}.`));
    assert.ok(manifest.transcript.includes('Consent: user-affirmed; consent and participant identity are unverified.'));
    assert.ok(manifest.transcript.includes('LOCAL_NOTICE_REQUESTED'));
    const tags = manifest.bookmarks.map(event => event.tag);
    assert.equal(tags.filter(tag => tag === 'LOCAL_NOTICE_REQUESTED').length, 1);
    assert.equal(tags.filter(tag => ['LOCAL_NOTICE_GENERATION_ENDED', 'LOCAL_NOTICE_FAILED', 'LOCAL_NOTICE_INTERRUPTED'].includes(tag)).length, 1);
    if (tags.includes('LOCAL_NOTICE_GENERATION_ENDED')) assert.equal(tags.filter(tag => tag === 'LOCAL_NOTICE_GENERATION_STARTED').length, 1);
    const userNote = manifest.bookmarks.find(event => event.tag === 'Call verification note');
    assert.ok(userNote && userNote.notes.startsWith('User-provided disposable call cloud note '));
    assert.ok(manifest.transcript.includes(userNote.notes));
    assert.ok(manifest.transcript.includes('BOOKMARK: Call verification note'));
    for (const event of manifest.bookmarks.filter(event => event.tag.startsWith('LOCAL_NOTICE_'))) {
      assert.match(event.notes, /unverified|does not verify|not proof/i);
      assert.ok(manifest.transcript.includes(`BOOKMARK: ${event.tag}`));
    }
  }
  for (const event of pending.bookmarks) {
    assert.deepEqual(sealed.bookmarks.find(final => final.bookmarkId === event.bookmarkId), event,
      'Cloud pending notice/user bookmarks must survive final sealing');
  }
  checks.push('Production parser and human-readable script retain provided caller details, consent admission time, microphone caveat, actual local notice outcomes and user bookmark');

  async function mustReject(name, manifest, loader = loadPackageChunk) {
    let failure;
    try { await verifyNativeEvidence(manifest, loader); } catch (error) { failure = error; }
    assert.ok(failure, `Production integrity verifier accepted ${name}`);
    assert.match(String(failure.message), /Integrity check failed/, `${name} must fail production integrity validation`);
    rejected.push({ scenario: name, reason: String(failure.message) });
  }
  const callChanges = [
    ['caller name', 'callerName', call.callerName + ' altered'],
    ['caller number', 'callerNumber', call.callerNumber + ' 999'],
    ['direction', 'direction', 'OUTGOING'],
    ['consent affirmation', 'consentAffirmed', false],
    ['notice request', 'noticeRequested', false],
    ['consent timestamp', 'consentAffirmedAtMs', call.consentAffirmedAtMs + 1],
    ['capture source', 'captureMode', 'VOICE_CALL']
  ];
  for (const [name, key, value] of callChanges) {
    const changed = clone(sealed);
    const metadata = JSON.parse(changed.officerOrSubjectInfo.slice(CALL_CAPTURE_PREFIX.length));
    metadata[key] = value;
    changed.officerOrSubjectInfo = CALL_CAPTURE_PREFIX + JSON.stringify(metadata);
    assert.equal(changed.canonicalMetadata, sealed.canonicalMetadata, 'Tamper test must retain the original sealed canonical payload');
    assert.equal(changed.seal.metadataHash, sealed.seal.metadataHash);
    await mustReject(`Edited raw ${name} with original canonical seal`, changed);
  }
  const changedScript = clone(sealed);
  changedScript.transcript += '\nForged conversation words';
  await mustReject('Edited human-readable script', changedScript);
  const changedNotice = clone(sealed);
  changedNotice.bookmarks.find(event => event.tag.startsWith('LOCAL_NOTICE_')).notes += ' remote hearing fabricated';
  await mustReject('Edited local notice event notes', changedNotice);
  const changedUserNote = clone(sealed);
  changedUserNote.bookmarks.find(event => event.tag === 'Call verification note').notes += ' altered';
  await mustReject('Edited user call bookmark notes', changedUserNote);
  await mustReject('Changed final WAV bytes', sealed, async chunk => {
    const bytes = Buffer.from(await loadPackageChunk(chunk));
    if (chunk.chunkIndex === 0) bytes[bytes.length - 1] ^= 1;
    return bytes;
  });
  await mustReject('Changed pending WAV bytes', pending, async chunk => {
    const bytes = Buffer.from(await loadPackageChunk(chunk));
    if (chunk.chunkIndex === 0) bytes[bytes.length - 1] ^= 1;
    return bytes;
  });
  checks.push(`${rejected.length} altered metadata, script, event and media scenarios rejected by the production verifier`);
  Object.assign(result, {
    passed: true,
    incidentId: sealed.incidentId,
    pendingVerified,
    sealedVerified,
    sealVersion: sealed.seal.sealVersion,
    packageSha256: digest(archive),
    firstDownloadedWavSha256: digest(firstCloudMedia),
    scriptSha256: digest(Buffer.from(sealed.transcript, 'utf8')),
    exactCallerMetadataPreserved: true,
    consentTimestampMatchesAdmission: true,
    pendingMetadataAuthenticated: false,
    sealedMetadataAuthenticated: true,
    noticeOutcomeTags: sealed.bookmarks.filter(event => event.tag.startsWith('LOCAL_NOTICE_')).map(event => event.tag)
  });
} catch (error) {
  result.error = String(error.stack || error);
  process.exitCode = 1;
} finally {
  await fs.writeFile(outputFile, JSON.stringify(result, null, 2) + '\n');
  console.log(JSON.stringify({ passed: result.passed, incidentId: result.incidentId,
    pendingVerified: result.pendingVerified, sealedVerified: result.sealedVerified,
    tamperingRejected: rejected.length, outputFile, error: result.error }, null, 2));
}
