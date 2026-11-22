import 'fake-indexeddb/auto';
import test from 'node:test';
import assert from 'node:assert/strict';
import { IndexedDbService } from '../src/services/db';
import { vaultSession } from '../src/services/vaultSession';
import { cryptoLedger } from '../src/services/cryptoLedger';
import { DurableRecorder } from '../src/services/durableRecorder';
import type { EvidenceRecord } from '../src/types/evidence';

const master='86753091',decoy='246810';
const delay=(ms:number)=>new Promise(r=>setTimeout(r,ms));
const request=<T>(r:IDBRequest<T>)=>new Promise<T>((resolve,reject)=>{r.onsuccess=()=>resolve(r.result);r.onerror=()=>reject(r.error);});
const committed=(tx:IDBTransaction)=>new Promise<void>((resolve,reject)=>{tx.oncomplete=()=>resolve();tx.onabort=()=>reject(tx.error);});
const make=():EvidenceRecord=>({id:crypto.randomUUID(),caseNumber:'TEST',title:'Synthetic private evidence',createdAt:1,durationSeconds:2,mediaType:'audio',mimeType:'audio/webm',
  chunks:[],bookmarks:[{id:'b1',timestamp:0,label:'Original',note:'Private note'}],transcripts:[{id:'t1',timestamp:0,speaker:'Unknown',text:'Original statement',confidence:0.7,language:'en'}],
  telemetry:[],isSealed:false,cloudSynced:false,sealVersion:2,captureStatus:'recording'});
async function opened(Store=IndexedDbService){vaultSession.lock();const name='eviddex-test-'+crypto.randomUUID();const store=new Store(name);await store.initialize(master,decoy);return {store,name};}
async function add(store:IndexedDbService,record:EvidenceRecord,bytes='synthetic audio bytes') {
  const chunk=await store.appendChunk(record,record.chunks.length,new Blob([bytes]));record.chunks.push(chunk);
}
async function seal(store:IndexedDbService,record:EvidenceRecord) {
  record.isSealed=true;record.captureStatus='sealed';Object.assign(record,await cryptoLedger.generateSeal(record));return store.finalize(record);
}

