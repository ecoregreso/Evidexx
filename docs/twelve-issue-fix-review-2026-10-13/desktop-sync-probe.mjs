import fs from 'node:fs';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { vaultSession } from '/home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/services/vaultSession.ts';
const path='/home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/App.tsx';
const source=fs.readFileSync(path,'utf8');
const require=createRequire('/home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/package.json');
const start=source.indexOf('const triggerAutoSync =');const end=source.indexOf('// Voice command execution routed',start);
assert.ok(start>=0 && end>start);
const fragment=source.slice(start,end);
const code=require('esbuild').transformSync(fragment,{loader:'ts',target:'es2022'}).code+'\nreturn triggerAutoSync;';
const results=[];
for(const cloudResult of [false,true]) {
  vaultSession.unlock();const record={id:'review-desktop-memory-only',syncStatus:'pending',cloudSynced:false,blobData:new Blob(['Synthetic review bytes'])};
  const saved=[];const messages=[];let metadataCalls=0;
  const dependencies={navigator:{onLine:true},vaultSession,auth:{currentUser:{uid:'review-owner'}},setIsSyncing:()=>{},
    dbService:{getAllEvidence:async()=>[record],saveEvidence:async value=>{saved.push({...value});}},
    isAndroidApp:()=>false,currentUser:{uid:'review-owner'},firebaseDb:{saveEvidenceToCloud:async()=>{metadataCalls++;return cloudResult;}},
    handleRefreshData:async()=>{},setSyncToast:message=>messages.push(message),setTimeout:()=>0};
  const fn=new Function(...Object.keys(dependencies),code)(...Object.values(dependencies));await fn();
  assert.equal(metadataCalls,1);assert.equal(saved.length,1);assert.equal(saved[0].cloudSynced,true);assert.equal(saved[0].syncStatus,'synced');
  assert.equal(saved[0].cloudStorageKey,'enc_vault/2026/review-desktop-memory-only.webm');
  assert.ok(messages.some(message=>message?.startsWith('Auto-Sync Complete')));
  results.push({cloudMetadataSaveReturned:cloudResult,persistedCloudSynced:saved[0].cloudSynced,persistedSyncStatus:saved[0].syncStatus,claimedStorageKey:saved[0].cloudStorageKey,reportedSuccess:true,binaryUploadPerformedByHandler:false});
}
vaultSession.lock();console.log(JSON.stringify({kind:'diagnostic-reproduction',source:path,results,note:'Exact production handler extracted at its source declaration boundaries and transpiled with esbuild; storage/provider dependencies are controlled memory-only doubles. No browser database, Firebase or user recording was changed.'},null,2));
