import { build } from 'vite';
import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
await build({ root, configFile: path.join(root, 'vite.config.ts') });
await fs.cp(path.join(root, 'Assets'), path.join(root, 'dist/Assets'), { recursive: true });
await build({ configFile: path.join(root, 'offline-vault/vite.config.ts') });
console.log('Built desktop companion and encrypted offline workspace. Native app source and evidence are unchanged.');