test('new vault has no public PIN fallback; locked and decoy storage access fail closed',async()=>{
  const {store}=await opened();vaultSession.lock();await assert.rejects(store.getAllEvidence(),/Unlock/);await assert.rejects(store.unlock('1234'),/Incorrect/);
  assert.equal(await store.unlock(decoy),'decoy');await assert.rejects(store.getAllLedgerBlocks(),/Unlock/);await assert.rejects(store.getPending(),/Unlock/);
  assert.equal(await store.unlock(master),'master');assert.deepEqual(await store.getAllEvidence(),[]);
});
test('chunks, metadata and ledger persist encrypted and reconstruct after reopening/unlocking',async()=>{
  const {store,name}=await opened();const record=make();await store.saveSession(record);await add(store,record,'first');await add(store,record,'second');await seal(store,record);
  const raw=await request(indexedDB.open(name,2));const encrypted:any=await request(raw.transaction('evidence').objectStore('evidence').get(record.id));
  assert.equal(encrypted.format,2);assert.equal(encrypted.title,undefined);assert.equal(encrypted.transcripts,undefined);assert.ok(encrypted.ciphertext instanceof ArrayBuffer);
  const credentials:any=await request(raw.transaction('vault').objectStore('vault').get('credential'));assert.ok(!JSON.stringify(credentials).includes(master));
  vaultSession.lock();const reopened=new IndexedDbService(name);await assert.rejects(reopened.media(record),/Unlock/);await reopened.unlock(master);
  const restored=(await reopened.getAllEvidence())[0];assert.equal(restored.mediaUrl,undefined);assert.equal(await (await reopened.media(restored)).text(),'firstsecond');
  assert.equal((await cryptoLedger.verifyRecordIntegrity(restored,i=>reopened.readChunk(record.id,i))).isValid,true);
});
test('seal covers transcript/bookmark/telemetry/consent and verifies actual media bytes',async()=>{
  const {store}=await opened();const original=make();await store.saveSession(original);await add(store,original);await seal(store,original);
  for(const mutate of [(r:EvidenceRecord)=>{r.transcripts[0].text='altered';},(r:EvidenceRecord)=>{r.bookmarks[0].note='altered';},
    (r:EvidenceRecord)=>{r.telemetry.push({timestamp:1,latitude:89,longitude:1,altitude:null,speed:null,accuracy:null,heading:null});},
    (r:EvidenceRecord)=>{r.consentAcknowledged=true;},(r:EvidenceRecord)=>{r.chunks[0].chunkIndex=3;}]) {
    const altered=structuredClone(original);mutate(altered);assert.equal((await cryptoLedger.verifyRecordIntegrity(altered,i=>store.readChunk(original.id,i))).isValid,false);
  }
  assert.equal((await cryptoLedger.verifyRecordIntegrity(original,async()=>new Blob(['substitute']))).isValid,false);
  assert.equal((await cryptoLedger.verifyRecordIntegrity(original,async()=>{throw Error('missing');})).isValid,false);
  assert.equal((await cryptoLedger.verifyRecordIntegrity({...original,sealVersion:undefined})).isValid,false);
});
test('AES-GCM rejects ciphertext tampering and media URLs/leases are revoked by lock',async()=>{
  const {store,name}=await opened();const record=make();await store.saveSession(record);await add(store,record);
  const lease=vaultSession.lease();const url=vaultSession.mediaUrl(await store.media(record),lease);assert.equal(await (await fetch(url)).text(),'synthetic audio bytes');
  vaultSession.lock();assert.throws(()=>vaultSession.require(lease));await assert.rejects(fetch(url));await store.unlock(master);assert.throws(()=>vaultSession.require(lease));
  const db=await request(indexedDB.open(name,2));const item:any=await request(db.transaction('chunks').objectStore('chunks').get([record.id,0]));new Uint8Array(item.ciphertext)[0]^=1;
  const tx=db.transaction('chunks','readwrite');const done=committed(tx);tx.objectStore('chunks').put(item);await done;await assert.rejects(store.readChunk(record.id,0));
});
test('interrupted sessions recover only committed bytes and are explicitly labeled partial',async()=>{
  const {store,name}=await opened();const record=make();await store.saveSession(record);await add(store,record,'committed');
  vaultSession.lock();const reopened=new IndexedDbService(name);await reopened.unlock(master);assert.equal((await reopened.getAllEvidence()).length,0);
  const recovered=await reopened.recover(record.id);assert.equal(recovered.recovered,true);assert.match(recovered.interruptionReason!,/partial/);
  assert.equal(await (await reopened.media(recovered)).text(),'committed');assert.equal((await reopened.getPending()).length,0);
});
test('failed final transaction retains pending evidence and never commits a partial ledger',async()=>{
  const {store}=await opened();const record=make();await store.saveSession(record);await add(store,record);
  const original=IDBObjectStore.prototype.add;
  IDBObjectStore.prototype.add=function(...args:any[]){const r=original.apply(this,args as any);if(this.name==='ledger')this.transaction.abort();return r;};
  try{await assert.rejects(seal(store,record));}finally{IDBObjectStore.prototype.add=original;}
  assert.equal((await store.getAllEvidence()).length,0);assert.equal((await store.getAllLedgerBlocks()).length,0);assert.equal((await store.getPending()).length,1);
  await seal(store,record);await store.finalize(record);assert.equal((await store.getAllLedgerBlocks()).length,1);
});
test('concurrent finalization is sequential, atomic and idempotent',async()=>{
  const {store}=await opened();const a=make(),b=make();for(const record of [a,b]){await store.saveSession(record);await add(store,record);}
  await Promise.all([seal(store,a),seal(store,b)]);const blocks=await store.getAllLedgerBlocks();assert.deepEqual(blocks.map(b=>b.index),[1,2]);assert.equal(blocks[1].previousHash,blocks[0].blockHash);
});
test('credential changes require current master PIN and preserve media encryption key',async()=>{
  const {store}=await opened();const record=make();await store.saveSession(record);await add(store,record);await seal(store,record);
  await assert.rejects(store.changePins('wrong','12345678','654321'),/incorrect/);await store.changePins(master,'12345678','654321');vaultSession.lock();
  await assert.rejects(store.unlock(master),/Incorrect/);await store.unlock('12345678');assert.equal(await (await store.media(record)).text(),'synthetic audio bytes');
});
test('legacy PIN/data migration is exact, retains old seals and removes plaintext PIN storage',async()=>{
  vaultSession.lock();const name='eviddex-legacy-'+crypto.randomUUID();const opening=indexedDB.open(name,1);
  opening.onupgradeneeded=()=>{opening.result.createObjectStore('evidence',{keyPath:'id'});opening.result.createObjectStore('ledger',{keyPath:'index'});opening.result.createObjectStore('settings',{keyPath:'key'});};
  const db=await request(opening);const record={...make(),sealVersion:undefined,sealHash:'original-legacy-seal',isSealed:true};
  const tx=db.transaction(['evidence','settings'],'readwrite');const done=committed(tx);tx.objectStore('evidence').put(record);
  tx.objectStore('settings').put({key:'app_settings',value:{masterPin:'2468',decoyPin:'9999',stealthModeEnabled:true}});await done;db.close();
  const store=new IndexedDbService(name);await assert.rejects(store.unlock('1234'));await store.unlock('2468');
  assert.equal((await store.getAllEvidence())[0].sealHash,'original-legacy-seal');assert.equal((await store.getSettings()).masterPin,'');
  vaultSession.lock();await assert.rejects(store.unlock('24680'));await store.unlock('2468');assert.equal((await store.getAllEvidence()).length,1);
});

