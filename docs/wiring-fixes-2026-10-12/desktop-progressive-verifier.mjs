import fs from 'node:fs/promises';
import path from 'node:path';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { verifyNativeEvidence } from '/home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/services/nativeEvidenceIntegrity.ts';

const directory = '/tmp/eviddex-wiring-progressive-package';
const sourcePath = '/home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/services/nativeEvidenceIntegrity.ts';
const manifestBytes = await fs.readFile(path.join(directory, 'manifest.json'));
const pendingBytes = await fs.readFile('/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/progressive-cloud-proof/pending-manifest.json');
const manifest = JSON.parse(manifestBytes.toString('utf8'));
const pendingManifest = JSON.parse(pendingBytes.toString('utf8'));
const load = async chunk => {
  assert.equal(typeof chunk.file, 'string');
  const filePath = path.resolve(directory, chunk.file);
  assert.ok(filePath.startsWith(directory + path.sep), 'Manifest media path must remain within its extracted package.');
  return new Uint8Array(await fs.readFile(filePath));
};
assert.equal(pendingManifest.incidentId, manifest.incidentId, 'Pending and sealed cloud evidence must represent the same recording.');
assert.ok(manifest.totalChunks > 0, 'Verification needs recorded media.');
const pending = await verifyNativeEvidence(pendingManifest, load);
assert.equal(pending.sealed, false);
assert.equal(pending.verifiedChunks, pendingManifest.totalChunks);
const sealed = await verifyNativeEvidence(manifest, load);
assert.equal(sealed.sealed, true);
assert.equal(sealed.verifiedChunks, manifest.totalChunks);
await assert.rejects(() => verifyNativeEvidence({ ...manifest, transcript: manifest.transcript + '\nAltered verification transcript' }, load), /Integrity check failed/);
const changedMedia = async chunk => {
  const bytes = await load(chunk);
  assert.ok(bytes.length > 0);
  bytes[bytes.length - 1] ^= 1;
  return bytes;
};
await assert.rejects(() => verifyNativeEvidence(manifest, changedMedia), /Integrity check failed/);
await assert.rejects(() => verifyNativeEvidence(pendingManifest, changedMedia), /Integrity check failed/);
const digest = bytes => createHash('sha256').update(bytes).digest('hex');
const result = {
  generatedAt: new Date().toISOString(),
  verificationBoundary: 'Actual desktop verifier module against fresh Android cloud downloads; browser sign-in and playback require separate proof.',
  pendingDesktopVerifier: pending, desktopVerifier: sealed,
  changedTranscriptRejected: true, changedMediaRejected: true, changedPendingMediaRejected: true,
  sealVersion: manifest.seal.sealVersion,
  manifestSha256: digest(manifestBytes), pendingManifestSha256: digest(pendingBytes),
  desktopVerifierSourceSha256: digest(await fs.readFile(sourcePath))
};
await fs.writeFile('/tmp/eviddex-wiring-progressive-desktop-verification.json', JSON.stringify(result, null, 2) + '\n');
console.log(JSON.stringify(result));
