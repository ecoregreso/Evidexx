import React, { useEffect, useState, useRef } from 'react';
import { dbService } from '../services/db';
import { vaultSession } from '../services/vaultSession';

export function PinLockModal({isOpen,onClose,onUnlock}: {isOpen:boolean;onClose:()=>void;onUnlock:(decoy:boolean)=>void}) {
  const [setup,setSetup]=useState(false);const [pin,setPin]=useState('');const [decoy,setDecoy]=useState('');const [confirm,setConfirm]=useState('');
  const [error,setError]=useState('');const [busy,setBusy]=useState(false);
  const attempt=useRef(0);
  useEffect(()=>vaultSession.subscribe(()=>{if(vaultSession.snapshot()==='locked'){attempt.current++;setPin('');setConfirm('');setDecoy('');setBusy(false);}}),[]);
  useEffect(()=>()=>{attempt.current++;vaultSession.cancelUnlocks();},[isOpen]);
  useEffect(()=>{setPin('');setDecoy('');setConfirm('');setError('');if(isOpen)void dbService.status().then(s=>setSetup(!s.configured&&!s.legacy)).catch(e=>setError(String(e)));},[isOpen]);
  if(!isOpen)return null;
  const submit=async(e:React.FormEvent)=>{
    e.preventDefault();if(busy)return;const token=++attempt.current;setBusy(true);setError('');
    try {
      let isDecoy=false;
      if(setup){if(pin!==confirm)throw Error('Master PIN confirmation does not match.');await dbService.initialize(pin,decoy);}
      else isDecoy=(await dbService.unlock(pin))==='decoy';
      if(token!==attempt.current)return;onUnlock(isDecoy);
      setPin('');setDecoy('');setConfirm('');
    }catch(e){if(token===attempt.current)setError(e instanceof Error?e.message:String(e));}finally{if(token===attempt.current)setBusy(false);}
  };
  return <div className="fixed inset-0 z-50 bg-black/90 flex items-center justify-center p-4">
    <form onSubmit={submit} className="bg-neutral-900 border border-neutral-700 rounded-3xl p-6 w-full max-w-sm space-y-4">
      <h2 className="font-mono font-bold">{setup?'SET UP YOUR VAULT':'UNLOCK VAULT'}</h2>
      <p className="text-xs text-neutral-400">{setup?'Choose distinct 6–12 digit PINs. There is no default PIN or PIN-reset bypass. Remember your master PIN; losing it can make encrypted evidence unrecoverable.':'Enter your existing master or decoy PIN. Legacy PINs retain their exact meaning.'}</p>
      <label className="block text-xs">Master or decoy PIN<input aria-label="Vault PIN" type="password" inputMode="numeric" autoComplete="off" maxLength={12} value={pin} onChange={e=>setPin(e.target.value)} className="block bg-neutral-950 border border-neutral-700 rounded-xl p-3 w-full" /></label>
      {setup&&<><label className="block text-xs">Confirm master PIN<input aria-label="Confirm master PIN" type="password" inputMode="numeric" maxLength={12} value={confirm} onChange={e=>setConfirm(e.target.value)} className="block bg-neutral-950 border border-neutral-700 rounded-xl p-3 w-full"/></label>
        <label className="block text-xs">Decoy PIN<input aria-label="Decoy PIN" type="password" inputMode="numeric" maxLength={12} value={decoy} onChange={e=>setDecoy(e.target.value)} className="block bg-neutral-950 border border-neutral-700 rounded-xl p-3 w-full"/></label></>}
      {error&&<p role="alert" className="text-rose-300 text-xs">{error}</p>}
      <div className="flex gap-3"><button type="button" onClick={onClose} disabled={busy}>Cancel</button><button disabled={busy||!pin} className="bg-emerald-600 rounded-xl p-3 flex-1">{busy?'CHECKING…':setup?'CREATE VAULT':'UNLOCK'}</button></div>
    </form>
  </div>;
}
