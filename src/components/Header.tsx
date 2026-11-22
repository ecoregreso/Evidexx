import React, { useState, useRef, useEffect } from 'react';
import {
  Shield,
  Video,
  FolderLock,
  Blocks,
  Sliders,
  Wifi,
  WifiOff,
  RefreshCw,
  Calculator,
  ChevronDown,
  Radio,
  Bot,
  User,
  Sparkles,
  CloudCheck,
  Home,
  Download
} from 'lucide-react';
import { User as FirebaseUser } from 'firebase/auth';

interface HeaderProps {
  activeTab: 'home' | 'recorder' | 'vault' | 'ledger' | 'settings';
  onSelectTab: (tab: 'home' | 'recorder' | 'vault' | 'ledger' | 'settings') => void;
  isRecording: boolean;
  isOnline: boolean;
  isSyncing: boolean;
  pendingSyncCount: number;
  onQuickSync: () => void;
  onQuickRecord: () => void;
  voiceTriggerActive: boolean;
  onOpenCalculatorOverlay: () => void;
  currentUser: FirebaseUser | null;
  onOpenAuthModal: () => void;
  isChatbotOpen: boolean;
  onToggleChatbot: () => void;
  onOpenDownloadModal?: () => void;
}

export const Header: React.FC<HeaderProps> = ({
  activeTab,
  onSelectTab,
  isRecording,
  isOnline,
  isSyncing,
  pendingSyncCount,
  onQuickSync,
  onQuickRecord,
  voiceTriggerActive,
  onOpenCalculatorOverlay,
  currentUser,
  onOpenAuthModal,
  isChatbotOpen,
  onToggleChatbot,
  onOpenDownloadModal
}) => {
  const [dropdownOpen, setDropdownOpen] = useState(false);
  const dropdownRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const handleClickOutside = (event: MouseEvent) => {
      if (dropdownRef.current && !dropdownRef.current.contains(event.target as Node)) {
        setDropdownOpen(false);
      }
    };

    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setDropdownOpen(false);
      }
    };

    if (dropdownOpen) {
      document.addEventListener('mousedown', handleClickOutside);
      document.addEventListener('keydown', handleKeyDown);
    }
    return () => {
      document.removeEventListener('mousedown', handleClickOutside);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [dropdownOpen]);

  const handleNavClick = (tab: 'home' | 'recorder' | 'vault' | 'ledger' | 'settings') => {
    onSelectTab(tab);
    setDropdownOpen(false);
  };

  return (
    <header className="sticky top-0 z-40 w-full border-b border-neutral-800 bg-neutral-950/95 backdrop-blur-md">
      <div className="mx-auto flex h-16 max-w-7xl items-center justify-between px-4 max-[400px]:px-2 sm:px-6 lg:px-8">
        {/* Top-Left: Dropdown Menu Trigger & Brand Wordmark */}
        <div className="relative flex items-center gap-3" ref={dropdownRef}>
          <button
            onClick={() => setDropdownOpen(!dropdownOpen)}
            aria-expanded={dropdownOpen}
            aria-label="Navigation and system controls menu"
            className={`flex items-center gap-2 px-3 py-2 max-[400px]:px-2 max-[400px]:min-h-11 rounded-xl border text-sm font-semibold transition-all active:scale-95 ${
              dropdownOpen
                ? 'bg-neutral-800 border-neutral-600 text-white'
                : 'bg-neutral-900/90 border-neutral-800 text-neutral-200 hover:border-neutral-700 hover:bg-neutral-800'
            }`}
          >
            <div className="flex items-center gap-2">
              <img
                src="/Assets/eviddex_logo.png"
                alt="EVIDDEX"
                className="h-5.5 sm:h-6 max-w-[130px] max-[400px]:max-w-[100px] object-contain"
                onError={(e) => {
                  e.currentTarget.style.display = 'none';
                  e.currentTarget.nextElementSibling?.classList.remove('hidden');
                }}
              />
              <div className="hidden flex items-center gap-1.5">
                <div className="flex h-5 w-5 items-center justify-center rounded-lg bg-neutral-800 border border-neutral-700 text-emerald-400">
                  <Shield className="h-3.5 w-3.5" />
                </div>
                <span className="font-bold tracking-tight text-white">EVIDDEX</span>
              </div>
            </div>
            <ChevronDown className={`h-4 w-4 text-neutral-400 transition-transform duration-200 ${dropdownOpen ? 'rotate-180 text-emerald-400' : ''}`} />
          </button>

          {/* Top-Left Dropdown Menu Drawer */}
          {dropdownOpen && (
            <div className="absolute left-0 top-full mt-2 w-72 sm:w-80 rounded-2xl border border-neutral-800 bg-neutral-900/95 backdrop-blur-xl shadow-2xl p-3 space-y-3 z-50 animate-in fade-in slide-in-from-top-2 duration-150">
              <a href="/offline-vault/" target="_blank" rel="noopener noreferrer" className="block rounded-xl px-3 py-3 text-xs font-semibold text-emerald-300 hover:bg-neutral-800">
                Encrypted offline recorder ↗
                <span className="block mt-1 text-neutral-400 font-normal">PIN-encrypted browser vault and call documentation</span>
              </a>
              {/* Navigation Group */}
              <div className="space-y-1">
                <span className="px-3 text-[10px] font-mono uppercase tracking-wider text-neutral-500 font-bold block">
                  Application Views
                </span>

                <button
                  onClick={() => handleNavClick('home')}
                  className={`w-full flex items-center justify-between px-3 py-2 rounded-xl text-xs font-semibold transition-colors ${
                    activeTab === 'home'
                      ? 'bg-neutral-800 text-white border border-neutral-700'
                      : 'text-neutral-300 hover:bg-neutral-800/60 hover:text-white'
                  }`}
                >
                  <div className="flex items-center gap-2.5">
                    <Home className="h-4 w-4 text-emerald-400" />
                    <span>Home Console</span>
                  </div>
                </button>

                <button
                  onClick={() => handleNavClick('recorder')}
                  className={`w-full flex items-center justify-between px-3 py-2 rounded-xl text-xs font-semibold transition-colors ${
                    activeTab === 'recorder'
                      ? 'bg-neutral-800 text-white border border-neutral-700'
                      : 'text-neutral-300 hover:bg-neutral-800/60 hover:text-white'
                  }`}
                >
                  <div className="flex items-center gap-2.5">
                    <Video className="h-4 w-4 text-emerald-400" />
                    <span>Evidence Recorder</span>
                  </div>
                  {isRecording && (
                    <span className="flex items-center gap-1 text-[10px] font-mono text-rose-400 bg-rose-950/80 px-2 py-0.5 rounded border border-rose-800">
                      <span className="h-1.5 w-1.5 rounded-full bg-rose-500 animate-ping" />
                      REC
                    </span>
                  )}
                </button>

                <button
                  onClick={() => handleNavClick('vault')}
                  className={`w-full flex items-center justify-between px-3 py-2 rounded-xl text-xs font-semibold transition-colors ${
                    activeTab === 'vault'
                      ? 'bg-neutral-800 text-white border border-neutral-700'
                      : 'text-neutral-300 hover:bg-neutral-800/60 hover:text-white'
                  }`}
                >
                  <div className="flex items-center gap-2.5">
                    <FolderLock className="h-4 w-4 text-purple-400" />
                    <span>Evidence Vault</span>
                  </div>
                </button>

                <button
                  onClick={() => handleNavClick('ledger')}
                  className={`w-full flex items-center justify-between px-3 py-2 rounded-xl text-xs font-semibold transition-colors ${
                    activeTab === 'ledger'
                      ? 'bg-neutral-800 text-white border border-neutral-700'
                      : 'text-neutral-300 hover:bg-neutral-800/60 hover:text-white'
                  }`}
                >
                  <div className="flex items-center gap-2.5">
                    <Blocks className="h-4 w-4 text-amber-400" />
                    <span>Blockchain Ledger</span>
                  </div>
                </button>

                <button
                  onClick={() => handleNavClick('settings')}
                  className={`w-full flex items-center justify-between px-3 py-2 rounded-xl text-xs font-semibold transition-colors ${
                    activeTab === 'settings'
                      ? 'bg-neutral-800 text-white border border-neutral-700'
                      : 'text-neutral-300 hover:bg-neutral-800/60 hover:text-white'
                  }`}
                >
                  <div className="flex items-center gap-2.5">
                    <Sliders className="h-4 w-4 text-neutral-400" />
                    <span>Settings</span>
                  </div>
                </button>
              </div>

              {/* Calculator Shortcut */}
              <div className="pt-2 border-t border-neutral-800 space-y-1">
                <button
                  onClick={() => {
                    setDropdownOpen(false);
                    onOpenCalculatorOverlay();
                  }}
                  className="w-full flex items-center justify-between px-3 py-2 rounded-xl text-xs font-semibold text-neutral-200 hover:bg-neutral-800/60 hover:text-white transition-colors"
                >
                  <div className="flex items-center gap-2.5">
                    <Calculator className="h-4 w-4 text-amber-400" />
                    <span>Calculator</span>
                  </div>
                </button>

                <button
                  onClick={() => {
                    setDropdownOpen(false);
                    onOpenDownloadModal?.();
                  }}
                  className="w-full flex items-center justify-between px-3 py-2 rounded-xl text-xs font-semibold text-emerald-300 hover:bg-neutral-800/60 transition-colors"
                >
                  <div className="flex items-center gap-2.5">
                    <Download className="h-4 w-4 text-emerald-400" />
                    <span>Download App & APK</span>
                  </div>
                  <span className="text-[10px] font-mono bg-emerald-950 px-1.5 py-0.5 rounded border border-emerald-800 text-emerald-400">
                    PWA
                  </span>
                </button>
              </div>
            </div>
          )}
        </div>

        {/* Center: Desktop Navigation Bar */}
        <nav className="hidden lg:flex items-center gap-1 bg-neutral-900/80 border border-neutral-800/80 p-1 rounded-xl">
          <button
            onClick={() => onSelectTab('home')}
            className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition flex items-center space-x-1.5 ${
              activeTab === 'home' ? 'bg-neutral-800 text-white shadow-sm' : 'text-neutral-400 hover:text-neutral-200'
            }`}
          >
            <Home className="w-3.5 h-3.5 text-emerald-400" />
            <span>Home</span>
          </button>

          <button
            onClick={() => onSelectTab('recorder')}
            className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition flex items-center space-x-1.5 ${
              activeTab === 'recorder' ? 'bg-neutral-800 text-white shadow-sm' : 'text-neutral-400 hover:text-neutral-200'
            }`}
          >
            <Video className="w-3.5 h-3.5 text-emerald-400" />
            <span>Recorder</span>
          </button>

          <button
            onClick={() => onSelectTab('vault')}
            className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition flex items-center space-x-1.5 ${
              activeTab === 'vault' ? 'bg-neutral-800 text-white shadow-sm' : 'text-neutral-400 hover:text-neutral-200'
            }`}
          >
            <FolderLock className="w-3.5 h-3.5 text-purple-400" />
            <span>Vault</span>
          </button>

          <button
            onClick={() => onSelectTab('ledger')}
            className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition flex items-center space-x-1.5 ${
              activeTab === 'ledger' ? 'bg-neutral-800 text-white shadow-sm' : 'text-neutral-400 hover:text-neutral-200'
            }`}
          >
            <Blocks className="w-3.5 h-3.5 text-amber-400" />
            <span>Ledger</span>
          </button>
        </nav>

        {/* Right Section: Firebase Auth & Cloud Sync & Chatbot Toggle */}
        <div className="flex shrink-0 items-center gap-2.5 max-[400px]:gap-1">
          {/* Download / Install App */}
          <button
            onClick={onOpenDownloadModal}
            className="flex items-center justify-center gap-1.5 px-2.5 max-[400px]:px-2 max-[400px]:min-w-9 max-[400px]:min-h-11 sm:px-3 py-1.5 rounded-lg bg-neutral-900 border border-neutral-800 text-xs font-semibold text-neutral-300 hover:border-emerald-500/50 hover:text-white transition active:scale-95 cursor-pointer"
            title="Download Android APK or Install PWA"
          >
            <Download className="w-3.5 h-3.5 text-emerald-400" />
            <span className="hidden lg:inline">Install / APK</span>
          </button>

          {/* AI Chatbot Floating Widget Toggle */}
          <button
            onClick={onToggleChatbot}
            className={`flex items-center justify-center gap-1.5 px-3 max-[400px]:px-2 max-[400px]:min-w-9 max-[400px]:min-h-11 py-1.5 rounded-lg border text-xs font-semibold transition active:scale-95 ${
              isChatbotOpen
                ? 'bg-emerald-600/25 border-emerald-500 text-emerald-300 font-bold shadow-md'
                : 'bg-neutral-900 border-neutral-800 text-neutral-300 hover:border-neutral-700'
            }`}
            title="Toggle floating AI Forensic Chatbot widget"
          >
            <Bot className={`w-3.5 h-3.5 ${isChatbotOpen ? 'text-emerald-400 animate-bounce' : 'text-emerald-500'}`} />
            <span className="hidden lg:inline">AI Chatbot</span>
          </button>

          {/* Cloud Sync Button */}
          <button
            onClick={onQuickSync}
            disabled={isSyncing}
            className="flex items-center justify-center gap-1.5 px-3 max-[400px]:px-2 max-[400px]:min-w-9 max-[400px]:min-h-11 py-1.5 rounded-lg bg-neutral-900 border border-neutral-800 text-xs font-mono text-neutral-300 hover:border-neutral-700 transition"
            aria-label="Cloud Sync"
          >
            <RefreshCw className={`w-3.5 h-3.5 text-emerald-400 ${isSyncing ? 'animate-spin' : ''}`} />
            <span className="hidden lg:inline">Cloud Sync</span>
          </button>

          {/* User Auth Button */}
          <button
            onClick={onOpenAuthModal}
            className="flex items-center justify-center gap-2 px-3 max-[400px]:px-2 max-[400px]:min-w-9 max-[400px]:min-h-11 py-1.5 rounded-lg bg-emerald-600/10 hover:bg-emerald-600/20 border border-emerald-500/30 text-emerald-300 text-xs font-semibold transition"
            aria-label={currentUser ? `Account: ${currentUser.displayName || currentUser.email || 'Signed in'}` : 'Sign In'}
          >
            {currentUser?.photoURL ? (
              <img src={currentUser.photoURL} alt="User" className="w-4 h-4 rounded-full" />
            ) : (
              <User className="w-3.5 h-3.5 text-emerald-400" />
            )}
            <span className="truncate max-w-[100px] hidden lg:inline">
              {currentUser ? (currentUser.displayName?.split(' ')[0] || 'Account') : 'Sign In'}
            </span>
          </button>
        </div>
      </div>
    </header>
  );
};
