import fs from 'node:fs';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { vaultSession } from '../src/services/vaultSession.ts';
import { fileURLToPath } from 'node:url';
import { hasConfirmedCloudBackup } from '../src/services/desktopEvidenceBackup.ts';
const path=fileURLToPath(new URL('../src/App.tsx',import.meta.url));
const source=fs.readFileSync(path,'utf8');
const require=createRequire(new URL('../package.json',import.meta.url));
const start=source.indexOf('const triggerAutoSync =');const end=source.indexOf('// Voice command execution routed',start);
assert.ok(start>=0 && end>start);
const fragment=source.slice(start,end);
const code=require('esbuild').transformSync(fragment,{loader:'ts',target:'es2022'}).code+'\nreturn triggerAutoSync;';
const results=[];
for(const cloudResult of [false,true,"legacy_missing_media"]) {
  vaultSession.unlock();const record={id:'review-desktop-memory-only',syncStatus:'pending',cloudSynced:false,blobData:new Blob(['Synthetic review bytes'])};
  if(cloudResult==='legacy_missing_media') {record.syncStatus='synced';record.cloudSynced=true;record.cloudStorageKey='enc_vault/fabricated.webm';delete record.blobData;}
  const saved=[];const messages=[];let metadataCalls=0;
  const dependencies={navigator:{onLine:true},vaultSession,hasConfirmedCloudBackup,auth:{currentUser:{uid:'review-owner'}},setIsSyncing:()=>{},
    dbService:{getAllEvidence:async()=>[record],saveEvidence:async value=>{saved.push({...value});}},
    isAndroidApp:()=>false,currentUser:{uid:'review-owner'},firebaseDb:{backupEvidence:async()=>{metadataCalls++;if(!cloudResult || cloudResult==='legacy_missing_media')throw Error('Media upload failed or missing');return {owner:'review-owner',storageKey:'users/review-owner/evidence/review-desktop-memory-only/package_'+ 'a'.repeat(64)+'.zip',packageSha256:'a'.repeat(64),mediaSha256:'b'.repeat(64),mediaBytes:1,verifiedAt:1};}},
    handleRefreshData:async()=>{},setSyncToast:message=>messages.push(message),setTimeout:()=>0};
  const fn=new Function(...Object.keys(dependencies),code)(...Object.values(dependencies));await fn();
  assert.equal(metadataCalls,1);
  if(cloudResult==='legacy_missing_media') {assert.equal(saved.length,1);assert.equal(saved[0].syncStatus,'pending');assert.equal(saved[0].cloudSynced,false);assert.equal(saved[0].cloudStorageKey,undefined);assert.ok(!messages.some(m=>m?.startsWith('Auto-Sync Complete')));}
  else if(!cloudResult) {assert.equal(saved.length,0);assert.equal(record.syncStatus,'pending');assert.equal(record.cloudSynced,false);assert.ok(!messages.some(m=>m?.startsWith('Auto-Sync Complete')));}
  else {assert.equal(saved.length,1);assert.equal(saved[0].cloudSynced,true);assert.equal(saved[0].cloudStorageKey,'users/review-owner/evidence/review-desktop-memory-only/package_'+ 'a'.repeat(64)+'.zip');assert.equal(saved[0].cloudBackupReceipt.packageSha256,'a'.repeat(64));assert.ok(hasConfirmedCloudBackup(saved[0]));}
  results.push({backupCompleted:cloudResult===true,legacyMissingMedia:cloudResult==='legacy_missing_media',localWrites:saved.length,persistedCloudSynced:saved.at(-1)?.cloudSynced || false,persistedSyncStatus:saved.at(-1)?.syncStatus || record.syncStatus});
}
vaultSession.lock();console.log(JSON.stringify({kind:'remediation-regression',source:path,results,note:'Exact production handler extracted at its source declaration boundaries and transpiled with esbuild; storage/provider dependencies are controlled memory-only doubles. No browser database, Firebase or user recording was changed.'},null,2));
