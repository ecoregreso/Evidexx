/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React, { useState, useEffect, useRef, useMemo, useSyncExternalStore } from 'react';
import { Header } from './components/Header';
import { RecorderView } from './components/RecorderView';
import { VaultView } from './components/VaultView';
import { LedgerView } from './components/LedgerView';
import { SettingsView } from './components/SettingsView';
import { PinLockModal } from './components/PinLockModal';
import { CalculatorOverlay } from './components/CalculatorOverlay';
import { ForensicChatbot } from './components/ForensicChatbot';
import { VisualTimelineView } from './components/VisualTimelineView';
import { IncidentReportModal } from './components/IncidentReportModal';
import { AuthModal } from './components/AuthModal';
import { DownloadModal } from './components/DownloadModal';

import { vaultSession, configuredPin } from './services/vaultSession';
import { PinSetup } from './components/PinSetup';
import { dbService } from './services/db';
import { androidCall, isAndroidApp } from './services/android';
import { firebaseDb } from './services/firebaseDb';
import { hasConfirmedCloudBackup } from './services/desktopEvidenceBackup';
import { auth } from './lib/firebase';
import { onAuthStateChanged, User as FirebaseUser } from 'firebase/auth';
import { audioTranscriptionService } from './services/speechTranscription';
import { defaultEmergencySetup, tapGesture, type EmergencyRequest } from './services/emergencyCapture';
import { AppSettings, EvidenceRecord, LedgerBlock, ForensicIncidentReport, TranscriberDataPackage } from './types/evidence';
import { WifiOff, CheckCircle2, RefreshCw, Bot, ChevronUp, ChevronDown, Shield, ShieldAlert, Video, Mic, Smartphone, Download, ArrowDownToLine } from 'lucide-react';

