import assert from 'node:assert/strict';
import { test } from 'node:test';
import fs from 'node:fs';
import { createRequire } from 'node:module';
import { vaultSession } from '../src/services/vaultSession.ts';
const require=createRequire(new URL('../package.json',import.meta.url));
const source=fs.readFileSync(new URL('../src/components/VisualTimelineView.tsx',import.meta.url),'utf8');
const start=source.indexOf('const handleSyncToCloudNow =');const end=source.indexOf('\n  return (',start);assert.ok(start>0 && end>start);
const code=require('esbuild').transformSync(source.slice(start,end),{loader:'ts'}).code+'\nreturn handleSyncToCloudNow;';
for(const scenario of ['success','failure','lock','selection_change'])test('timeline backup '+scenario,async()=>{
 vaultSession.unlock();const saved=[],flags=[],messages=[];
 const deps={vaultSession,auth:{currentUser:{uid:'test-owner'}},evidence:{id:'test-evidence'},mounted:{current:true},currentId:{current:'test-evidence'},
 firebaseDb:{backupEvidence:async(_record,check)=>{if(scenario==='failure')throw Error('Provider media failed');if(scenario==='lock')vaultSession.lock();if(scenario==='selection_change')deps.currentId.current='other-evidence';check();return {storageKey:'actual-confirmed-key',verifiedAt:1};}},
 dbService:{saveEvidence:async record=>saved.push(record)},setCloudSynced:value=>flags.push(value),setSyncNotice:value=>messages.push(value)};
 const fn=new Function(...Object.keys(deps),code)(...Object.values(deps));await fn();
 if(scenario==='success'){assert.equal(saved.length,1);assert.equal(saved[0].cloudSynced,true);assert.equal(saved[0].cloudStorageKey,'actual-confirmed-key');assert.deepEqual(flags,[true]);}
 else {assert.equal(saved.length,0);assert.deepEqual(flags,[]);if(scenario==='failure')assert.match(messages[0],/Provider media failed/);else assert.deepEqual(messages,[]);}
 vaultSession.lock();
});
