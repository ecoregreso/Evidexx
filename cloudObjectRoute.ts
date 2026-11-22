import type { IncomingMessage, ServerResponse } from 'node:http';
import { Readable } from 'node:stream';
import config from './firebase-applet-config.json' with { type: 'json' };

/** A bounded Firebase Storage read relay. No admin credentials, filesystem storage, redirects or arbitrary host/path. */
export async function cloudObjectRoute(req: IncomingMessage, res: ServerResponse, request: typeof fetch = fetch): Promise<void> {
  const url=new URL(req.url || '/', 'http://localhost');
  const key=url.searchParams.get('path') || '';
  res.setHeader('Cache-Control','no-store');res.setHeader('X-Content-Type-Options','nosniff');
  if(req.method!=='GET') {res.statusCode=405;res.end('GET required.');return;}
  const token=req.headers.authorization;
  if(!token?.startsWith('Bearer ') || token.length>8192) {res.statusCode=401;res.end('Firebase authentication required.');return;}
  if(key.length>512 || !/^users\/[A-Za-z0-9_-]{1,128}\/evidence\/[A-Za-z0-9_-]{1,100}\/(package_[a-f0-9]{64}\.zip|manifest_[a-f0-9]{64}\.json|chunk_[0-9]+_[a-f0-9]{64}\.(mp4|wav))$/.test(key)) {res.statusCode=400;res.end('Invalid evidence object.');return;}
  const controller=new AbortController();const timeout=setTimeout(()=>controller.abort(),90000);
  res.on('close',()=>controller.abort());
  try {
    // Firebase validates the forwarded ID token and applies the bucket's owner-only rules.
    const upstream=await request(`https://firebasestorage.googleapis.com/v0/b/${encodeURIComponent(config.storageBucket)}/o/${encodeURIComponent(key)}?alt=media`,{headers:{Authorization:'Firebase '+token.slice(7)},redirect:'error',signal:controller.signal});
    if(!upstream.ok) {res.statusCode=upstream.status;res.end('Cloud evidence read was refused or unavailable.');return;}
    const limit=512*1024*1024;const length=Number(upstream.headers.get('content-length'));
    if(Number.isFinite(length) && length>limit) {res.statusCode=413;res.end('Evidence object exceeds supported download size.');return;}
    res.setHeader('Content-Type',upstream.headers.get('content-type') || 'application/octet-stream');
    if(length>0)res.setHeader('Content-Length',length);
    if(!upstream.body)throw Error('No evidence bytes returned.');
    let total=0;
    for await(const buffer of Readable.fromWeb(upstream.body as any)) {
      total+=buffer.length;if(total>limit)throw Error('Evidence object exceeds supported download size.');
      if(!res.write(buffer))await new Promise<void>((resolve,reject)=>{
        const cleanup=()=>{res.removeListener('drain',drain);res.removeListener('close',closed);};
        const drain=()=>{cleanup();resolve();};const closed=()=>{cleanup();reject(Error('Download cancelled.'));};
        res.once('drain',drain);res.once('close',closed);
      });
    }
    res.end();
  } catch { if(!res.headersSent){res.statusCode=502;res.end('Cloud evidence download failed.');}else res.destroy(); }
  finally {clearTimeout(timeout);controller.abort();}
}