export default function App() {
  const [activeTab, setActiveTab] = useState<'home' | 'recorder' | 'vault' | 'ledger' | 'settings'>('home');
  const [settings, setSettings] = useState<AppSettings | null>(null);
  const [evidenceList, setEvidenceList] = useState<EvidenceRecord[]>([]);
  const [ledgerBlocks, setLedgerBlocks] = useState<LedgerBlock[]>([]);
  const [isRecording, setIsRecording] = useState(false);
  const recordingRef = useRef(false);
  const [emergencyRequest, setEmergencyRequest] = useState<EmergencyRequest | null>(null);
  const emergencyPending = useRef(false);
  const emergencyGesture = settings?.emergencySetup?.gesture;
  const detectEmergencyTap = useMemo(() => tapGesture(emergencyGesture === 'double-tap' ? 2 : 3), [emergencyGesture, activeTab]);
  const [autoStartRecordingTrigger, setAutoStartRecordingTrigger] = useState<number>(0);
  const [autoStartAudioTrigger, setAutoStartAudioTrigger] = useState<number>(0);
  const [recorderSubView, setRecorderSubView] = useState<'video' | 'transcriber'>('video');
  const vault = useSyncExternalStore(vaultSession.subscribe, vaultSession.snapshot);
  const isVaultLocked = !vault.unlocked;
  const setIsVaultLocked = (locked: boolean) => locked ? vaultSession.lock() : vaultSession.unlock();
  const [startupError, setStartupError] = useState('');
  const [isPinModalOpen, setIsPinModalOpen] = useState(false);
  const [isCalculatorOverlayOpen, setIsCalculatorOverlayOpen] = useState(true);
  const [targetTabAfterUnlock, setTargetTabAfterUnlock] = useState<'vault' | 'settings' | null>(null);
  const [selectedChatbotEvidenceId, setSelectedChatbotEvidenceId] = useState<string | null>(null);

  // Chatbot floating widget state
  const [isChatbotOpen, setIsChatbotOpen] = useState(false);
  const [isChatbotCollapsed, setIsChatbotCollapsed] = useState(false);
  const [chatbotPosition, setChatbotPosition] = useState({ x: 0, y: 0 });
  const [incomingTranscriberPkg, setIncomingTranscriberPkg] = useState<TranscriberDataPackage | null>(null);
  const [isDragging, setIsDragging] = useState(false);
  const dragStart = useRef({ x: 0, y: 0 });
  const widgetStart = useRef({ x: 0, y: 0 });
  const [viewport, setViewport] = useState({ width: window.innerWidth, height: window.innerHeight });
  useEffect(() => {
    const resize = () => setViewport({ width: window.innerWidth, height: window.innerHeight });
    window.addEventListener('resize', resize);
    return () => window.removeEventListener('resize', resize);
  }, []);

  useEffect(() => {
    // Set initial position based on window width on first load
    setChatbotPosition({
      x: Math.max(10, window.innerWidth - 490),
      y: 90
    });
  }, []);

  const handleDragStart = (e: React.MouseEvent<HTMLDivElement> | React.TouchEvent<HTMLDivElement>) => {
    // Only allow drag on header background or text, not buttons
    if ((e.target as HTMLElement).closest('button') || (e.target as HTMLElement).closest('select')) return;
    setIsDragging(true);
    const clientX = 'touches' in e ? e.touches[0].clientX : e.clientX;
    const clientY = 'touches' in e ? e.touches[0].clientY : e.clientY;
    dragStart.current = { x: clientX, y: clientY };
    widgetStart.current = { x: chatbotPosition.x, y: chatbotPosition.y };
  };

  useEffect(() => {
    const handleDragMove = (e: MouseEvent | TouchEvent) => {
      if (!isDragging) return;
      
      const clientX = 'touches' in e ? e.touches[0].clientX : e.clientX;
      const clientY = 'touches' in e ? e.touches[0].clientY : e.clientY;
      
      const dx = clientX - dragStart.current.x;
      const dy = clientY - dragStart.current.y;
      
      let newX = widgetStart.current.x + dx;
      let newY = widgetStart.current.y + dy;
      
      const widgetWidth = Math.min(480, viewport.width - 20);
      const widgetHeight = isChatbotCollapsed ? 48 : Math.min(620, viewport.height - 100);
      newX = Math.max(5, Math.min(window.innerWidth - widgetWidth - 5, newX));
      newY = Math.max(5, Math.min(window.innerHeight - widgetHeight - 5, newY));
      
      setChatbotPosition({ x: newX, y: newY });
    };

    const handleDragEnd = () => {
      setIsDragging(false);
    };

    if (isDragging) {
      window.addEventListener('mousemove', handleDragMove);
      window.addEventListener('mouseup', handleDragEnd);
      window.addEventListener('touchmove', handleDragMove, { passive: false });
      window.addEventListener('touchend', handleDragEnd);
    }

    return () => {
      window.removeEventListener('mousemove', handleDragMove);
      window.removeEventListener('mouseup', handleDragEnd);
      window.removeEventListener('touchmove', handleDragMove);
      window.removeEventListener('touchend', handleDragEnd);
    };
  }, [isDragging, isChatbotCollapsed, viewport]);

  // Firebase Auth State
  const [currentUser, setCurrentUser] = useState<FirebaseUser | null>(null);
  const [isAuthModalOpen, setIsAuthModalOpen] = useState(false);

  // Modals for Timeline & Incident Report
  const [selectedTimelineEvidence, setSelectedTimelineEvidence] = useState<EvidenceRecord | null>(null);
  const [isTimelineOpen, setIsTimelineOpen] = useState(false);
  const [activeIncidentReport, setActiveIncidentReport] = useState<ForensicIncidentReport | null>(null);
  const [isDownloadModalOpen, setIsDownloadModalOpen] = useState(false);

  // Connectivity & Sync state
  const [isOnline, setIsOnline] = useState<boolean>(navigator.onLine);
  const [isSyncing, setIsSyncing] = useState(false);
  const [syncToast, setSyncToast] = useState<string | null>(null);

  // Triple-click physical / keyboard gesture tracking
  const keyPressTimestamps = useRef<number[]>([]);
  const autoLockTimerRef = useRef<number | null>(null);

  useEffect(() => {
    initApp().catch(error => setStartupError(error instanceof Error ? error.message : "Startup failed; existing evidence is retained."));

     // Firebase Auth listener
     const unsubscribeAuth = onAuthStateChanged(auth, (user) => {
       vaultSession.lock();
       setCurrentUser(user && !user.isAnonymous ? user : null);
     });

    const handleOnline = () => {
      setIsOnline(true);
      triggerAutoSync();
    };
    const handleOffline = () => {
      setIsOnline(false);
    };

    window.addEventListener('online', handleOnline);
    window.addEventListener('offline', handleOffline);

    // Keyboard physical shortcut listener (e.g. 3 quick Space presses)
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.code === 'Space' && !isRecording) {
        if (['INPUT', 'TEXTAREA'].includes((e.target as HTMLElement)?.tagName)) return;

        const now = Date.now();
        keyPressTimestamps.current = [...keyPressTimestamps.current.filter(t => now - t < 1500), now];

        if (keyPressTimestamps.current.length >= 3) {
          keyPressTimestamps.current = [];
          triggerQuickCapture('Physical Hotkey Trigger (3x Spacebar)');
        }
      }
    };

    window.addEventListener('keydown', handleKeyDown);

    return () => {
      vaultSession.lock();
      unsubscribeAuth();
      window.removeEventListener('online', handleOnline);
      window.removeEventListener('offline', handleOffline);
      window.removeEventListener('keydown', handleKeyDown);
      if (autoLockTimerRef.current) clearTimeout(autoLockTimerRef.current);
    };
  }, []);

  const initApp = async () => {
    await dbService.seedInitialDataIfEmpty();
    let loadedSettings = await dbService.getSettings();
    setSettings(loadedSettings);

    // Setup voice trigger listener on initial load
    if (loadedSettings.voiceTriggerEnabled) {
      audioTranscriptionService.setVoiceTriggerMode(
        true,
        loadedSettings.voiceTriggerPhrase,
        () => {
          triggerQuickCapture(`Voice Trigger Detected: "${loadedSettings.voiceTriggerPhrase}"`);
        }
      );
    }
  };

  // Dynamically update voice trigger listener whenever settings are modified
  useEffect(() => {
    if (settings?.voiceTriggerEnabled) {
      audioTranscriptionService.setVoiceTriggerMode(
        true,
        settings.voiceTriggerPhrase || 'start evidence',
        () => {
          triggerQuickCapture(`Voice shortcut detected: "${settings.voiceTriggerPhrase || 'help'}"`);
        }
      );
    } else {
      audioTranscriptionService.setVoiceTriggerMode(false, '', () => {});
    }
  }, [settings?.voiceTriggerEnabled, settings?.voiceTriggerPhrase]);

  useEffect(() => {
    if (!isAndroidApp()) return;
    const goHome = () => {
      if (activeTab === 'home') void androidCall('minimize');
      else setActiveTab('home');
    };
    const physicalTrigger = ((event: CustomEvent) => {
      if (!settings?.hardwareTriggerActive || isRecording || settings.simulatedHardwareTrigger !== event.detail.key) return;
      const now = Date.now();
      keyPressTimestamps.current = [...keyPressTimestamps.current.filter(time => now - time < 1500), now];
      if (keyPressTimestamps.current.length === 3) {
        keyPressTimestamps.current = [];
        triggerQuickCapture('Android volume-button trigger');
      }
    }) as EventListener;
    window.addEventListener('eviddex-navigate-home', goHome);
    window.addEventListener('eviddex-native-key', physicalTrigger);
    return () => {
      window.removeEventListener('eviddex-navigate-home', goHome);
      window.removeEventListener('eviddex-native-key', physicalTrigger);
    };
  }, [activeTab, isRecording, settings?.hardwareTriggerActive, settings?.simulatedHardwareTrigger]);

  const resetAutoLockTimer = () => {
    if (autoLockTimerRef.current) clearTimeout(autoLockTimerRef.current);
    if (settings && settings.autoLockMinutes > 0) {
      autoLockTimerRef.current = window.setTimeout(() => {
        setIsVaultLocked(true);
      }, settings.autoLockMinutes * 60 * 1000);
    }
  };

  const triggerQuickCapture = (source: string) => {
    if (recordingRef.current || emergencyPending.current) return;
    setActiveTab('recorder');
    setRecorderSubView('video');
    setAutoStartRecordingTrigger(Date.now());
    // Auto open calculator when evidence logger starts and runs in background
    setIsCalculatorOverlayOpen(true);
    setSyncToast(`Capture requested: ${source}`);
    setTimeout(() => setSyncToast(null), 3000);
  };

  const handleRecordingStateChange = (recording: boolean) => {
    // Used by the long-lived voice and keyboard listeners as well as the UI.
    recordingRef.current = recording;
    setIsRecording(recording);
  };

  const startEmergency = () => {
    if (recordingRef.current) {
      setActiveTab('recorder');
      return;
    }
    if (emergencyPending.current) return;
    emergencyPending.current = true;
    setRecorderSubView('video');
    setAutoStartRecordingTrigger(0);
    setAutoStartAudioTrigger(0);
    setEmergencyRequest({ id: crypto.randomUUID(), profile: settings?.emergencySetup ?? defaultEmergencySetup });
    setActiveTab('recorder');
  };

  const handleSelectTab = (tab: 'home' | 'recorder' | 'vault' | 'ledger' | 'settings') => {
    resetAutoLockTimer();
    setActiveTab(tab);
    if (isVaultLocked && ['vault', 'settings', 'ledger'].includes(tab)) { setIsCalculatorOverlayOpen(false); setIsPinModalOpen(true); }
  };

  const handlePinSuccess = () => {
    setIsVaultLocked(false);
    void handleRefreshData();
    setIsPinModalOpen(false);
    setIsCalculatorOverlayOpen(false);
    resetAutoLockTimer();
    if (isRecording) {
      setActiveTab('recorder');
    } else if (targetTabAfterUnlock) {
      setActiveTab(targetTabAfterUnlock);
      setTargetTabAfterUnlock(null);
    }
  };

  const handleLockVault = () => {
    setIsVaultLocked(true);
  };

  const handleRefreshData = async () => {
    if (!vaultSession.snapshot().unlocked) return;
    const lease = vaultSession.lease();
    const evidence = await dbService.getAllEvidence();
    const blocks = await dbService.getAllLedgerBlocks();
    if (!vaultSession.current(lease)) return;
    setEvidenceList(evidence); setLedgerBlocks(blocks);
  };

  useEffect(() => {
    if (isVaultLocked) {
      setEvidenceList([]); setLedgerBlocks([]); setIsChatbotOpen(false); setIncomingTranscriberPkg(null);
      setSelectedTimelineEvidence(null); setIsTimelineOpen(false); setActiveIncidentReport(null); setSelectedChatbotEvidenceId(null);
    }
  }, [vault.epoch, isVaultLocked]);

  // Cloud Sync to Firestore
  const triggerAutoSync = async () => {
    if (!navigator.onLine) return;
    if (!vaultSession.snapshot().unlocked) { setSyncToast("Unlock the vault before syncing saved evidence."); return; }
    const lease = vaultSession.lease();
    const owner = auth.currentUser?.uid;
    const requireSync = () => { vaultSession.require(lease); if (auth.currentUser?.uid !== owner) throw new Error("Account changed; sync cancelled."); };
    setIsSyncing(true);

    try {
      const all = await dbService.getAllEvidence();
      requireSync();
      const pending = all.filter(e => e.syncStatus === 'pending' || e.syncStatus === 'failed' ||
        ((e.cloudSynced || e.syncStatus === 'synced') && !hasConfirmedCloudBackup(e)));

      for (const rec of pending) {
        requireSync();
        if ((rec.cloudSynced || rec.syncStatus === 'synced') && !hasConfirmedCloudBackup(rec)) {
          // Legacy metadata-only or fabricated flags cannot certify media, even if media is missing.
          rec.syncStatus='pending';rec.cloudSynced=false;delete rec.cloudStorageKey;delete rec.lastSyncedAt;delete rec.cloudBackupReceipt;
          await dbService.saveEvidence(rec);requireSync();
        }
        if (isAndroidApp()) {
          if (!currentUser) throw new Error('Sign in to anchor metadata. Recordings remain on this device.');
          const saved = await Promise.race([
            firebaseDb.saveEvidenceToCloud(rec),
            new Promise<boolean>((resolve) => setTimeout(() => resolve(false), 10000))
          ]);
          if (!saved) throw new Error('Cloud metadata could not be confirmed. Local recording remains pending backup.');
          // Firestore has no binary media upload; never mark the recording backed up.
          continue;
        }
        const receipt = await firebaseDb.backupEvidence(rec, requireSync);
        requireSync();
        await dbService.saveEvidence({...rec,syncStatus:'synced',cloudStorageKey:receipt.storageKey,lastSyncedAt:receipt.verifiedAt,cloudSynced:true,cloudBackupReceipt:receipt});
      }

      await handleRefreshData();
      setSyncToast(
        isAndroidApp()
          ? `${pending.length} metadata records anchored. Media remains local; binary cloud backup is not configured.`
          : pending.length > 0
          ? `Auto-Sync Complete: ${pending.length} recordings uploaded and read back with matching SHA-256.`
          : 'Cloud Firestore Evidence Ledger is in sync.'
      );
      setTimeout(() => setSyncToast(null), 3500);
    } catch (error) {
      setSyncToast(error instanceof Error ? error.message : 'Backup could not be confirmed. Local recordings remain pending.');
      setTimeout(() => setSyncToast(null), 3000);
    } finally {
      setIsSyncing(false);
    }
  };

  // Voice command execution routed from Forensic Chatbot
  const handleExecuteVoiceCommand = (action: string, payload?: any) => {
    if (action === 'START_RECORDING') {
      triggerQuickCapture('Voice Command: Start Recording');
    } else if (action === 'STOP_RECORDING') {
      window.dispatchEvent(new CustomEvent('eviddex-stop-recording'));
      setSyncToast('Voice Command: Stopping capture and sealing evidence.');
      setTimeout(() => setSyncToast(null), 3000);
    } else if (action === 'ADD_BOOKMARK') {
      window.dispatchEvent(new CustomEvent('eviddex-add-bookmark', { detail: payload }));
    } else if (action === 'EXPORT_TIMELINE') {
      const targetEvidence = evidenceList[0] || null;
      setSelectedTimelineEvidence(targetEvidence);
      setIsTimelineOpen(true);
    } else if (action === 'CLOUD_ANCHOR') {
      triggerAutoSync();
    }
  };

  const pendingSyncCount = evidenceList.filter(e => e.syncStatus !== 'synced' || !hasConfirmedCloudBackup(e)).length;

  if (!settings) {
    return (
      <div className="min-h-screen bg-neutral-950 flex items-center justify-center text-neutral-400">
        <div className="flex items-center gap-3 font-mono text-sm">
          <RefreshCw className="h-5 w-5 animate-spin text-emerald-400" />
          <span>{startupError || "Initializing EVIDDEX..."}</span>
        </div>
      </div>
    );
  }

  return (
    <div
      className={`min-h-screen bg-neutral-950/25 text-neutral-100 flex flex-col font-sans antialiased selection:bg-emerald-600 selection:text-white ${
        settings.highContrast ? 'border-neutral-700' : ''
      }`}
      onClick={resetAutoLockTimer}
    >
      {/* Top Header */}
      <Header
        activeTab={activeTab}
        onSelectTab={handleSelectTab}
        isRecording={isRecording}
        isOnline={isOnline}
        isSyncing={isSyncing}
        pendingSyncCount={pendingSyncCount}
        onQuickSync={triggerAutoSync}
        onQuickRecord={() => {
          setActiveTab('recorder');
          setIsCalculatorOverlayOpen(false);
        }}
        voiceTriggerActive={settings.voiceTriggerEnabled}
        onOpenCalculatorOverlay={() => { vaultSession.lock(); setIsCalculatorOverlayOpen(true); }}
        currentUser={currentUser}
        onOpenAuthModal={() => setIsAuthModalOpen(true)}
        isChatbotOpen={isChatbotOpen}
        onToggleChatbot={() => { if (isVaultLocked) setIsPinModalOpen(true); else setIsChatbotOpen(!isChatbotOpen); }}
        onOpenDownloadModal={() => setIsDownloadModalOpen(true)}
      />

      {/* Sync Toast */}
      {syncToast && (
        <div className="fixed top-20 right-6 z-50 flex items-center gap-2 px-4 py-2.5 rounded-xl bg-neutral-900 border border-emerald-500/50 text-emerald-300 text-xs font-semibold shadow-2xl animate-in slide-in-from-top-2">
          <CheckCircle2 className="h-4 w-4 text-emerald-400 shrink-0" />
          <span>{syncToast}</span>
        </div>
      )}

      {/* Offline Banner */}
      {!isOnline && (
        <div className="bg-amber-950/70 border-b border-amber-800/80 px-4 py-2 text-center text-xs font-mono text-amber-300 flex items-center justify-center gap-2">
          <WifiOff className="h-3.5 w-3.5" />
          <span>OFFLINE OPERATION: All recorded footage is streaming locally into IndexedDB and sealed with SHA-256 blocks. Auto-sync will engage when network is restored.</span>
        </div>
      )}

      {/* Main Viewport Content */}
      <main className="flex-1 pb-16">
        {activeTab === 'home' && (
          <div className="max-w-4xl mx-auto p-4 sm:p-6 lg:p-8 flex flex-col items-center justify-center min-h-[70vh] space-y-8 animate-in fade-in duration-200">
            <div className="text-center space-y-3">
              <div className="flex flex-col items-center">
                <img
                  src="/Assets/eviddex_logo.png"
                  alt="EVIDDEX Logo"
                  className="h-20 sm:h-24 max-w-[320px] object-contain mb-3 touch-manipulation"
                  onPointerUp={event => {
                    if ((emergencyGesture === 'double-tap' || emergencyGesture === 'triple-tap') && event.pointerType === 'touch' &&
                        event.isPrimary && detectEmergencyTap(performance.now())) startEmergency();
                  }}
                  onError={(e) => {
                    e.currentTarget.style.display = 'none';
                    e.currentTarget.nextElementSibling?.classList.remove('hidden');
                  }}
                />
                <h2 className="hidden text-3xl sm:text-4xl font-extrabold tracking-tight text-white flex items-center justify-center gap-3">
                  <Shield className="h-9 w-9 text-emerald-400" />
                  <span>EVIDDEX</span>
                </h2>
              </div>
              <p className="text-sm sm:text-base text-neutral-400 max-w-xl mx-auto font-medium">
                professional grade incident documention for civilians
              </p>
            </div>

            <div className="flex flex-col md:flex-row items-center justify-center gap-8 w-full max-w-3xl">
              <button type="button" data-testid="home-emergency-capture" onClick={startEmergency}
                className="group flex min-h-48 w-full max-w-[320px] flex-col items-center justify-center gap-4 rounded-2xl border border-amber-400/50 bg-neutral-900 p-5 text-center transition hover:bg-neutral-800 md:h-[340px]">
                <ShieldAlert className="h-10 w-10 text-amber-400" />
                <span className="text-lg font-extrabold text-white">Emergency Mode</span>
                <span className="text-xs leading-relaxed text-neutral-300">Start camera, microphone, and captions. Keep Eviddex visible in your browser.</span>
                <span className="text-xs font-bold text-amber-300">Start Emergency Mode →</span>
              </button>
              {/* CARD 1: Video Evidence */}
              <button
                onClick={() => {
                  setRecorderSubView('video');
                  setActiveTab('recorder');
                  setAutoStartRecordingTrigger(Date.now());
                }}
                className="group relative overflow-hidden w-full max-w-[320px] h-[340px] rounded-2xl bg-neutral-800 shadow-2xl transition-all duration-300 hover:-translate-y-1.5 flex items-center justify-center border border-white/5 cursor-pointer"
              >
                {/* Rotating Border Gradient */}
                <div className="absolute inset-0 pointer-events-none overflow-hidden z-0 flex items-center justify-center">
                  <div className="absolute w-[240px] h-[160%] bg-gradient-to-r from-transparent via-rose-600 to-transparent animate-[rotation_481_4000ms_infinite_linear]" />
                </div>

                {/* Inner Card Content */}
                <div className="absolute inset-[3px] bg-gradient-to-br from-neutral-800 via-neutral-900 to-neutral-950 rounded-[13px] z-10 p-6 flex flex-col items-center justify-between text-center">
                  <div className="flex flex-col items-center">
                    <span className="inline-block bg-neutral-950/50 px-3 py-1 rounded-full border border-white/10 text-[10px] font-bold font-mono tracking-wider uppercase text-neutral-300 mb-4">
                      tamper-proof video
                    </span>
                    <Video className="h-10 w-10 text-rose-500 mb-3 animate-pulse" />
                    <p className="font-extrabold text-lg text-white tracking-tight">Record Video Evidence</p>
                  </div>
                  
                  <p className="text-neutral-400 text-xs leading-relaxed px-2">
                    Triggers immediate camera session & live ambient sound. Progressively sealed into the blockchain ledger.
                  </p>
                  
                  <p className="text-[10px] font-bold font-mono tracking-wider uppercase text-rose-400 mt-4 group-hover:text-rose-300 transition-colors">
                    INITIATE CAPTURE &rarr;
                  </p>
                </div>
              </button>

              {/* CARD 2: Standalone Audio Only */}
              <button
                onClick={() => {
                  setRecorderSubView('transcriber');
                  setActiveTab('recorder');
                  setAutoStartAudioTrigger(Date.now());
                }}
                className="group relative overflow-hidden w-full max-w-[320px] h-[340px] rounded-2xl bg-neutral-800 shadow-2xl transition-all duration-300 hover:-translate-y-1.5 flex items-center justify-center border border-white/5 cursor-pointer"
              >
                {/* Rotating Border Gradient */}
                <div className="absolute inset-0 pointer-events-none overflow-hidden z-0 flex items-center justify-center">
                  <div className="absolute w-[240px] h-[160%] bg-gradient-to-r from-transparent via-emerald-500 to-transparent animate-[rotation_481_4000ms_infinite_linear]" />
                </div>

                {/* Inner Card Content */}
                <div className="absolute inset-[3px] bg-gradient-to-br from-neutral-800 via-neutral-900 to-neutral-950 rounded-[13px] z-10 p-6 flex flex-col items-center justify-between text-center">
                  <div className="flex flex-col items-center">
                    <span className="inline-block bg-neutral-950/50 px-3 py-1 rounded-full border border-white/10 text-[10px] font-bold font-mono tracking-wider uppercase text-neutral-300 mb-4">
                      verbatim speech
                    </span>
                    <Mic className="h-10 w-10 text-emerald-400 mb-3 animate-pulse" />
                    <p className="font-extrabold text-lg text-white tracking-tight">Record Audio Only</p>
                  </div>
                  
                  <p className="text-neutral-400 text-xs leading-relaxed px-2">
                    Triggers immediate standalone audio microphone capture and real-time verbatim speech transcription.
                  </p>
                  
                  <p className="text-[10px] font-bold font-mono tracking-wider uppercase text-emerald-400 mt-4 group-hover:text-emerald-300 transition-colors">
                    INITIATE TRANSCRIBER &rarr;
                  </p>
                </div>
              </button>
            </div>

            {/* Install PWA & Download Android APK Action Hub */}
            <div className="w-full max-w-3xl rounded-2xl bg-neutral-900/90 border border-neutral-800 p-4 sm:p-5 flex flex-col sm:flex-row items-center justify-between gap-4 shadow-xl">
              <div className="flex items-center gap-3">
                <div className="p-2.5 rounded-xl bg-emerald-500/10 border border-emerald-500/20 text-emerald-400 shrink-0">
                  <Smartphone className="h-6 w-6" />
                </div>
                <div>
                  <h3 className="text-sm font-bold text-white flex items-center gap-2">
                    <span>Install Mobile App & Download APK</span>
                    <span className="text-[9px] font-mono font-bold bg-emerald-950 text-emerald-400 border border-emerald-800 px-1.5 py-0.5 rounded">
                      PWA + APK
                    </span>
                  </h3>
                  <p className="text-xs text-neutral-400 mt-0.5">
                    Instant 1-click home screen launch, full offline encrypted video storage, and native Android package.
                  </p>
                </div>
              </div>

              <div className="flex items-center gap-2.5 shrink-0 w-full sm:w-auto">
                <button
                  onClick={() => setIsDownloadModalOpen(true)}
                  className="flex-1 sm:flex-none py-2 px-4 rounded-xl bg-emerald-600 hover:bg-emerald-500 text-white font-bold text-xs flex items-center justify-center gap-2 shadow-md transition active:scale-95 cursor-pointer"
                >
                  <Download className="h-3.5 w-3.5" />
                  <span>Download / Install</span>
                </button>
                <a
                  href="/api/download/apk"
                  download="eviddex-android.apk"
                  className="py-2 px-3 rounded-xl bg-neutral-800 hover:bg-neutral-700 text-neutral-200 border border-neutral-700 font-semibold text-xs flex items-center justify-center gap-1.5 transition active:scale-95 cursor-pointer"
                  title="Direct Download APK"
                >
                  <ArrowDownToLine className="h-3.5 w-3.5 text-emerald-400" />
                  <span className="hidden sm:inline">Direct APK</span>
                </a>
              </div>
            </div>

            {/* Microstatus footer */}
            <div className="flex items-center gap-4 text-xs font-mono text-neutral-500">
              <span className="flex items-center gap-1.5">
                <span className={`h-1.5 w-1.5 rounded-full ${isOnline ? 'bg-emerald-400' : 'bg-amber-400 animate-pulse'}`} />
                <span>System: {isOnline ? (pendingSyncCount > 0 ? 'Online · Backup pending' : evidenceList.length > 0 ? 'Online · Backups confirmed' : 'Online') : 'Offline Mode'}</span>
              </span>
              <span>·</span>
              <span>Ledger Height: {ledgerBlocks.length} Blocks</span>
            </div>
          </div>
        )}

        {(activeTab === 'recorder' || isRecording || emergencyRequest) && (
          <div style={{ display: activeTab === 'recorder' ? undefined : 'none' }}>
          <RecorderView
            isRecording={isRecording}
            onRecordingStateChange={handleRecordingStateChange}
            onEvidenceCreated={(newRec) => {
              setEvidenceList(prev => [newRec, ...prev]);
              handleRefreshData();
              setSyncToast(`Evidence sealed: ${newRec.id} (${newRec.duration}s). Stored safely.`);
              setTimeout(() => setSyncToast(null), 3500);
            }}
            highContrast={settings.highContrast}
            fontSize={settings.fontSize}
            liveClosedCaptions={settings.liveClosedCaptions}
            ambientSoundDetection={settings.ambientSoundDetection}
            lockScreenRecordingEnabled={settings.lockScreenRecordingEnabled ?? true}
            autoStartTrigger={autoStartRecordingTrigger}
            emergencyRequest={emergencyRequest}
            onEmergencyHandled={() => { emergencyPending.current = false; setEmergencyRequest(null); }}
            onOpenChatbotWidget={() => {
              setIsChatbotOpen(true);
              setIsChatbotCollapsed(false);
            }}
            activeSubView={recorderSubView}
            onChangeSubView={setRecorderSubView}
            autoStartAudioTrigger={autoStartAudioTrigger}
            onDataSentToChatbot={(pkg) => {
              setIncomingTranscriberPkg(pkg);
              setIsChatbotOpen(true);
              setIsChatbotCollapsed(false);
            }}
          />
          </div>
        )}

        {activeTab === 'vault' && !isVaultLocked && (
          <VaultView
            evidenceList={evidenceList}
            isLocked={isVaultLocked}
            onUnlockRequest={() => {
              setIsPinModalOpen(true);
            }}
            onUnlockVault={() => setIsPinModalOpen(true)}
            onLockVault={handleLockVault}
            onRefreshEvidence={handleRefreshData}
            fontSize={settings?.fontSize || 'normal'}
          />
        )}

        {activeTab === 'ledger' && !isVaultLocked && (
          <LedgerView
            ledgerBlocks={ledgerBlocks}
            onRefreshLedger={handleRefreshData}
            fontSize={settings?.fontSize || 'normal'}
          />
        )}

        {activeTab === 'settings' && settings && !isVaultLocked && (
          <SettingsView
            settings={settings}
            onSettingsUpdate={(newSettings) => {
              setSettings(newSettings);
            }}
            onTestEmergencyTrigger={() => triggerQuickCapture('Recorder shortcut test')}
          />
        )}
      </main>

      {isVaultLocked && ['vault', 'settings', 'ledger'].includes(activeTab) && <div className="p-8 text-center"><p>The evidence vault is locked.</p><button className="mt-4 bg-emerald-600 px-5 py-3 rounded" onClick={() => { setIsCalculatorOverlayOpen(false); setIsPinModalOpen(true); }}>Unlock vault</button></div>}
      {/* Movable Floating Forensic Chatbot Widget */}
      {isChatbotOpen && !isVaultLocked && (
        <div
          style={{
            position: 'fixed',
            left: `${chatbotPosition.x}px`,
            top: `${chatbotPosition.y}px`,
            width: `${Math.min(480, viewport.width - 20)}px`,
            height: isChatbotCollapsed ? '48px' : `${Math.max(200, Math.min(620, viewport.height - 100))}px`,
            zIndex: 45,
          }}
          className="bg-slate-900 border border-slate-700 rounded-2xl shadow-2xl flex flex-col overflow-hidden animate-in fade-in zoom-in-95 duration-150 backdrop-blur-md"
        >
          {/* Draggable Header Titlebar */}
          <div
            onMouseDown={handleDragStart}
            onTouchStart={handleDragStart}
            className="bg-slate-950 border-b border-slate-800 px-4 py-3 flex items-center justify-between cursor-move select-none shrink-0"
          >
            <div className="flex items-center space-x-2">
              <Bot className="w-4 h-4 text-emerald-400 animate-pulse" />
              <span className="text-xs font-bold font-mono text-white tracking-wide uppercase">
                Forensic Assistant
              </span>
              <span className="h-1.5 w-1.5 rounded-full bg-emerald-500 animate-ping" />
            </div>
            <div className="flex items-center space-x-2">
              <button
                onClick={() => setIsChatbotCollapsed(!isChatbotCollapsed)}
                className="p-1 hover:bg-slate-800 rounded transition text-slate-400 hover:text-white"
                title={isChatbotCollapsed ? "Expand Widget" : "Minimize Widget"}
              >
                {isChatbotCollapsed ? <ChevronDown className="w-3.5 h-3.5" /> : <ChevronUp className="w-3.5 h-3.5" />}
              </button>
              <button
                onClick={() => setIsChatbotOpen(false)}
                className="p-1 hover:bg-slate-800 rounded transition text-slate-400 hover:text-rose-400 font-bold"
                title="Close Chatbot"
              >
                &times;
              </button>
            </div>
          </div>

          {/* Chat Content Panel */}
          {!isChatbotCollapsed && (
            <div className="flex-1 overflow-hidden">
              <ForensicChatbot
                activeEvidenceRecord={evidenceList.find((e) => e.id === selectedChatbotEvidenceId) || evidenceList[0] || null}
                evidenceList={evidenceList}
                onSelectEvidenceRecord={(record) => setSelectedChatbotEvidenceId(record.id)}
                onExecuteCommand={handleExecuteVoiceCommand}
                onOpenTimeline={() => {
                  const targetEvidence = evidenceList.find((e) => e.id === selectedChatbotEvidenceId) || evidenceList[0] || null;
                  setSelectedTimelineEvidence(targetEvidence);
                  setIsTimelineOpen(true);
                }}
                onOpenReport={(report) => { if (vaultSession.snapshot().unlocked) setActiveIncidentReport(report); }}
                onUpdateEvidenceRecord={(updated) => {
                  setEvidenceList((prev) => prev.map((e) => (e.id === updated.id ? updated : e)));
                }}
                incomingTranscriberPackage={incomingTranscriberPkg}
              />
            </div>
          )}
        </div>
      )}

      {/* Floating Chat Trigger Button when Closed */}
      {!isChatbotOpen && !isVaultLocked && (
        <button
          onClick={() => {
            setIsChatbotOpen(true);
            setIsChatbotCollapsed(false);
          }}
          className="fixed bottom-6 right-6 z-40 p-4 rounded-full bg-emerald-600 hover:bg-emerald-500 text-white shadow-2xl transition-all duration-200 active:scale-95 group flex items-center gap-2 hover:px-5 border border-emerald-500/30"
          title="Open Forensic Chatbot Widget"
        >
          <Bot className="w-6 h-6 text-white group-hover:rotate-12 transition-transform" />
          <span className="max-w-0 overflow-hidden group-hover:max-w-xs transition-all duration-300 text-xs font-bold font-mono tracking-wider uppercase whitespace-nowrap">
            Forensic AI
          </span>
        </button>
      )}

      {/* Visual Timeline Modal */}
      {isTimelineOpen && !isVaultLocked && (
        <VisualTimelineView
          evidence={selectedTimelineEvidence || evidenceList[0] || null}
          onClose={() => setIsTimelineOpen(false)}
        />
      )}

      {/* Forensic Incident Report Modal */}
      {activeIncidentReport && !isVaultLocked && (
        <IncidentReportModal
          report={activeIncidentReport}
          onClose={() => setActiveIncidentReport(null)}
        />
      )}

      {/* Firebase Authentication Modal */}
      <AuthModal
        user={currentUser}
        isOpen={isAuthModalOpen}
        onClose={() => setIsAuthModalOpen(false)}
      />

      {/* Calculator Screen Overlay (Covert calculator screen disguise) */}
      <CalculatorOverlay
        isOpen={isCalculatorOverlayOpen && configuredPin(settings.pinCode)}
        correctPin={settings.pinCode}
        mfaEnabled={Boolean(settings?.mfaEnabled)}
        onUnlock={handlePinSuccess}
        isRecording={isRecording}
      />

      {!configuredPin(settings.pinCode) && <PinSetup onSaved={async pin => { const updated = await dbService.saveSettings({ pinCode: pin, pinConfigured: true }); setSettings(updated); }} />}
      {/* Fallback PIN Lock Modal */}
      <PinLockModal
        isOpen={isPinModalOpen && configuredPin(settings.pinCode)}
        correctPin={settings.pinCode}
        mfaEnabled={Boolean(settings?.mfaEnabled)}
        onSuccess={handlePinSuccess}
        onClose={() => {
          setIsPinModalOpen(false);
          setTargetTabAfterUnlock(null);
        }}
      />

      {/* Download & PWA Install Modal */}
      <DownloadModal
        isOpen={isDownloadModalOpen}
        onClose={() => setIsDownloadModalOpen(false)}
      />
    </div>
  );
}
