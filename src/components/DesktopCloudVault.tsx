import React, { useEffect, useState } from 'react';
import { onAuthStateChanged } from 'firebase/auth';
import { collection, onSnapshot, query, where } from 'firebase/firestore';
import { readCloudObject } from '../services/cloudObjectRead';
import { app, auth, db } from '../lib/firebase';
import { digest, type DesktopBackupReceipt } from '../services/desktopEvidenceBackup';
import { vaultSession, vaultMediaUrl } from '../services/vaultSession';
import { downloadEmergencySnapshot, type EmergencySnapshot } from '../services/emergencyCloud';

export function DesktopCloudVault() {
  const [uid,setUid]=useState(auth.currentUser?.uid);
  const [rows,setRows]=useState<{id:string;title:string;receipt:DesktopBackupReceipt}[]>([]);
  const [emergencyRows, setEmergencyRows] = useState<{ id: string; snapshot: EmergencySnapshot }[]>([]);
  const [message,setMessage]=useState('');
  useEffect(()=>onAuthStateChanged(auth,user=>setUid(user?.uid)),[]);
  useEffect(()=>{
    setRows([]);setEmergencyRows([]);setMessage('');
    if(!uid || auth.currentUser?.isAnonymous || !vaultSession.snapshot().unlocked)return;
    const lease=vaultSession.lease();
    return onSnapshot(query(collection(db,'users',uid,'evidence'), where('userId', '==', uid)),snap=>{
      if(!vaultSession.current(lease)||auth.currentUser?.uid!==uid)return;
      setRows(snap.docs.filter(d=>d.data().cloudBackupReceipt?.owner===uid && d.data().cloudSynced===true).map(d=>({id:d.id,title:d.data().title,receipt:d.data().cloudBackupReceipt})));
      setEmergencyRows(snap.docs.filter(d => d.data().emergencySnapshot && d.data().cloudSynced !== true)
        .map(d => ({ id: d.id, snapshot: d.data().emergencySnapshot as EmergencySnapshot })));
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
  async function downloadSnapshot(row: typeof emergencyRows[number]) {
    const lease = vaultSession.lease();
    const owner = uid;
    if (!owner) return;
    try {
      const blob = await downloadEmergencySnapshot(owner, row.id, row.snapshot);
      vaultSession.require(lease);
      if (auth.currentUser?.uid !== owner) return;
      const url = vaultMediaUrl(blob, lease);
      const anchor = document.createElement('a');
      anchor.href = url; anchor.download = `EVIDDEX_${row.id}_cloud-snapshot.zip`; anchor.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
      setMessage('Cloud media and captions downloaded. The snapshot passed its SHA-256 checks and remains unsealed.');
    } catch (error) {
      if (vaultSession.current(lease) && auth.currentUser?.uid === owner) setMessage(error instanceof Error ? error.message : 'Emergency snapshot download failed.');
    }
  }
  if(!uid || rows.length===0 && emergencyRows.length===0 && !message)return null;
  return <section data-testid="desktop-cloud-vault" className="rounded-xl border border-neutral-800 bg-neutral-950 p-5 space-y-3">
    <h2 className="font-semibold">Desktop cloud recordings</h2>
    {rows.length > 0 && <p className="text-sm text-neutral-400">Verified transfer receipts confirm the package bytes. Each sealed package retains the original desktop evidence seal.</p>}
    {rows.map(row=><div key={row.id} className="flex items-center justify-between gap-3"><span>{row.title}</span><button className="rounded border border-neutral-700 px-3 py-2" onClick={()=>download(row)}>Download checked package</button></div>)}
    {emergencyRows.map(row => <div key={row.id} className="flex flex-wrap items-center justify-between gap-3">
      <span>Emergency cloud snapshot · {row.snapshot.chunksCount} saved segments</span>
      <button type="button" className="rounded border border-neutral-700 px-3 py-2" onClick={() => void downloadSnapshot(row)}>Download unsealed snapshot</button>
    </div>)}
    {message&&<p role="status">{message}</p>}
  </section>;
}
