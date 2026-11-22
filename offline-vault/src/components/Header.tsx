import React from 'react';
import { Shield, Video, FolderLock, Database, Settings, Calculator, Bot, Cloud, CloudOff, PhoneCall, ShieldCheck } from 'lucide-react';
import { User as FirebaseUser } from 'firebase/auth';

interface HeaderProps {
  activeTab: 'home' | 'recorder' | 'call' | 'vault' | 'ledger' | 'settings';
  setActiveTab: (tab: 'home' | 'recorder' | 'call' | 'vault' | 'ledger' | 'settings') => void;
  isRecording: boolean;
  onQuickRecord: () => void;
  onOpenCalculator: () => void;
  onOpenChatbot: () => void;
  onOpenPermissionsSync: () => void;
  currentUser: FirebaseUser | null;
  onOpenAuth: () => void;
  isOnline: boolean;
}

export const Header: React.FC<HeaderProps> = ({
  activeTab,
  setActiveTab,
  isRecording,
  onQuickRecord,
  onOpenCalculator,
  onOpenChatbot,
  onOpenPermissionsSync,
  currentUser,
  onOpenAuth,
  isOnline
}) => {
  return (
    <header className="sticky top-0 z-40 bg-neutral-950/90 backdrop-blur-md border-b border-neutral-800/80 px-4 py-3 flex flex-wrap gap-3 items-center justify-between">
      {/* Brand */}
      <div className="flex items-center space-x-3 cursor-pointer" onClick={() => setActiveTab('home')}>
        <div className="w-9 h-9 rounded-xl bg-gradient-to-tr from-emerald-600 to-teal-400 flex items-center justify-center shadow-lg shadow-emerald-950/50">
          <Shield className="w-5 h-5 text-white stroke-[2.5]" />
        </div>
        <div>
          <div className="flex items-center space-x-2">
            <span className="font-extrabold tracking-wider text-base text-white font-mono">EVIDDEX</span>
            <span className="text-[10px] uppercase font-mono px-1.5 py-0.5 rounded bg-emerald-500/10 text-emerald-400 border border-emerald-500/20 font-bold">PRO</span>
          </div>
          <p className="text-[11px] text-neutral-400 font-sans hidden sm:block">Incident Documentation</p>
        </div>
      </div>

      {/* Navigation Tabs */}
      <nav className="order-3 flex w-full overflow-x-auto items-center space-x-1 bg-neutral-900/80 p-1 rounded-xl border border-neutral-800 xl:order-none xl:w-auto">
        <button
          onClick={() => setActiveTab('home')}
          className={`px-3 py-1.5 rounded-lg text-xs font-medium transition flex items-center space-x-1.5 ${
            activeTab === 'home'
              ? 'bg-neutral-800 text-white shadow-sm'
              : 'text-neutral-400 hover:text-white hover:bg-neutral-800/50'
          }`}
        >
          <span>Home</span>
        </button>

        <button
          onClick={() => setActiveTab('recorder')}
          className={`px-3 py-1.5 rounded-lg text-xs font-medium transition flex items-center space-x-1.5 ${
            activeTab === 'recorder'
              ? 'bg-neutral-800 text-white shadow-sm'
              : 'text-neutral-400 hover:text-white hover:bg-neutral-800/50'
          }`}
        >
          <Video className="w-3.5 h-3.5" />
          <span>Recorder</span>
          {isRecording && <span className="w-2 h-2 rounded-full bg-rose-500 animate-ping"></span>}
        </button>

        <button
          onClick={() => setActiveTab('call')}
          className={`px-3 py-1.5 rounded-lg text-xs font-medium transition flex items-center space-x-1.5 ${
            activeTab === 'call'
              ? 'bg-neutral-800 text-white shadow-sm'
              : 'text-neutral-400 hover:text-white hover:bg-neutral-800/50'
          }`}
        >
          <PhoneCall className="w-3.5 h-3.5 text-emerald-400" />
          <span>Call Recorder</span>
        </button>

        <button
          onClick={() => setActiveTab('vault')}
          className={`px-3 py-1.5 rounded-lg text-xs font-medium transition flex items-center space-x-1.5 ${
            activeTab === 'vault'
              ? 'bg-neutral-800 text-white shadow-sm'
              : 'text-neutral-400 hover:text-white hover:bg-neutral-800/50'
          }`}
        >
          <FolderLock className="w-3.5 h-3.5" />
          <span>Vault</span>
        </button>

        <button
          onClick={() => setActiveTab('ledger')}
          className={`px-3 py-1.5 rounded-lg text-xs font-medium transition flex items-center space-x-1.5 ${
            activeTab === 'ledger'
              ? 'bg-neutral-800 text-white shadow-sm'
              : 'text-neutral-400 hover:text-white hover:bg-neutral-800/50'
          }`}
        >
          <Database className="w-3.5 h-3.5" />
          <span>Ledger</span>
        </button>

        <button
          onClick={() => setActiveTab('settings')}
          className={`px-3 py-1.5 rounded-lg text-xs font-medium transition flex items-center space-x-1.5 ${
            activeTab === 'settings'
              ? 'bg-neutral-800 text-white shadow-sm'
              : 'text-neutral-400 hover:text-white hover:bg-neutral-800/50'
          }`}
        >
          <Settings className="w-3.5 h-3.5" />
          <span>Settings</span>
        </button>
      </nav>

      {/* Action Utilities */}
      <div className="ml-auto flex w-full justify-end items-center space-x-2 sm:w-auto">
        {/* Browser recording permissions Quick Button */}
        <button
          onClick={onOpenPermissionsSync}
          title="Browser recording permissions"
          className="p-2 rounded-xl bg-neutral-900 border border-neutral-800 hover:border-emerald-500/50 text-emerald-400 transition"
        >
          <ShieldCheck className="w-4 h-4" />
        </button>

        {/* Stealth Calculator Quick Disguise */}
        <button
          onClick={onOpenCalculator}
          title="Stealth Calculator Disguise"
          className="p-2 rounded-xl bg-neutral-900 border border-neutral-800 hover:border-neutral-700 text-neutral-300 hover:text-white transition"
        >
          <Calculator className="w-4 h-4" />
        </button>

        {/* AI Forensic Analyst Button */}
        <button
          onClick={onOpenChatbot}
          title="AI Forensic Analyst"
          className="p-2 rounded-xl bg-neutral-900 border border-neutral-800 hover:border-neutral-700 text-teal-400 hover:text-teal-300 transition"
        >
          <Bot className="w-4 h-4" />
        </button>

        {/* Cloud Account Status */}
        <button
          onClick={onOpenAuth}
          title={currentUser ? `Signed in as ${currentUser.email || 'User'}` : 'Cloud Sync Account'}
          className="p-2 rounded-xl bg-neutral-900 border border-neutral-800 hover:border-neutral-700 text-neutral-300 hover:text-white transition flex items-center space-x-1"
        >
          {currentUser ? (
            <Cloud className="w-4 h-4 text-emerald-400" />
          ) : (
            <CloudOff className="w-4 h-4 text-neutral-500" />
          )}
        </button>

        {/* Mobile Quick Record / Primary Action */}
        <button
          onClick={onQuickRecord}
          className={`px-3 py-1.5 rounded-xl font-medium text-xs flex items-center space-x-1.5 shadow-md transition ${
            isRecording
              ? 'bg-rose-600 hover:bg-rose-700 text-white animate-pulse'
              : 'bg-emerald-600 hover:bg-emerald-500 text-white'
          }`}
        >
          <Video className="w-3.5 h-3.5" />
          <span>{isRecording ? 'Recording' : 'Capture'}</span>
        </button>
      </div>
    </header>
  );
};
