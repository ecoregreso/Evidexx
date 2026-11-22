import { auth } from '../lib/firebase';
import { vaultSession } from './vaultSession';

/** Browser-independent, authenticated read; Firebase owner rules remain the authority. */
export async function readCloudObject(path: string, maximum=512*1024*1024): Promise<Blob> {
  const lease=vaultSession.lease();const user=auth.currentUser;
  vaultSession.require(lease);
  if(!user || user.isAnonymous || !path.startsWith(`users/${user.uid}/evidence/`))throw Error('Sign in to the original evidence account.');
  const check=()=>{vaultSession.require(lease);if(auth.currentUser?.uid!==user.uid)throw Error('Account changed; download cancelled.');};
  const token=await user.getIdToken();check();
  const controller=new AbortController();const stop=vaultSession.subscribe(()=>{if(!vaultSession.current(lease))controller.abort();});
  const timeout=setTimeout(()=>controller.abort(),90000);
  try {
    const response=await fetch(`/api/evidence/cloud-object?path=${encodeURIComponent(path)}`,{headers:{Authorization:`Bearer ${token}`},signal:controller.signal});check();
    if(!response.ok)throw Error(`Cloud readback failed (${response.status}). Recording remains on the device.`);
    if(Number(response.headers.get('content-length'))>maximum)throw Error('Cloud object exceeds expected size.');
    const reader=response.body?.getReader();if(!reader)throw Error('Cloud response contains no evidence bytes.');
    const parts: Uint8Array<ArrayBuffer>[]=[];let length=0;
    try {while(true) {check();const {done,value}=await reader.read();if(done)break;length+=value.length;if(length>maximum)throw Error('Cloud object exceeds expected size.');parts.push(value as Uint8Array<ArrayBuffer>);}}
    finally {await reader.cancel();}
    check();return new Blob(parts,{type:response.headers.get('content-type') || 'application/octet-stream'});
  } finally {stop();clearTimeout(timeout);controller.abort();}
}
