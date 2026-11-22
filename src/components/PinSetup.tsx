import React, { useState } from 'react';
export function PinSetup({ onSaved }: { onSaved: (pin: string) => Promise<void> }) {
  const [pin, setPin] = useState(''); const [confirmation, setConfirmation] = useState(''); const [error, setError] = useState('');
  return <div className="fixed inset-0 z-50 bg-black/95 flex items-center justify-center p-6"><form className="bg-neutral-900 rounded-xl p-6 space-y-4 max-w-sm" onSubmit={async event => {
    event.preventDefault();
    if (!/^[0-9]{6,12}$/.test(pin) || pin !== confirmation) { setError('Enter matching PINs with 6 to 12 digits.'); return; }
    try { await onSaved(pin); } catch (e) { setError(e instanceof Error ? e.message : 'PIN could not be saved.'); }
  }}><h2 className="text-lg font-semibold">Set your vault PIN</h2><p className="text-sm text-neutral-400">Existing recordings and seals will be preserved. Choose a PIN before accessing the vault.</p>
    <input aria-label="New vault PIN" type="password" inputMode="numeric" autoComplete="new-password" value={pin} onChange={e => setPin(e.target.value)} maxLength={12} className="w-full bg-neutral-950 p-3 rounded"/>
    <input aria-label="Confirm vault PIN" type="password" inputMode="numeric" autoComplete="new-password" value={confirmation} onChange={e => setConfirmation(e.target.value)} maxLength={12} className="w-full bg-neutral-950 p-3 rounded"/>
    {error && <p role="alert">{error}</p>}<button className="bg-emerald-600 px-4 py-2 rounded">Save PIN</button>
  </form></div>;
}
