import fs from 'node:fs/promises';
import path from 'node:path';
import os from 'node:os';
import crypto from 'node:crypto';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const webRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const androidRoot = webRoot;
const stamp = new Date().toISOString().replace(/[:.]/g, '-');
const output = path.join(webRoot, 'ai-studio-handoff', stamp);
const staging = await fs.mkdtemp(path.join(os.tmpdir(), 'eviddex-handoff-source-'));
const docs = ['README.md'];
const manifest = {
  createdAt: new Date().toISOString(),
  purpose: 'Editable consolidated EVIDDEX native and web source; not a production readiness certification.',
  exclusions: ['actual environment files', 'signing keys', 'private keys', 'service-account files',
    'machine-specific local.properties', 'Git metadata', 'dependencies', 'caches', 'build outputs',
    'APKs/AABs', 'test recordings', 'screenshots and exported reports', 'obsolete scripts/build-apk.js'],
  intentionalInclusions: ['public Firebase browser configuration', 'placeholder .env.example files',
    'Gradle wrapper JAR', 'licensed fonts and image assets', 'Android speech models and native dependency archive'],
  projects: [],
  archives: [],
};

const blockedNames = new Set(['node_modules', '.git', '.gradle', '.kotlin', '.idea', '.cxx',
  '.externalNativeBuild', 'build', 'dist', '.android-web', 'android-output', 'audit-output',
  'ai-studio-handoff', 'local.properties', 'google-services.json', '.DS_Store', 'captures']);
function excluded(relative) {
  const parts = relative.split(path.sep);
  return parts.some(part => blockedNames.has(part) || (part.startsWith('.env') && part !== '.env.example'))
    || /\.(?:apk|aab|jks|keystore|pem|p12|pfx|key|mp4|webm|wav|mp3|pdf|log)$/i.test(relative)
    || /(?:service[-_]?account|credentials)\.json$/i.test(relative)
    || relative.replaceAll(path.sep, '/') === 'scripts/build-apk.js';
}
function hash(bytes) { return crypto.createHash('sha256').update(bytes).digest('hex'); }
async function copyEntry(source, destination, relative, files) {
  if (excluded(relative)) return;
  const info = await fs.lstat(source);
  if (info.isSymbolicLink()) throw new Error(`Refusing to package a symlink: ${relative}`);
  if (info.isDirectory()) {
    await fs.mkdir(destination, { recursive: true });
    for (const child of (await fs.readdir(source)).sort()) {
      await copyEntry(path.join(source, child), path.join(destination, child), path.join(relative, child), files);
    }
  } else if (info.isFile()) {
    const bytes = await fs.readFile(source);
    if (/\.(?:md|json|ts|tsx|js|mjs|kts|kt|properties|xml|example)$/i.test(relative)
      && /-----BEGIN (?:RSA |EC |OPENSSH |ENCRYPTED )?PRIVATE KEY-----/.test(bytes.toString('utf8'))) {
      throw new Error(`Private key content detected: ${relative}`);
    }
    await fs.mkdir(path.dirname(destination), { recursive: true });
    await fs.copyFile(source, destination);
    await fs.chmod(destination, info.mode & 0o777);
    files.push({ path: relative.replaceAll(path.sep, '/'), bytes: bytes.length, sha256: hash(bytes) });
  } else {
    throw new Error(`Unsupported file type: ${relative}`);
  }
}
function run(command, args, cwd) {
  const result = spawnSync(command, args, { cwd, encoding: 'utf8' });
  if (result.status !== 0) throw new Error(`${command} failed: ${result.stderr || result.stdout || result.error}`);
}

await fs.access(path.join(androidRoot, 'app/build.gradle.kts'));
await fs.mkdir(output, { recursive: true });
const projects = [
  { folder: 'EVIDDEX-App', root: webRoot, archive: 'eviddex-primary-source.zip', entries: [
    '.env.example', '.gitignore', 'README.md', 'Assets', 'firebase-applet-config.json',
    'firebase-blueprint.json', 'firestore.rules', 'firebase.json', 'index.html', 'metadata.json',
    'package-lock.json', 'package.json', 'public', 'scripts', 'server.ts', 'cloudObjectRoute.ts',
    'src', 'offline-vault', 'tsconfig.json', 'vite.config.ts', 'app', 'build.gradle.kts', 'gradle',
    'gradle.properties', 'gradlew', 'settings.gradle.kts', 'cloud'
  ] }
];
for (const project of projects) {
  const destination = path.join(staging, project.folder);
  const files = [];
  for (const entry of project.entries) {
    await copyEntry(path.join(project.root, entry), path.join(destination, entry), entry, files);
  }
  if (project.folder === 'eviddex') {
    for (const doc of docs) await copyEntry(path.join(webRoot, doc), path.join(destination, doc), doc, files);
  }
  files.sort((a, b) => a.path.localeCompare(b.path));
  manifest.projects.push({ folder: project.folder, fileCount: files.length, files });
  const archivePath = path.join(output, project.archive);
  run('zip', ['-q', '-r', archivePath, project.folder], staging);
  run('unzip', ['-tqq', archivePath], staging);
  const bytes = await fs.readFile(archivePath);
  manifest.archives.push({ file: project.archive, bytes: bytes.length, sha256: hash(bytes) });
}
for (const doc of docs) await fs.copyFile(path.join(webRoot, doc), path.join(output, doc));
// This is generated inventory/checksum output, not authored source.
await fs.writeFile(path.join(output, 'PACKAGE_MANIFEST.json'), `${JSON.stringify(manifest, null, 2)}\n`);
const checksumFiles = [...manifest.archives.map(archive => archive.file), ...docs, 'PACKAGE_MANIFEST.json'];
const checksums = [];
for (const file of checksumFiles) checksums.push(`${hash(await fs.readFile(path.join(output, file)))}  ${file}`);
await fs.writeFile(path.join(output, 'SHA256SUMS.txt'), `${checksums.join('\n')}\n`);
console.log(JSON.stringify({ output, staging, archives: manifest.archives,
  fileCounts: manifest.projects.map(project => ({ folder: project.folder, files: project.fileCount })) }, null, 2));