class FakeRecorder {
  state='inactive';ondataavailable:any;onstop:any;onerror:any;mimeType='audio/webm';
  constructor(public stream:any,private last='FINAL'){}
  start(){this.state='recording';}
  emit(text:string){this.ondataavailable?.({data:new Blob([text])});}
  stop(){this.state='inactive';this.emit(this.last);this.onstop?.();}
}
const stream=()=>({getTracks:()=>[{stop(){}}]}) as unknown as MediaStream;
test('Stop under one timeslice includes final bytes/hash, and duplicate Stop seals once',async()=>{
  const {store}=await opened();let fake:FakeRecorder;
  const capture=new DurableRecorder({mediaType:'audio'},()=>{},store,(s)=>fake=new FakeRecorder(s) as any);
  await capture.start(stream(),'audio/webm');const stopping=capture.stop();assert.equal(capture.stop(),stopping);const sealed=await stopping;
  assert.equal(sealed.chunks.length,1);assert.equal(await (await store.media(sealed)).text(),'FINAL');assert.equal((await store.getAllLedgerBlocks()).length,1);
});
test('slow chunk writes preserve event order and final speech before sealing',async()=>{
  class Slow extends IndexedDbService {async appendChunk(...args:Parameters<IndexedDbService['appendChunk']>){await delay(args[1]===0?40:2);return super.appendChunk(...args);}}
  const {store}=await opened(Slow);let fake:FakeRecorder;let capture:DurableRecorder;
  capture=new DurableRecorder({mediaType:'audio'},()=>{},store,(s)=>fake=new FakeRecorder(s,'C') as any,async()=>{capture.transcript({id:'last',timestamp:Date.now(),speaker:'Unknown',text:'last speech',confidence:0.8,language:'en'});});
  await capture.start(stream(),'audio/webm');fake!.emit('A');fake!.emit('B');const record=await capture.stop();
  assert.equal(await (await store.media(record)).text(),'ABC');assert.deepEqual(record.chunks.map(c=>c.chunkIndex),[0,1,2]);assert.equal(record.transcripts[0].text,'last speech');
});
test('chunk failure never reports a seal; committed partial bytes remain recoverable',async()=>{
  class Failing extends IndexedDbService {async appendChunk(...args:Parameters<IndexedDbService['appendChunk']>){if(args[1]===1)throw Error('simulated disk failure');return super.appendChunk(...args);}}
  const {store}=await opened(Failing);let fake:FakeRecorder;const capture=new DurableRecorder({mediaType:'audio'},()=>{},store,s=>fake=new FakeRecorder(s) as any);
  await capture.start(stream(),'audio/webm');fake!.emit('A');fake!.emit('B');await assert.rejects(capture.stop(),/disk failure/);
  assert.equal((await store.getAllEvidence()).length,0);const recovered=await store.recover(capture.record.id);assert.equal(await (await store.media(recovered)).text(),'A');assert.equal(recovered.recovered,true);
});

