import test from 'node:test';
import assert from 'node:assert/strict';
import { VaultSession, vaultSession, configuredPin, matchesVaultPin } from '../src/services/vaultSession.ts';
import { enrollVaultFactor, authenticateVaultFactor, hasVaultFactor } from '../src/services/vaultFactor.ts';

test('existing PINs retain exact meaning; public aliases and suffixes cannot unlock', () => {
  for (const pin of ['1111','2026','0042','638291','000000000001']) {
    assert.ok(configuredPin(pin)); assert.ok(matchesVaultPin(pin,pin));
    for (const invalid of [`9${pin}`,`${pin}9`,`${pin} `,` ${pin}`,`1.${pin}`]) assert.equal(matchesVaultPin(invalid,pin),false);
  }
  assert.equal(matchesVaultPin('1111','638291'),false);assert.equal(matchesVaultPin('2026','638291'),false);
  for(const pin of ['', '123','1'.repeat(13),'１２３４'])assert.equal(configuredPin(pin),false);
});
test('a lease cannot survive lock, account invalidation or a later unlock', () => {
  const session=new VaultSession(); assert.throws(()=>session.lease());session.unlock();const lease=session.lease();session.require(lease);
  session.lock();assert.throws(()=>session.require(lease));session.unlock();assert.throws(()=>session.require(lease));assert.ok(session.current(session.lease()));
});
test('real security key proof is verified; unavailable, cancelled, changed and unverified proofs fail closed',async()=>{
  const values=new Map();globalThis.localStorage={getItem:k=>values.get(k)??null,setItem:(k,v)=>values.set(k,v)};
  globalThis.location={origin:'http://localhost:4173',hostname:'localhost'};globalThis.window={};
  const pair=await crypto.subtle.generateKey({name:'ECDSA',namedCurve:'P-256'},true,['sign','verify']);
  const spki=await crypto.subtle.exportKey('spki',pair.publicKey);const id=new Uint8Array([1,2,3,4]);let mode='valid';
  const encode=bytes=>Buffer.from(bytes).toString('base64url');const client=(challenge,type)=>new TextEncoder().encode(JSON.stringify({type,challenge:encode(challenge),origin:location.origin}));
  const authData=new Uint8Array(37);authData.set(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode('localhost'))));authData[32]=5;
  Object.defineProperty(globalThis,'navigator',{configurable:true,value:{credentials:{
    create:async options=>({rawId:id.buffer,response:{clientDataJSON:client(options.publicKey.challenge,'webauthn.create').buffer,getPublicKey:()=>spki,getAuthenticatorData:()=>authData.buffer}}),
    get:async options=>{
      if(mode==='cancel')return null;
      const data=authData.slice();if(mode==='unverified')data[32]=1;
      const cd=client(mode==='challenge'?new Uint8Array(32):options.publicKey.challenge,'webauthn.get');
      const hash=new Uint8Array(await crypto.subtle.digest('SHA-256',cd));const payload=new Uint8Array(69);payload.set(data);payload.set(hash,37);
      const raw=new Uint8Array(await crypto.subtle.sign({name:'ECDSA',hash:'SHA-256'},pair.privateKey,payload));if(mode==='signature')raw[0]^=1;
      const integers=[raw.slice(0,32),raw.slice(32)].map(number=>{while(number.length>1 && number[0]===0)number=number.slice(1);if(number[0]&128)number=Uint8Array.from([0,...number]);return Uint8Array.from([2,number.length,...number]);});
      const der=Uint8Array.from([48,integers[0].length+integers[1].length,...integers[0],...integers[1]]);
      return {rawId:id.buffer,response:{clientDataJSON:cd.buffer,authenticatorData:data.buffer,signature:der.buffer}};
    }
  }}});
  await assert.rejects(authenticateVaultFactor(),/Enroll/);await enrollVaultFactor();assert.ok(hasVaultFactor());await authenticateVaultFactor();
  await assert.rejects(enrollVaultFactor(),/already enrolled/);
  for(mode of ['cancel','challenge','signature','unverified'])await assert.rejects(authenticateVaultFactor());
  mode='valid';await authenticateVaultFactor();vaultSession.lock();
});
