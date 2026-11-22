import { test } from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { cloudObjectRoute } from '../cloudObjectRoute.ts';
function response() {const r=new EventEmitter();r.headers={};r.chunks=[];r.setHeader=(k,v)=>r.headers[k]=v;r.write=b=>{r.headersSent=true;r.chunks.push(b);return true;};r.end=b=>{if(b)r.chunks.push(Buffer.from(b));};r.destroy=()=>{};return r;}
const key='users/test-owner/evidence/fixture/package_'+'a'.repeat(64)+'.zip';
test('relay rejects absent credentials, traversal and arbitrary objects before network access',async()=>{
 for(const [req,status] of [[{method:'GET',url:'/?path='+key,headers:{}},401],[{method:'GET',url:'/?path='+encodeURIComponent('users/test-owner/evidence/../secret'),headers:{authorization:'Bearer fixture'}},400]]) {
  const res=response();await cloudObjectRoute(req,res,()=>{throw Error('network must not run');});assert.equal(res.statusCode,status);
 }
});
test('relay forwards token only to configured Firebase bucket; Firebase denial stays denied',async()=>{
 const res=response();await cloudObjectRoute({method:'GET',url:'/?path='+encodeURIComponent(key),headers:{authorization:'Bearer fixture'}},res,async(url,options)=>{assert.match(url,/^https:\/\/firebasestorage.googleapis.com\/v0\/b\/gen-lang-client-0288644335.firebasestorage.app\/o\//);assert.equal(options.headers.Authorization,'Firebase fixture');assert.equal(options.redirect,'error');return new Response('denied',{status:403});});assert.equal(res.statusCode,403);assert.equal(res.headers['Cache-Control'],'no-store');
});
test('relay streams exact bytes without storing user evidence',async()=>{
 const res=response(),bytes=Uint8Array.from([5,6,7,8]);await cloudObjectRoute({method:'GET',url:'/?path='+encodeURIComponent(key),headers:{authorization:'Bearer fixture'}},res,async()=>new Response(bytes,{headers:{'content-length':'4','content-type':'application/zip'}}));assert.deepEqual(Buffer.concat(res.chunks),Buffer.from(bytes));
});
