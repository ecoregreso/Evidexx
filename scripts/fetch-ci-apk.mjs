import fs from 'node:fs/promises';
import { createWriteStream, createReadStream } from 'node:fs';
import crypto from 'node:crypto';
import path from 'node:path';
import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const repo = process.env.EVIDDEX_GITHUB_REPO || 'ecoregreso/EVIDDEX-Android-APK';
const publicDir = path.join(root, 'public');
const destApk = path.join(publicDir, 'eviddex-android.apk');
const destSha = path.join(publicDir, 'eviddex-android.apk.sha256');

async function computeSha256(filePath) {
  const hash = crypto.createHash('sha256');
  for await (const chunk of createReadStream(filePath)) {
    hash.update(chunk);
  }
  return hash.digest('hex');
}

async function fetchLatestReleaseApk() {
  const headers = {
    'Accept': 'application/vnd.github+json',
    'User-Agent': 'EVIDDEX-APK-Sync'
  };
  if (process.env.GITHUB_TOKEN) {
    headers['Authorization'] = `Bearer ${process.env.GITHUB_TOKEN}`;
  }

  console.log(`Checking GitHub Releases for ${repo}...`);
  const res = await fetch(`https://api.github.com/repos/${repo}/releases`, { headers });
  if (!res.ok) {
    throw new Error(`GitHub API returned HTTP ${res.status}: ${res.statusText}`);
  }

  const releases = await res.json();
  if (!Array.isArray(releases) || releases.length === 0) {
    throw new Error(
      `No GitHub Releases found in ${repo}. Trigger the "Android verification" workflow in GitHub Actions first.`
    );
  }

  let apkAsset = null;
  let releaseTag = '';
  for (const rel of releases) {
    const found = (rel.assets || []).find((a) => typeof a.name === 'string' && a.name.endsWith('.apk'));
    if (found) {
      apkAsset = found;
      releaseTag = rel.tag_name || rel.name || 'latest';
      break;
    }
  }

  if (!apkAsset) {
    throw new Error(`No .apk asset attached to releases in ${repo}.`);
  }

  console.log(`Downloading ${apkAsset.name} (${(apkAsset.size / 1024 / 1024).toFixed(2)} MB) from release ${releaseTag}...`);
  const downloadRes = await fetch(apkAsset.browser_download_url, {
    headers: { 'User-Agent': 'EVIDDEX-APK-Sync' }
  });
  if (!downloadRes.ok || !downloadRes.body) {
    throw new Error(`Failed to download APK asset: HTTP ${downloadRes.status}`);
  }

  await fs.mkdir(publicDir, { recursive: true });
  const tempPath = `${destApk}.tmp`;
  await pipeline(Readable.fromWeb(downloadRes.body), createWriteStream(tempPath));
  await fs.rename(tempPath, destApk);

  const sha256 = await computeSha256(destApk);
  await fs.writeFile(destSha, `${sha256}  eviddex-android.apk\n`, 'utf8');
  console.log(`Successfully synced public/eviddex-android.apk (SHA-256: ${sha256})`);
}

fetchLatestReleaseApk().catch((err) => {
  console.error(`APK fetch note: ${err.message}`);
  process.exit(1);
});
