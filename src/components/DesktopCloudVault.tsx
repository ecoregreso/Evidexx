import React, { useEffect, useState } from 'react';
import { onAuthStateChanged } from 'firebase/auth';
import { collection, onSnapshot } from 'firebase/firestore';
import { readCloudObject } from '../services/cloudObjectRead';
import { app, auth, db } from '../lib/firebase';
import { digest, type DesktopBackupReceipt } from '../services/desktopEvidenceBackup';
import { vaultSession, vaultMediaUrl } from '../services/vaultSession';

export function DesktopCloudVault() {
  const [uid,setUid]=useState(auth.currentUser?.uid);
  const [rows,setRows]=useState<{id:string;title:string;receipt:DesktopBackupReceipt}[]>([]);
  const [message,setMessage]=useState('');
  useEffect(()=>onAuthStateChanged(auth,user=>setUid(user?.uid)),[]);
  useEffect(()=>{
    setRows([]);setMessage('');
    if(!uid || auth.currentUser?.isAnonymous || !vaultSession.snapshot().unlocked)return;
    const lease=vaultSession.lease();
    return onSnapshot(collection(db,'users',uid,'evidence'),snap=>{
      if(!vaultSession.current(lease)||auth.currentUser?.uid!==uid)return;
      setRows(snap.docs.filter(d=>d.data().cloudBackupReceipt?.owner===uid && d.data().cloudSynced===true).map(d=>({id:d.id,title:d.data().title,receipt:d.data().cloudBackupReceipt})));
    },()=>{if(vaultSession.current(lease))setMessage('Desktop cloud backups could not be loaded. Local recordings are retained.');});
  },[uid]);
  async function download(row: typeof rows[number]) {
    const lease=vaultSession.lease();const owner=uid;
    const check=()=>{vaultSession.require(lease);if(!owner || auth.currentUser?.uid!==owner)throw Error('Account changed; download cancelled.');};
    try {
      check();const receipt=row.receipt;
      if(!/^[A-Za-z0-9_-]{1,100}$/.test(row.id)||receipt.owner!==owner||! /^[a-f0-9]{64}$/.test(receipt.packageSha256)||receipt.storageKey!==`users/${owner}/evidence/${row.id}/package_${receipt.packageSha256}.zip`)throw Error('Invalid backup receipt.');
      const blob=await readCloudObject(receipt.storageKey);check();
      if(await digest(blob)!==receipt.packageSha256)throw Error('Backup package digest mismatch.');check();
      const url=vaultMediaUrl(blob);const anchor=document.createElement('a');anchor.href=url;anchor.download=`EVIDDEX_${row.id}.zip`;anchor.click();setTimeout(()=>URL.revokeObjectURL(url),1000);
      setMessage('Package SHA-256 checked. Exact recording bytes and original desktop seal are included.');
    } catch(e) {if(vaultSession.current(lease)&&auth.currentUser?.uid===owner)setMessage(e instanceof Error?e.message:'Backup download failed.');}
  }
  if(!uid || rows.length===0 && !message)return null;
  return <section data-testid="desktop-cloud-vault" className="rounded-xl border border-neutral-800 bg-neutral-950 p-5 space-y-3"><h2 className="font-semibold">Desktop cloud recordings</h2><p className="text-sm text-neutral-400">Verified transfer receipts confirm the package bytes. Each package retains the original desktop evidence metadata and seal.</p>{rows.map(row=><div key={row.id} className="flex items-center justify-between gap-3"><span>{row.title}</span><button className="rounded border border-neutral-700 px-3 py-2" onClick={()=>download(row)}>Download checked package</button></div>)}{message&&<p role="status">{message}</p>}</section>;
}
