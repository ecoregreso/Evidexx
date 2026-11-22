import assert from 'node:assert/strict';
import { test } from 'node:test';
import { writeFile, mkdtemp } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
const outputDirectory=process.env.EVIDDEX_BACKUP_TEST_OUTPUT_DIR || await mkdtemp(join(tmpdir(),'eviddex-backup-test-'));
import { confirmDesktopBackup, evidencePackage, digest, hasConfirmedCloudBackup } from '../src/services/desktopEvidenceBackup.ts';
const record={id:'BACKUP-TEST',title:'Disposable recording',timestamp:1,isoTimestamp:'1970-01-01T00:00:00Z',duration:1,mediaType:'audio',mimeType:'audio/wav',blobData:new Blob([new Uint8Array([1,2,3,4,5])]),chunksCount:1,totalBytes:5,transcript:[],ambientEvents:[],bookmarks:[],blockchain:{blockHash:'original-seal'},deviceMetadata:{userAgent:'test',networkStatus:'online'},syncStatus:'pending'};
function transport({metadata=true,damage=false,uploadFail=false}={}) {
 let stored, published=0;
 return {owner:()=> 'disposable-owner',put:async(key,blob)=>{if(uploadFail)throw Error('offline');stored=blob;},read:async()=>damage?new Blob(['corrupt']):stored,publish:async()=>{published++;return metadata;},published:()=>published};
}
test('metadata failure cannot complete backup; original record and seal stay unchanged',async()=>{
 const t=transport({metadata:false});await assert.rejects(confirmDesktopBackup(record,t,()=>{}),/metadata/);assert.equal(record.syncStatus,'pending');assert.equal(record.cloudSynced,undefined);assert.equal(record.blockchain.blockHash,'original-seal');assert.equal(t.published(),1);
});
test('media failure or altered readback cannot publish success',async()=>{
 for(const option of [{damage:true},{uploadFail:true}]) {const t=transport(option);await assert.rejects(confirmDesktopBackup(record,t,()=>{}));assert.equal(t.published(),0);}
});
test('receipt binds actual package bytes and original media bytes',async()=>{
 const t=transport();const receipt=await confirmDesktopBackup(record,t,()=>{});const bytes=await t.read();assert.equal(receipt.packageSha256,await digest(bytes));assert.equal(receipt.mediaSha256,await digest(record.blobData));assert.equal(receipt.mediaBytes,5);assert.match(receipt.storageKey,/users\/disposable-owner\/evidence\/BACKUP-TEST\/package_[a-f0-9]{64}\.zip/);
 await writeFile(join(outputDirectory,'desktop-test-package.zip'),new Uint8Array(await bytes.arrayBuffer()));
});
test('missing media, relock and account change prevent completion',async()=>{
 await assert.rejects(confirmDesktopBackup({...record,blobData:undefined},transport(),()=>{}),/missing/);
 const t=transport();t.put=async()=>{t.owner=()=> 'other-owner';};await assert.rejects(confirmDesktopBackup(record,t,()=>{}),/Account changed/);
 const locked=transport();let calls=0;await assert.rejects(confirmDesktopBackup(record,locked,()=>{if(++calls===4)throw Error('vault locked');}),/locked/);assert.equal(locked.published(),0);
});

test('legacy and malformed flags never certify media backup, including offline records',()=>{
 assert.equal(hasConfirmedCloudBackup({...record,syncStatus:'synced',cloudSynced:true,cloudStorageKey:'enc_vault/fake.webm'}),false);
 assert.equal(hasConfirmedCloudBackup({...record,cloudSynced:true,cloudBackupReceipt:{storageKey:'fake',packageSha256:'fake'}}),false);
});
