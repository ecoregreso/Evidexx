import React, { useState } from 'react';
import { Settings, Lock, Shield, Cloud, User, LogOut, CheckCircle2 } from 'lucide-react';
import { AppSettings } from '../types/evidence';
import { User as FirebaseUser } from 'firebase/auth';
import { auth } from '../lib/firebase';
import { dbService } from '../services/db';
import { vaultSession } from '../services/vaultSession';

interface SettingsViewProps {
  settings: AppSettings;
  onUpdateSettings: (newSettings: AppSettings) => void;
  currentUser: FirebaseUser | null;
  onOpenAuth: () => void;
  onBeforeSignOut:()=>Promise<void>;
}

export const SettingsView: React.FC<SettingsViewProps> = ({
  settings,
  onUpdateSettings,
  currentUser,
  onOpenAuth,
  onBeforeSignOut
}) => {
  const [masterPin, setMasterPin] = useState(settings.masterPin);
  const [decoyPin, setDecoyPin] = useState(settings.decoyPin);
  const [stealthMode, setStealthMode] = useState(settings.stealthModeEnabled);
  const [autoBackup, setAutoBackup] = useState(settings.autoCloudBackup);
  const [savedSuccess, setSavedSuccess] = useState(false);
  const [currentPin,setCurrentPin]=useState('');
  const [error,setError]=useState('');

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');setSavedSuccess(false);
    try {
    const lease=vaultSession.lease();
    if(masterPin||decoyPin)await dbService.changePins(currentPin,masterPin,decoyPin);
    const updated: AppSettings = {
      ...settings,
      masterPin:'',
      decoyPin:'',
      stealthModeEnabled: stealthMode,
      autoCloudBackup: autoBackup
    };
    await dbService.saveSettings(updated);
    vaultSession.require(lease);setCurrentPin('');setMasterPin('');setDecoyPin('');
    onUpdateSettings(updated);
    setSavedSuccess(true);
    setTimeout(() => setSavedSuccess(false), 2500);
    }catch(e){setError(e instanceof Error?e.message:String(e));}
  };

  const handleSignOut = async () => {
    await onBeforeSignOut();await auth.signOut();
  };

  return (
    <div className="max-w-3xl mx-auto p-4 space-y-4">
      <div className="bg-neutral-900 border border-neutral-800 rounded-3xl p-5 shadow-xl">
        <h2 className="text-xl font-bold font-mono tracking-wide text-white flex items-center space-x-2">
          <Settings className="w-5 h-5 text-emerald-400" />
          <span>VAULT & SYSTEM SECURITY</span>
        </h2>
        <p className="text-xs text-neutral-400">Configure authentication credentials, duress disguises, and cloud synchronization</p>
      </div>

      <form onSubmit={handleSave} className="space-y-4">
        {error&&<p role="alert" className="text-xs text-rose-300">{error}</p>}
        <label className="block text-xs">Current master PIN (only for credential changes)<input aria-label="Current master PIN" type="password" autoComplete="off" value={currentPin} onChange={e=>setCurrentPin(e.target.value)} className="block p-3 bg-neutral-950 rounded-xl"/></label>
        <div className="bg-neutral-900/90 border border-neutral-800 rounded-3xl p-5 shadow-lg space-y-4">
          <div className="flex items-center space-x-2 text-sm font-mono font-bold text-white">
            <Lock className="w-4 h-4 text-emerald-400" />
            <span>PIN CODE CONFIGURATION</span>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
            <div>
              <label className="block text-xs font-mono text-neutral-400 mb-1.5">New master PIN (leave both blank to keep)</label>
              <input
                type="password"
                maxLength={12}
                value={masterPin}
                onChange={(e) => setMasterPin(e.target.value)}
                className="w-full bg-neutral-950 border border-neutral-800 rounded-2xl px-4 py-2.5 text-sm font-mono text-white tracking-widest focus:outline-none focus:border-emerald-500"
              />
              <span className="text-[10px] text-neutral-500">6–12 digits. Protects the encrypted browser vault; no reset bypass.</span>
            </div>

            <div>
              <label className="block text-xs font-mono text-neutral-400 mb-1.5">New distinct decoy PIN</label>
              <input
                type="password"
                maxLength={12}
                value={decoyPin}
                onChange={(e) => setDecoyPin(e.target.value)}
                className="w-full bg-neutral-950 border border-neutral-800 rounded-2xl px-4 py-2.5 text-sm font-mono text-white tracking-widest focus:outline-none focus:border-rose-500"
              />
              <span className="text-[10px] text-neutral-500">Under duress: reveals an empty benign view.</span>
            </div>
          </div>
        </div>

        <div className="bg-neutral-900/90 border border-neutral-800 rounded-3xl p-5 shadow-lg space-y-4">
          <div className="flex items-center space-x-2 text-sm font-mono font-bold text-white">
            <Shield className="w-4 h-4 text-teal-400" />
            <span>STEALTH & COUNTER-COERCION</span>
          </div>

          <label className="flex items-center justify-between p-3 rounded-2xl bg-neutral-950 border border-neutral-800 cursor-pointer">
            <div>
              <div className="text-xs font-mono text-white font-bold">Auto-Launch Calculator Disguise</div>
              <div className="text-[11px] text-neutral-400">Launch into a working calculator to mask the application from surveillance.</div>
            </div>
            <input
              type="checkbox"
              checked={stealthMode}
              onChange={(e) => setStealthMode(e.target.checked)}
              className="w-4 h-4 text-emerald-600 rounded bg-neutral-800 border-neutral-700 focus:ring-0"
            />
          </label>
        </div>

        <div className="bg-neutral-900/90 border border-neutral-800 rounded-3xl p-5 shadow-lg space-y-4">
          <div className="flex items-center space-x-2 text-sm font-mono font-bold text-white">
            <Cloud className="w-4 h-4 text-emerald-400" />
            <span>FIREBASE CLOUD SYNCHRONIZATION</span>
          </div>

          {currentUser ? (
            <div className="p-4 rounded-2xl bg-neutral-950 border border-neutral-800 flex items-center justify-between">
              <div className="flex items-center space-x-3">
                <div className="w-10 h-10 rounded-full bg-emerald-600/20 border border-emerald-500/30 flex items-center justify-center text-emerald-400">
                  <User className="w-5 h-5" />
                </div>
                <div>
                  <div className="text-xs font-mono text-white font-bold">{currentUser.email || 'Cloud User'}</div>
                  <div className="text-[10px] text-emerald-400 font-mono">ACCOUNT CONNECTED — MEDIA BACKUP NOT VERIFIED</div>
                </div>
              </div>
              <button
                type="button"
                onClick={handleSignOut}
                className="px-3 py-1.5 bg-neutral-800 hover:bg-neutral-700 text-neutral-300 rounded-xl text-xs font-mono flex items-center space-x-1"
              >
                <LogOut className="w-3.5 h-3.5" />
                <span>Sign Out</span>
              </button>
            </div>
          ) : (
            <div className="p-4 rounded-2xl bg-neutral-950 border border-neutral-800 flex items-center justify-between">
              <div>
                <div className="text-xs font-mono text-white font-bold">Cloud Backup Account Required</div>
                <div className="text-[10px] text-neutral-400">Account connection does not establish recording backup.</div>
              </div>
              <button
                type="button"
                onClick={onOpenAuth}
                className="px-4 py-2 bg-emerald-600 hover:bg-emerald-500 text-white rounded-xl text-xs font-mono font-bold"
              >
                Sign In / Register
              </button>
            </div>
          )}
        </div>

        <div className="flex items-center justify-between">
          {savedSuccess && (
            <span className="text-xs font-mono text-emerald-400 flex items-center space-x-1">
              <CheckCircle2 className="w-4 h-4" />
              <span>Security settings successfully applied.</span>
            </span>
          )}
          <button
            type="submit"
            className="ml-auto px-6 py-3 bg-emerald-600 hover:bg-emerald-500 text-white rounded-2xl text-xs font-mono font-bold shadow-lg shadow-emerald-950 transition active:scale-95"
          >
            SAVE CONFIGURATION
          </button>
        </div>
      </form>
    </div>
  );
};
