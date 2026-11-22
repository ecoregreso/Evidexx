#!/usr/bin/env node
/**
 * Automatically restores and SHA-256 verifies the 5 Git LFS binary dependencies
 * (Sherpa-ONNX 1.12.14 AAR + Whisper base int8 + Pyannote segmentation + WeSpeaker embedding)
 * from official upstream k2-fsa/sherpa-onnx releases whenever the local files are missing
 * or contain 130-byte Git LFS pointer stubs.
 */
import { createHash } from 'node:crypto';
import { createWriteStream, existsSync, mkdirSync, renameSync, rmSync, statSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { dirname, join } from 'node:path';
import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { createReadStream } from 'node:fs';

const ROOT = process.cwd();

const EXPECTED_FILES = [
  {
    relPath: 'app/libs/sherpa-onnx-1.12.14.aar',
    bytes: 39988286,
    sha256: '5a629a899888cb2760e245d9d5340858b15591aee7fa13644cf57199ff2829b9',
    directUrl: 'https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.12.14/sherpa-onnx-1.12.14.aar',
  },
  {
    relPath: 'app/src/main/assets/speech2/embedding.onnx',
    bytes: 26534365,
    sha256: '5ef208a9da1453335308a6b6f4e6dfbd7e183a38b604de0a57664f45d257fe94',
    directUrl: 'https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/wespeaker_en_voxceleb_resnet34.onnx',
  },
  {
    relPath: 'app/src/main/assets/speech2/model.int8.onnx',
    bytes: 1540506,
    sha256: 'd582f4b4c6b48205de7e0643c57df0df5615a3c176189be3fc461e9d18827b5d',
    archiveUrl: 'https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2',
    archiveMember: 'sherpa-onnx-pyannote-segmentation-3-0/model.int8.onnx',
  },
  {
    relPath: 'app/src/main/assets/speech2/base-encoder.int8.onnx',
    bytes: 29120534,
    sha256: '0b8fb1304b6109976038efff5ace81720e00386f3ff6b54ee8c75291ca0a1e11',
    archiveUrl: 'https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-base.tar.bz2',
    archiveMember: 'sherpa-onnx-whisper-base/base-encoder.int8.onnx',
  },
  {
    relPath: 'app/src/main/assets/speech2/base-decoder.int8.onnx',
    bytes: 130672026,
    sha256: '9759d217388a01b3a4c7c15533201067b48ae819c4daafc8624e64b9409dc02d',
    archiveUrl: 'https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-base.tar.bz2',
    archiveMember: 'sherpa-onnx-whisper-base/base-decoder.int8.onnx',
  },
];

async function sha256File(filePath) {
  return new Promise((resolve, reject) => {
    const hash = createHash('sha256');
    const stream = createReadStream(filePath);
    stream.on('data', (chunk) => hash.update(chunk));
    stream.on('end', () => resolve(hash.digest('hex')));
    stream.on('error', reject);
  });
}

async function isFileValid(entry) {
  const fullPath = join(ROOT, entry.relPath);
  if (!existsSync(fullPath)) return false;
  const st = statSync(fullPath);
  if (st.size !== entry.bytes) return false;
  const digest = await sha256File(fullPath);
  return digest === entry.sha256;
}

async function downloadToFile(url, destPath) {
  mkdirSync(dirname(destPath), { recursive: true });
  const tmpPath = `${destPath}.partial`;
  const res = await fetch(url, {
    headers: { 'User-Agent': 'EVIDDEX-Model-Fetcher/1.1' },
    redirect: 'follow',
  });
  if (!res.ok || !res.body) {
    throw new Error(`HTTP ${res.status} downloading ${url}`);
  }
  await pipeline(Readable.fromWeb(res.body), createWriteStream(tmpPath));
  renameSync(tmpPath, destPath);
}

export async function ensureSpeechModels() {
  const missing = [];
  for (const entry of EXPECTED_FILES) {
    if (!(await isFileValid(entry))) {
      missing.push(entry);
    }
  }

  if (missing.length === 0) {
    console.log('[speech-models] All 5 Sherpa-ONNX binary assets are present and SHA-256 verified.');
    return;
  }

  console.log(`[speech-models] Restoring ${missing.length} binary asset(s) from official k2-fsa/sherpa-onnx releases...`);
  const tmpDir = join(ROOT, '.cache-speech-models');
  mkdirSync(tmpDir, { recursive: true });

  try {
    // 1. Direct downloads
    for (const entry of missing.filter((e) => e.directUrl)) {
      const destPath = join(ROOT, entry.relPath);
      console.log(`[speech-models] Downloading ${entry.relPath} (${(entry.bytes / (1024 * 1024)).toFixed(1)} MB)...`);
      await downloadToFile(entry.directUrl, destPath);
      if (!(await isFileValid(entry))) {
        throw new Error(`SHA-256 verification failed for ${entry.relPath}`);
      }
      console.log(`[speech-models] Verified ${entry.relPath} (${entry.sha256})`);
    }

    // 2. Archive downloads (group by archiveUrl so each archive is downloaded once)
    const archives = new Map();
    for (const entry of missing.filter((e) => e.archiveUrl)) {
      if (!archives.has(entry.archiveUrl)) {
        archives.set(entry.archiveUrl, []);
      }
      archives.get(entry.archiveUrl).push(entry);
    }

    for (const [archiveUrl, entries] of archives.entries()) {
      const archiveName = archiveUrl.split('/').pop();
      const archivePath = join(tmpDir, archiveName);
      console.log(`[speech-models] Downloading archive ${archiveName}...`);
      await downloadToFile(archiveUrl, archivePath);

      const members = entries.map((e) => e.archiveMember);
      try {
        execFileSync(
          'python3',
          [
            '-c',
            'import sys, tarfile; t = tarfile.open(sys.argv[1], "r:bz2"); [t.extract(m, sys.argv[2]) for m in sys.argv[3:]]; t.close()',
            archivePath,
            tmpDir,
            ...members,
          ],
          { stdio: 'inherit' }
        );
      } catch {
        execFileSync('tar', ['-xjf', archivePath, '-C', tmpDir, ...members], { stdio: 'inherit' });
      }

      for (const entry of entries) {
        const extractedPath = join(tmpDir, entry.archiveMember);
        const destPath = join(ROOT, entry.relPath);
        mkdirSync(dirname(destPath), { recursive: true });
        renameSync(extractedPath, destPath);
        if (!(await isFileValid(entry))) {
          throw new Error(`SHA-256 verification failed for extracted ${entry.relPath}`);
        }
        console.log(`[speech-models] Verified ${entry.relPath} (${entry.sha256})`);
      }
    }
  } finally {
    rmSync(tmpDir, { recursive: true, force: true });
  }

  console.log('[speech-models] All 5 Sherpa-ONNX binary assets restored and verified.');
}

if (import.meta.url === `file://${process.argv[1]}`) {
  ensureSpeechModels().catch((err) => {
    console.error('[speech-models] Error:', err.message || err);
    process.exit(1);
  });
}