test('a later lock cancels pending initialization and master or decoy unlock',async()=>{
  vaultSession.lock();const fresh=new IndexedDbService('cancel-setup-'+crypto.randomUUID());
  const setup=fresh.initialize(master,decoy);vaultSession.lock();await assert.rejects(setup,/cancelled/);assert.equal(vaultSession.snapshot(),'locked');
  assert.equal((await fresh.status()).configured,false);
  const {store}=await opened();vaultSession.lock();
  for(const pin of [master,decoy]){const pending=store.unlock(pin);vaultSession.cancelUnlocks();await assert.rejects(pending,/cancelled/);assert.equal(vaultSession.snapshot(),'locked');}
  await store.unlock(master);assert.equal(vaultSession.snapshot(),'master');
});
test('late telemetry and transcripts cannot mutate a seal or resurrect a pending session',async()=>{
  let capture:DurableRecorder;
  class DelayedFinalization extends IndexedDbService {
    async finalize(record:EvidenceRecord){
      capture.telemetry({timestamp:1,latitude:89,longitude:1,altitude:null,speed:null,accuracy:null,heading:null});
      capture.transcript({id:'late',timestamp:Date.now(),speaker:'Unknown',text:'too late',confidence:1,language:'en'});
      return super.finalize(record);
    }
  }
  const {store}=await opened(DelayedFinalization);
  capture=new DurableRecorder({mediaType:'audio'},()=>{},store,s=>new FakeRecorder(s) as any);
  await capture.start(stream(),'audio/webm');const record=await capture.stop();
  assert.equal(record.telemetry.length,0);assert.equal(record.transcripts.length,0);
  capture.bookmark({id:'late',timestamp:1,label:'late',note:''});await delay(10);
  assert.equal((await store.getPending()).length,0);assert.equal((await cryptoLedger.verifyRecordIntegrity(record,i=>store.readChunk(record.id,i))).isValid,true);
});
test('empty capture is never sealed or entered in the ledger',async()=>{
  const {store}=await opened();const capture=new DurableRecorder({mediaType:'audio'},()=>{},store,s=>new FakeRecorder(s,'') as any);
  await capture.start(stream(),'audio/webm');await assert.rejects(capture.stop(),/No media/);
  assert.equal((await store.getAllEvidence()).length,0);assert.equal((await store.getAllLedgerBlocks()).length,0);assert.equal((await store.getPending()).length,1);
});
test('aborted legacy migration preserves original records and credentials for a retry',async()=>{
  vaultSession.lock();const name='migration-abort-'+crypto.randomUUID(),opening=indexedDB.open(name,1);
  opening.onupgradeneeded=()=>{for(const [store,keyPath] of [['evidence','id'],['ledger','index'],['settings','key']])opening.result.createObjectStore(store,{keyPath});};
  const db=await request(opening),record={...make(),sealHash:'preserved-old-seal'};
  const tx=db.transaction(['evidence','settings'],'readwrite'),done=committed(tx);
  tx.objectStore('evidence').put(record);tx.objectStore('settings').put({key:'app_settings',value:{masterPin:'2468',decoyPin:'9999'}});await done;db.close();
  const store=new IndexedDbService(name),original=IDBObjectStore.prototype.put;
  IDBObjectStore.prototype.put=function(...args:any[]){const r=original.apply(this,args as any);if(this.name==='settings')this.transaction.abort();return r;};
  try{await assert.rejects(store.unlock('2468'));}finally{IDBObjectStore.prototype.put=original;}
  assert.equal(vaultSession.snapshot(),'locked');const raw=await request(indexedDB.open(name,2));
  assert.equal((await request<any>(raw.transaction('evidence').objectStore('evidence').get(record.id))).sealHash,'preserved-old-seal');
  assert.equal((await request<any>(raw.transaction('settings').objectStore('settings').get('app_settings'))).value.masterPin,'2468');
  assert.equal(await request(raw.transaction('vault').objectStore('vault').get('credential')),undefined);
  await store.unlock('2468');assert.equal((await store.getAllEvidence())[0].sealHash,'preserved-old-seal');
});
test('an obsolete recorder cannot overwrite pending metadata after lock and re-unlock',async()=>{
  let enter!:()=>void,release!:()=>void;const entered=new Promise<void>(r=>enter=r),gate=new Promise<void>(r=>release=r);
  const {store}=await opened(),capture=new DurableRecorder({mediaType:'audio'},()=>{},store,s=>new FakeRecorder(s) as any);
  const original=cryptoLedger.generateSeal;cryptoLedger.generateSeal=async function(record){enter();await gate;return original.call(this,record);};
  try{await capture.start(stream(),'audio/webm');const stopping=capture.stop();stopping.catch(()=>{});await entered;vaultSession.lock();await store.unlock(master);release();await assert.rejects(stopping,/Unlock/);}
  finally{release();cryptoLedger.generateSeal=original;}
  const pending=(await store.getPending())[0];assert.equal(pending.captureStatus,'recording');assert.equal(pending.isSealed,false);
  assert.equal((await store.getAllEvidence()).length,0);assert.equal((await store.getAllLedgerBlocks()).length,0);
});
