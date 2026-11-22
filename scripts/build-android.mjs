import fs from 'node:fs/promises';
import { createReadStream } from 'node:fs';
import crypto from 'node:crypto';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { ensureSpeechModels } from './fetch-speech-models.mjs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const keystorePath = path.join(root, 'debug.keystore');

await ensureSpeechModels();

async function fileExists(targetPath) {
  try {
    const stat = await fs.stat(targetPath);
    return stat.isFile();
  } catch {
    return false;
  }
}

async function computeSha256(filePath) {
  const hash = crypto.createHash('sha256');
  for await (const chunk of createReadStream(filePath)) {
    hash.update(chunk);
  }
  return hash.digest('hex');
}

// 1. Ensure debug.keystore exists (preserve existing key if present; decode from env or generate via keytool if missing)
if (!(await fileExists(keystorePath))) {
  if (process.env.ANDROID_KEYSTORE_BASE64) {
    const buf = Buffer.from(process.env.ANDROID_KEYSTORE_BASE64, 'base64');
    await fs.writeFile(keystorePath, buf);
    console.log('Restored debug.keystore from ANDROID_KEYSTORE_BASE64 environment variable.');
  } else {
    const keytoolCheck = spawnSync('keytool', ['-help'], { stdio: 'ignore' });
    if (keytoolCheck.error) {
      console.error(
        'Error: Java/Android SDK (keytool) is not installed in this environment, and debug.keystore is not present.\n' +
        'To build the Android APK:\n' +
        '  1. Push to GitHub so the automated GitHub Actions workflow (.github/workflows/android-verification.yml) compiles and publishes eviddex-android.apk, OR\n' +
        '  2. Run "npm run android:fetch-ci" to pull the latest built APK from GitHub Releases into public/eviddex-android.apk.'
      );
      process.exit(1);
    }

    console.log('debug.keystore not found; generating debug signing key via keytool...');
    const gen = spawnSync(
      'keytool',
      [
        '-genkeypair',
        '-keystore',
        keystorePath,
        '-storepass',
        'android',
        '-keypass',
        'android',
        '-alias',
        'androiddebugkey',
        '-keyalg',
        'RSA',
        '-keysize',
        '2048',
        '-dname',
        'CN=EVIDDEX Android,O=EVIDDEX',
        '-validity',
        '10000'
      ],
      { cwd: root, stdio: 'inherit' }
    );
    if (gen.status !== 0) {
      console.error('Failed to generate debug.keystore with keytool.');
      process.exit(gen.status || 1);
    }
  }
}

// 2. Run Gradle :app:assembleDebug
const result = spawnSync(
  path.join(root, 'gradlew'),
  [':app:assembleDebug', '--console=plain', ...process.argv.slice(2)],
  {
    cwd: root,
    env: process.env,
    stdio: 'inherit'
  }
);
if (result.status !== 0) process.exit(result.status || 1);

// 3. Copy built APK into public/eviddex-android.apk and compute SHA-256 digest
const builtApk = path.join(root, 'app/build/outputs/apk/debug/app-debug.apk');
const publicDir = path.join(root, 'public');
const targetApk = path.join(publicDir, 'eviddex-android.apk');
const targetSha = path.join(publicDir, 'eviddex-android.apk.sha256');

if (await fileExists(builtApk)) {
  await fs.mkdir(publicDir, { recursive: true });
  await fs.copyFile(builtApk, targetApk);
  const sha256 = await computeSha256(targetApk);
  await fs.writeFile(targetSha, `${sha256}  eviddex-android.apk\n`, 'utf8');
  console.log(`Native APK built and copied to public/eviddex-android.apk (SHA-256: ${sha256})`);
} else {
  console.log('Native APK built with the existing application ID and debug signing key.');
}
