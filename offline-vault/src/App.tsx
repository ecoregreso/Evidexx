import React, { useState, useEffect, useRef, useSyncExternalStore } from 'react';
import { Header } from './components/Header';
import { RecorderView } from './components/RecorderView';
import { CallRecorderView } from './components/CallRecorderView';
import { PermissionsSyncModal } from './components/PermissionsSyncModal';
import { VaultView } from './components/VaultView';
import { LedgerView } from './components/LedgerView';
import { SettingsView } from './components/SettingsView';
import { PinLockModal } from './components/PinLockModal';
import { CalculatorOverlay } from './components/CalculatorOverlay';
import { ForensicChatbot } from './components/ForensicChatbot';
import { AuthModal } from './components/AuthModal';

import { dbService } from './services/db';
import { vaultSession } from './services/vaultSession';
import { stopActiveCapture } from './services/durableRecorder';
import { auth } from './lib/firebase';
import { onAuthStateChanged, User as FirebaseUser } from 'firebase/auth';
import { AppSettings, EvidenceRecord, LedgerBlock, PermissionSyncStatus } from './types/evidence';
import { Video, Mic, ShieldCheck, PhoneCall } from 'lucide-react';

export default function App() {
  const [activeTab, setActiveTab] = useState<'home' | 'recorder' | 'call' | 'vault' | 'ledger' | 'settings'>('home');
  const [settings, setSettings] = useState<AppSettings>({
    masterPin: '',
    decoyPin: '',
    stealthModeEnabled: false,
    autoCloudBackup: false,
    transcriptionLanguage: 'en',
    biometricEnabled: false
  });
  const [permissionStatus, setPermissionStatus] = useState<PermissionSyncStatus>({
    microphone: false,
    phoneState: false,
    accessibilityService: false,
    notifications: false,
    batteryOptimizationIgnored: false,
    overlayPermission: false,
    consentJurisdiction: 'two-party',
    autoAudioDisclosure: false
  });
  const [isPermissionsModalOpen, setIsPermissionsModalOpen] = useState(false);
  const [evidenceList, setEvidenceList] = useState<EvidenceRecord[]>([]);
  const [ledgerBlocks, setLedgerBlocks] = useState<LedgerBlock[]>([]);
  const [isRecording, setIsRecording] = useState(false);
  const [recorderSubView, setRecorderSubView] = useState<'video' | 'transcriber'>('video');

  const sessionMode=useSyncExternalStore(vaultSession.subscribe,vaultSession.snapshot);
  const isVaultLocked=sessionMode==='locked';
  const isDecoySession=sessionMode==='decoy';
  const [closing,setClosing]=useState(false);
  const [sessionEpoch,setSessionEpoch]=useState(0);
  const [pending,setPending]=useState<EvidenceRecord[]>([]);
  const [appError,setAppError]=useState('');
  const [captureTab,setCaptureTab]=useState<'recorder'|'call'|null>(null);
  const lockPromise=useRef<Promise<void>|null>(null);
  const desiredTab=useRef<typeof activeTab>('vault');
  const [isPinModalOpen, setIsPinModalOpen] = useState(false);
  const [isCalculatorOverlayOpen, setIsCalculatorOverlayOpen] = useState(false);

  const [isChatbotOpen, setIsChatbotOpen] = useState(false);
  const [selectedChatbotEvidenceId, setSelectedChatbotEvidenceId] = useState<string | null>(null);

  const [currentUser, setCurrentUser] = useState<FirebaseUser | null>(null);
  const [isAuthModalOpen, setIsAuthModalOpen] = useState(false);
  const [isOnline, setIsOnline] = useState<boolean>(navigator.onLine);

  useEffect(() => {
    void initApp().catch(e=>setAppError(String(e)));

    let previousUid:string|null|undefined;
    const unsubscribeAuth = onAuthStateChanged(auth, (user) => {
      if(previousUid!==undefined && previousUid!==(user?.uid||null))void secureLock();
      previousUid=user?.uid||null;
      setCurrentUser(user);
    });

    const handleOnline = () => setIsOnline(true);
    const handleOffline = () => setIsOnline(false);
    window.addEventListener('online', handleOnline);
    window.addEventListener('offline', handleOffline);

    return () => {
      unsubscribeAuth();
      window.removeEventListener('online', handleOnline);
      window.removeEventListener('offline', handleOffline);
    };
  }, []);

  const initApp = async () => {
    const loadedSettings = await dbService.getSettings();
    setSettings(loadedSettings);

    if (loadedSettings.stealthModeEnabled) {
      setIsCalculatorOverlayOpen(true);
    }

  };

  const refreshData = async () => {
    const lease=vaultSession.lease();
    const evidence = await dbService.getAllEvidence();
    const ledger = await dbService.getAllLedgerBlocks();
    const interrupted=await dbService.getPending();vaultSession.require(lease);
    setEvidenceList(evidence);
    setLedgerBlocks(ledger);
    setPending(interrupted);
  };

  useEffect(()=>{
    setEvidenceList([]);setLedgerBlocks([]);setPending([]);setSelectedChatbotEvidenceId(null);setIsChatbotOpen(false);setSessionEpoch(n=>n+1);
    if(sessionMode==='master')void refreshData().catch(e=>{if(vaultSession.snapshot()==='master')setAppError(String(e));});
  },[sessionMode]);

  const secureLock=()=>{
    vaultSession.cancelUnlocks();
    if(lockPromise.current)return lockPromise.current;
    setClosing(true);setIsChatbotOpen(false);setSelectedChatbotEvidenceId(null);setEvidenceList([]);setLedgerBlocks([]);setPending([]);
    lockPromise.current=(async()=>{try{await stopActiveCapture();}catch(e){setAppError(String(e));}finally{
      vaultSession.lock();setActiveTab('home');setCaptureTab(null);setIsRecording(false);setSessionEpoch(n=>n+1);setClosing(false);lockPromise.current=null;
    }})();return lockPromise.current;
  };
  useEffect(()=>{
    const hide=()=>{if(document.visibilityState==='hidden')void secureLock();};const page=()=>{void secureLock();};
    document.addEventListener('visibilitychange',hide);window.addEventListener('pagehide',page);
    return()=>{document.removeEventListener('visibilitychange',hide);window.removeEventListener('pagehide',page);};
  },[]);

  const navigate=(tab:typeof activeTab)=>{
    if(tab!=='home' && sessionMode!=='master'){
      if(isDecoySession && (tab==='vault'||tab==='ledger')){setActiveTab(tab);return;}
      desiredTab.current=tab;setIsPinModalOpen(true);return;
    }
    if(captureTab && (tab==='recorder'||tab==='call') && tab!==captureTab){setActiveTab(captureTab);return;}
    setActiveTab(tab);
  };
  const captureState=(tab:'recorder'|'call',active:boolean)=>{
    setIsRecording(active);setCaptureTab(active?tab:null);
    if(!active && !lockPromise.current && vaultSession.snapshot()==='master')void refreshData().catch(e=>setAppError(String(e)));
  };

  const handleQuickRecord = (type: 'video' | 'audio' = 'video') => {
    setRecorderSubView(type === 'video' ? 'video' : 'transcriber');
    navigate('recorder');
  };

  const handleOpenVaultTab = () => {
    navigate('vault');
  };

  const handleUnlock = (isDecoy: boolean) => {
    setIsPinModalOpen(false);
    setIsCalculatorOverlayOpen(false);
    setActiveTab(isDecoy?'vault':desiredTab.current);
  };

  const handleIncidentSealed = (record: EvidenceRecord) => {
    if(lockPromise.current||vaultSession.snapshot()!=='master')return;
    void refreshData().catch(e=>setAppError(String(e)));
    setActiveTab('vault');
  };

  return (
    <div className="min-h-screen bg-neutral-950 text-neutral-100 flex flex-col font-sans selection:bg-emerald-600 selection:text-white">
      <div className="px-4 py-2 text-xs border-b border-neutral-800 flex flex-wrap justify-between gap-2">
        <span>Encrypted offline workspace · recordings stay in this browser vault</span>
        <a href="/" target="_blank" rel="noopener noreferrer" className="text-emerald-300">Open desktop companion ↗</a>
      </div>
      <Header
        activeTab={activeTab}
        setActiveTab={navigate}
        isRecording={isRecording}
        onQuickRecord={() => handleQuickRecord('video')}
        onOpenCalculator={() => {void secureLock().then(()=>setIsCalculatorOverlayOpen(true));}}
        onOpenChatbot={() => {if(sessionMode==='master')setIsChatbotOpen(!isChatbotOpen);else if(!isDecoySession)setIsPinModalOpen(true);}}
        onOpenPermissionsSync={() => setIsPermissionsModalOpen(true)}
        currentUser={currentUser}
        onOpenAuth={() => setIsAuthModalOpen(true)}
        isOnline={isOnline}
      />

      <div className="px-4 py-2 flex justify-between gap-3 text-xs font-mono border-b border-neutral-800">
        <span>{closing?'STOPPING CAPTURE AND LOCKING…':isVaultLocked?'VAULT LOCKED':isDecoySession?'VAULT OPEN':'VAULT UNLOCKED'}</span>
        <button onClick={()=>{if(isVaultLocked){desiredTab.current='vault';setIsPinModalOpen(true);}else void secureLock();}}>{isVaultLocked?'Unlock / Set up vault':'Lock vault'}</button>
      </div>
      {appError&&<div role="alert" className="p-4 text-rose-300 text-xs">{appError}<button className="ml-4" onClick={()=>setAppError('')}>Dismiss</button></div>}
      {sessionMode==='master'&&!closing&&pending.length>0&&!isRecording&&<div className="p-4 space-y-2 text-xs border-b border-amber-500/30">
        <p>Interrupted captures: original committed chunks are retained. Recovery seals a clearly labeled partial recording.</p>
        {pending.map(r=><div key={r.id}>{r.title} · {r.chunks.length} committed chunks <button className="ml-3 text-amber-300" onClick={()=>{void dbService.recover(r.id).then(()=>refreshData()).catch(e=>setAppError(String(e)));}}>Recover partial capture</button></div>)}
      </div>}

      <main className="flex-1 pb-16">
        {activeTab === 'home' && (
          <div className="max-w-4xl mx-auto p-4 sm:p-6 space-y-6">
            <div className="text-center py-6 sm:py-10 space-y-3">
              <div className="inline-flex items-center space-x-2 px-3 py-1 rounded-full bg-emerald-500/10 border border-emerald-500/20 text-emerald-400 text-xs font-mono font-bold uppercase tracking-wider">
                <ShieldCheck className="w-3.5 h-3.5" />
                <span>Forensic Integrity Protocol V2</span>
              </div>
              <h1 className="text-3xl sm:text-5xl font-extrabold tracking-tight text-white font-mono">
                EVIDDEX
              </h1>
              <p className="text-sm sm:text-base text-neutral-400 max-w-xl mx-auto font-sans leading-relaxed">
                Digital evidence recording with durable encrypted browser storage, recoverable committed chunks, and media/content integrity checks.
              </p>
            </div>

            <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
              <div
                onClick={() => handleQuickRecord('video')}
                className="bg-neutral-900 border border-neutral-800 hover:border-emerald-500/50 rounded-3xl p-6 cursor-pointer transition shadow-xl group space-y-4 relative overflow-hidden"
              >
                <div className="w-12 h-12 rounded-2xl bg-rose-500/10 border border-rose-500/20 flex items-center justify-center text-rose-400 group-hover:scale-105 transition">
                  <Video className="w-6 h-6" />
                </div>
                <div>
                  <div className="text-xs font-mono font-bold text-rose-400 uppercase tracking-wider">VIDEO & AMBIENT</div>
                  <h3 className="text-lg font-bold text-white mt-1">Record Video Evidence</h3>
                  <p className="text-xs text-neutral-400 mt-1 leading-relaxed">
                    Camera video with microphone audio, speech logs, GPS coordinates, and real-time SHA-256 chunk hashing.
                  </p>
                </div>
                <div className="pt-2 text-xs font-mono font-bold text-rose-400 flex items-center space-x-1 group-hover:translate-x-1 transition">
                  <span>START VIDEO →</span>
                </div>
              </div>

              <div
                onClick={() => handleQuickRecord('audio')}
                className="bg-neutral-900 border border-neutral-800 hover:border-teal-500/50 rounded-3xl p-6 cursor-pointer transition shadow-xl group space-y-4 relative overflow-hidden"
              >
                <div className="w-12 h-12 rounded-2xl bg-teal-500/10 border border-teal-500/20 flex items-center justify-center text-teal-400 group-hover:scale-105 transition">
                  <Mic className="w-6 h-6" />
                </div>
                <div>
                  <div className="text-xs font-mono font-bold text-teal-400 uppercase tracking-wider">VERBATIM SPEECH</div>
                  <h3 className="text-lg font-bold text-white mt-1">Record Audio Only</h3>
                  <p className="text-xs text-neutral-400 mt-1 leading-relaxed">
                    Microphone sound with live verbatim speech-to-text transcripts, timestamp bookmarks, and tamper-evident Merkle roots.
                  </p>
                </div>
                <div className="pt-2 text-xs font-mono font-bold text-teal-400 flex items-center space-x-1 group-hover:translate-x-1 transition">
                  <span>INITIATE TRANSCRIBER →</span>
                </div>
              </div>

              <div
                onClick={() => navigate('call')}
                className="bg-neutral-900 border border-neutral-800 hover:border-emerald-500/50 rounded-3xl p-6 cursor-pointer transition shadow-xl group space-y-4 relative overflow-hidden"
              >
                <div className="w-12 h-12 rounded-2xl bg-emerald-500/10 border border-emerald-500/20 flex items-center justify-center text-emerald-400 group-hover:scale-105 transition">
                  <PhoneCall className="w-6 h-6" />
                </div>
                <div>
                  <div className="text-xs font-mono font-bold text-emerald-400 uppercase tracking-wider">OFFICIAL TELEPHONY</div>
                  <h3 className="text-lg font-bold text-white mt-1">Record Phone Call</h3>
                  <p className="text-xs text-neutral-400 mt-1 leading-relaxed">
                    Record microphone audio with contact labels, transcript logs, and bookmarks. Native telephone-line capture and remote-party consent are not provided.
                  </p>
                </div>
                <div className="pt-2 text-xs font-mono font-bold text-emerald-400 flex items-center space-x-1 group-hover:translate-x-1 transition">
                  <span>LAUNCH CALL RECORDER →</span>
                </div>
              </div>
            </div>

            <div className="bg-neutral-900/80 border border-neutral-800 rounded-3xl p-6 shadow-xl space-y-4">
              <div className="flex flex-col sm:flex-row justify-between items-start sm:items-center gap-2">
                <div>
                  <h3 className="text-base font-bold text-white font-mono">Your Evidence Workspace</h3>
                  <p className="text-xs text-neutral-400 font-mono">
                    {sessionMode==='master'&&!closing ? `${evidenceList.length} total records (${evidenceList.filter(e=>e.isSealed).length} sealed) · ${ledgerBlocks.length} ledger blocks` : 'Unlock the vault to view your evidence workspace.'}
                  </p>
                </div>
                <div className="flex space-x-2 w-full sm:w-auto">
                  <button
                    onClick={handleOpenVaultTab}
                    className="flex-1 sm:flex-none px-4 py-2 bg-neutral-800 hover:bg-neutral-700 text-white rounded-xl text-xs font-mono font-semibold transition"
                  >
                    Open Vault
                  </button>
                  <button
                    onClick={() => navigate('ledger')}
                    className="flex-1 sm:flex-none px-4 py-2 bg-neutral-800 hover:bg-neutral-700 text-white rounded-xl text-xs font-mono font-semibold transition"
                  >
                    View Ledger
                  </button>
                </div>
              </div>
            </div>
          </div>
        )}

        {sessionMode==='master'&&(activeTab === 'recorder'||captureTab==='recorder') && (<div hidden={closing||activeTab!=='recorder'}>
          <RecorderView
            onIncidentSealed={handleIncidentSealed}
            subView={recorderSubView}
            onCaptureStateChange={active=>captureState('recorder',active)}
          />
        </div>)}

        {sessionMode==='master'&&(activeTab === 'call'||captureTab==='call') && (<div hidden={closing||activeTab!=='call'}>
          <CallRecorderView
            onCallSealed={handleIncidentSealed}
            permissionStatus={permissionStatus}
            onOpenPermissionsSync={() => setIsPermissionsModalOpen(true)}
            onCaptureStateChange={active=>captureState('call',active)}
          />
        </div>)}

        {(sessionMode==='master'||isDecoySession)&&!closing&&activeTab === 'vault' && (
          <VaultView
            key={sessionEpoch}
            evidenceList={isDecoySession ? [] : evidenceList}
            onSelectChatbotEvidence={(id) => {
              setSelectedChatbotEvidenceId(id);
              setIsChatbotOpen(true);
            }}
            onRefresh={()=>{void refreshData().catch(e=>setAppError(String(e)));}}
          />
        )}

        {(sessionMode==='master'||isDecoySession)&&!closing&&activeTab === 'ledger' && (
          <LedgerView
            key={sessionEpoch}
            blocks={isDecoySession?[]:ledgerBlocks}
            onRefresh={()=>{if(!isDecoySession)void refreshData().catch(e=>setAppError(String(e)));}}
          />
        )}

        {sessionMode==='master'&&!closing&&activeTab === 'settings' && (
          <SettingsView
            settings={settings}
            onUpdateSettings={setSettings}
            currentUser={currentUser}
            onOpenAuth={() => setIsAuthModalOpen(true)}
            onBeforeSignOut={secureLock}
          />
        )}
      </main>

      <ForensicChatbot
        key={sessionEpoch}
        isOpen={isChatbotOpen&&sessionMode==='master'&&!closing}
        onClose={() => setIsChatbotOpen(false)}
        evidenceList={sessionMode==='master'&&!closing?evidenceList:[]}
        selectedEvidenceId={selectedChatbotEvidenceId}
        onSelectEvidence={setSelectedChatbotEvidenceId}
      />

      <CalculatorOverlay
        isOpen={isCalculatorOverlayOpen}
        onClose={() => setIsCalculatorOverlayOpen(false)}
        onUnlockVault={handleUnlock}
      />

      <PinLockModal
        isOpen={isPinModalOpen}
        onClose={() => setIsPinModalOpen(false)}
        onUnlock={handleUnlock}
      />

      <PermissionsSyncModal
        isOpen={isPermissionsModalOpen}
        onClose={() => setIsPermissionsModalOpen(false)}
        status={permissionStatus}
        onUpdateStatus={setPermissionStatus}
      />

      <AuthModal
        isOpen={isAuthModalOpen}
        onClose={() => setIsAuthModalOpen(false)}
        onSuccess={() => {
          refreshData();
        }}
      />
    </div>
  );
}
