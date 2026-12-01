import { readFileSync } from 'node:fs';
import { initializeTestEnvironment, assertFails, assertSucceeds } from '@firebase/rules-unit-testing';
import { collection, doc, setDoc, getDoc, getDocs, query, where, deleteDoc } from 'firebase/firestore';
const env=await initializeTestEnvironment({projectId:'demo-eviddex-production',firestore:{host:'127.0.0.1',port:8185,rules:readFileSync(new URL('../../firestore.rules',import.meta.url),'utf8')}});
let checks=0;
const ok=async p=>{await assertSucceeds(p);checks++}; const denied=async p=>{await assertFails(p);checks++};
try {
 const owner=env.authenticatedContext('owner').firestore(),other=env.authenticatedContext('other').firestore(),anon=env.unauthenticatedContext().firestore();
 const path='users/owner/evidence/case';
 const evidence={id:'case',userId:'owner',schema:'eviddex-native-v2',title:'Test',captureState:'recording',chunksCount:0,totalBytes:0,transcriptPreview:''};
 await denied(setDoc(doc(anon,path),evidence));await denied(getDoc(doc(anon,path)));
 await denied(setDoc(doc(other,path),evidence));await denied(getDoc(doc(other,path)));
 await ok(setDoc(doc(owner,path),evidence));await ok(getDoc(doc(owner,path)));
 await ok(setDoc(doc(owner,path),{...evidence,chunksCount:2,totalBytes:200,transcriptPreview:'English / Español'}));
 await ok(setDoc(doc(owner,path),{...evidence,captureState:'sealed',chunksCount:2,totalBytes:200}));
 await denied(setDoc(doc(owner,path),{...evidence,userId:'other'}));
 await denied(setDoc(doc(owner,path),{...evidence,id:'different'}));
 await denied(setDoc(doc(owner,path),{...evidence,chunksCount:-1}));
 await denied(setDoc(doc(owner,path),{...evidence,transcriptPreview:'x'.repeat(16001)}));
 await denied(deleteDoc(doc(owner,path)));
 for(const db of [owner,other,anon]) {
  await denied(setDoc(doc(db,'test/public'),{value:true}));
  await denied(setDoc(doc(db,'transcriptions/public'),{text:'private'}));
  await denied(setDoc(doc(db,'users/owner/billing/subscription'),{active:true}));
 }
 await ok(setDoc(doc(owner,'users/owner'),{email:'test@example.invalid'}));
 await denied(setDoc(doc(owner,'users/owner'),{role:'admin'}));
 // Existing desktop records remain writable by their owner, without allowing cross-account writes.
 const desktop={id:'desktop',userId:'owner',title:'Desktop',mediaType:'video',chunksCount:1,totalBytes:100,transcript:[],bookmarks:[]};
 await ok(setDoc(doc(owner,'users/owner/evidence/desktop'),desktop));
 await denied(setDoc(doc(other,'users/owner/evidence/desktop'),desktop));
 await ok(setDoc(doc(owner,'users/owner/evidence/desktop/blocks/block-1'),{userId:'owner',evidenceId:'desktop',currentHash:'hash'}));
 await denied(setDoc(doc(other,'users/owner/evidence/desktop/blocks/block-1'),{userId:'owner',evidenceId:'desktop',currentHash:'hash'}));
 const emergency={id:'emergency',userId:'owner',title:'Emergency Mode',mediaType:'video',emergencySnapshot:{manifestSha256:'a'.repeat(64),chunksCount:2,finished:false}};
 await ok(setDoc(doc(owner,'users/owner/evidence/emergency'),emergency));
 await denied(setDoc(doc(other,'users/owner/evidence/emergency'),emergency));
 await ok(getDocs(query(collection(owner,'users/owner/evidence'),where('userId','==','owner'))));
 await denied(getDocs(query(collection(other,'users/owner/evidence'),where('userId','==','owner'))));
 console.log(`PASS: ${checks} authorization, validation and compatibility checks`);
} finally { await env.cleanup(); }
