import { vaultSession, matchesVaultPin } from '../services/vaultSession';
import { enrollVaultFactor, authenticateVaultFactor, hasVaultFactor } from '../services/vaultFactor';
import React, { useState, useEffect } from 'react';
import {
  Sliders,
  Shield,
  Key,
  Fingerprint,
  Mic,
  Camera,
  Type,
  Eye,
  Bell,
  RefreshCw,
  Cpu,
  CheckCircle,
  HelpCircle,
  Save,
  Volume2,
  Smartphone,
  Lock,
  EyeOff
} from 'lucide-react';
import { AppSettings } from '../types/evidence';
import { dbService } from '../services/db';
import { androidCall, isAndroidApp } from '../services/android';
import { AndroidConnectionSettings } from './AndroidConnectionSettings';
import { EmergencySetup } from './EmergencySetup';

interface SettingsViewProps {
  settings: AppSettings;
  onSettingsUpdate: (newSettings: AppSettings) => void;
  onTestEmergencyTrigger: () => void;
}

export const SettingsView: React.FC<SettingsViewProps> = ({
  settings,
  onSettingsUpdate,
  onTestEmergencyTrigger
}) => {
  const [form, setForm] = useState<AppSettings>(settings);
  const [currentPin, setCurrentPin] = useState('');
  const [newPin, setNewPin] = useState('');
  const [savedSuccess, setSavedSuccess] = useState(false);
  const [permissionFeedback, setPermissionFeedback] = useState<string | null>(null);
  const [permissionStates, setPermissionStates] = useState<{
    camera: string;
    microphone: string;
    storage: string;
    speech: string;
  }>({
    camera: 'checking',
    microphone: 'checking',
    storage: 'granted',
    speech: 'supported'
  });

  useEffect(() => {
    setForm(settings);
    checkSystemPermissions();
  }, [settings]);

  const checkSystemPermissions = async () => {
    try {
      if (isAndroidApp()) {
        const states = await androidCall('permissions');
        const config = await androidCall('configGet');
        setPermissionStates({ ...states, storage: 'granted', speech: config.speechAvailable ? 'supported' : 'unsupported' });
        return;
      }
      if (navigator.permissions && navigator.permissions.query) {
        try {
          const cam = await navigator.permissions.query({ name: 'camera' as PermissionName });
          const mic = await navigator.permissions.query({ name: 'microphone' as PermissionName });
          setPermissionStates(prev => ({
            ...prev,
            camera: cam.state,
            microphone: mic.state
          }));
        } catch {
          // Some browsers restrict camera/mic query
        }
      }
      if ('SpeechRecognition' in window || 'webkitSpeechRecognition' in window) {
        setPermissionStates(prev => ({ ...prev, speech: 'supported' }));
      } else {
        setPermissionStates(prev => ({ ...prev, speech: 'unsupported' }));
      }
    } catch {
      // ignore
    }
  };

  const handleSave = async (e?: React.FormEvent) => {
    if (e) e.preventDefault();
    const lease = vaultSession.lease();
    if (newPin && (!/^[0-9]{6,12}$/.test(newPin) || !matchesVaultPin(currentPin, settings.pinCode))) { setPermissionFeedback('Enter your current PIN and a new PIN with 6 to 12 digits.'); return; }
    try {
      if (form.mfaEnabled && !settings.mfaEnabled && !isAndroidApp()) { if (hasVaultFactor()) await authenticateVaultFactor(); else await enrollVaultFactor(); }
      vaultSession.require(lease);
      const updated = await dbService.saveSettings({ ...form, pinCode: newPin || settings.pinCode, pinConfigured: true });
      vaultSession.require(lease);
      setCurrentPin(''); setNewPin('');
    onSettingsUpdate(updated);
    setSavedSuccess(true);
    setTimeout(() => setSavedSuccess(false), 2500);
    } catch(e) { setPermissionFeedback(e instanceof Error ? e.message : 'Preferences could not be saved.'); }
  };

  const requestHardwarePermissions = async () => {
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ video: true, audio: true });
      stream.getTracks().forEach(t => t.stop());
      setPermissionStates(prev => ({ ...prev, camera: 'granted', microphone: 'granted' }));
      setPermissionFeedback('Camera and microphone access granted successfully.');
      setTimeout(() => setPermissionFeedback(null), 4000);
    } catch {
      setPermissionFeedback('Camera or microphone permission was declined in your browser settings.');
      setTimeout(() => setPermissionFeedback(null), 4000);
    }
  };

  return (
    <div className="w-full max-w-4xl mx-auto px-4 sm:px-6 lg:px-8 py-6 space-y-8">
      {/* Header */}
      <div className="border-b border-neutral-800 pb-4 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h1 className="text-xl sm:text-2xl font-bold tracking-tight text-white flex items-center gap-2.5">
            <Sliders className="h-6 w-6 text-emerald-400" />
            <span>Settings & Accessibility</span>
          </h1>
          <p className="text-xs sm:text-sm text-neutral-400 mt-1">
            Configure vault security, hands-free voice triggers, gesture shortcuts, and system permissions.
          </p>
        </div>

        <button
          onClick={() => handleSave()}
          className="flex items-center gap-2 py-2.5 px-5 rounded-xl bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-semibold shadow-md transition-all active:scale-95 whitespace-nowrap self-start sm:self-auto"
        >
          <Save className="h-4 w-4" />
          <span>Save Preferences</span>
        </button>
      </div>

      {permissionFeedback && (
        <div className="p-3.5 rounded-xl bg-neutral-900 border border-neutral-700 text-neutral-200 text-xs font-medium flex items-center justify-between">
          <span>{permissionFeedback}</span>
          <button onClick={() => setPermissionFeedback(null)} className="text-neutral-400 hover:text-white ml-2 text-xs">✕</button>
        </div>
      )}

      {savedSuccess && (
        <div className="p-3.5 rounded-xl bg-emerald-950/40 border border-emerald-800/80 text-emerald-300 text-xs font-medium flex items-center gap-2 animate-in fade-in">
          <CheckCircle className="h-4 w-4" />
          <span>Preferences saved successfully and applied to active session.</span>
        </div>
      )}

      {/* Settings Grid */}
      <div className="space-y-6">
        {isAndroidApp() && <AndroidConnectionSettings />}
        {/* Section 1: Vault Security & Multi-Factor Access */}
        <div className="p-6 rounded-2xl bg-neutral-900 border border-neutral-800 space-y-4">
          <h2 className="text-sm font-bold text-white flex items-center gap-2">
            <Key className="h-4 w-4 text-emerald-400" />
            <span>Vault Security & Authentication</span>
          </h2>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
            <div className="space-y-1.5">
              <label className="text-xs text-neutral-300 font-medium">
                New vault PIN (6–12 digits)
              </label>
              <input
                type="password"
                maxLength={12}
                value={newPin}
                onChange={(e) => setNewPin(e.target.value)}
                className="w-full rounded-xl bg-neutral-950 border border-neutral-800 px-3.5 py-2.5 text-sm font-mono text-white tracking-widest focus:outline-none focus:border-emerald-500"
              />
              <input aria-label="Current vault PIN" placeholder="Current PIN to change it" type="password" autoComplete="current-password" value={currentPin} onChange={e => setCurrentPin(e.target.value)} className="w-full rounded bg-neutral-950 p-3"/>
              <span className="text-[11px] text-neutral-500">
                Leave blank to keep your existing PIN.
              </span>
            </div>

            <div className="space-y-1.5">
              <label className="text-xs text-neutral-300 font-medium">
                Auto-Lock Inactivity Timeout
              </label>
              <select
                value={form.autoLockMinutes}
                onChange={(e) => setForm({ ...form, autoLockMinutes: Number(e.target.value) })}
                className="w-full rounded-xl bg-neutral-950 border border-neutral-800 px-3.5 py-2.5 text-sm text-white focus:outline-none focus:border-emerald-500"
              >
                <option value={1}>1 Minute</option>
                <option value={5}>5 Minutes (Recommended)</option>
                <option value={15}>15 Minutes</option>
                <option value={30}>30 Minutes</option>
              </select>
            </div>
          </div>

          <div className="flex items-center justify-between pt-2 border-t border-neutral-800">
            <div>
              <span className="text-xs font-semibold text-neutral-200 block">
                Multi-Factor Authentication (Biometric Token Prompt)
              </span>
              <span className="text-[11px] text-neutral-400">
                Requires secondary biometric or security key validation when opening vault.
              </span>
            </div>
            <input
              type="checkbox"
              checked={form.mfaEnabled}
              onChange={(e) => setForm({ ...form, mfaEnabled: e.target.checked })}
              className="h-5 w-5 rounded border-neutral-700 bg-neutral-950 text-emerald-500 focus:ring-emerald-500 cursor-pointer"
            />
          </div>
        </div>

        {/* Section 2: Hands-Free Voice Trigger Configuration */}
        <div className="p-6 rounded-2xl bg-neutral-900 border border-neutral-800 space-y-4">
          <div className="flex items-center justify-between">
            <h2 className="text-sm font-bold text-white flex items-center gap-2">
              <Mic className="h-4 w-4 text-emerald-400" />
              <span>Hands-Free Voice Command Execution</span>
            </h2>
            <input
              type="checkbox"
              checked={form.voiceTriggerEnabled}
              onChange={(e) => setForm({ ...form, voiceTriggerEnabled: e.target.checked })}
              className="h-5 w-5 rounded border-neutral-700 bg-neutral-950 text-emerald-500 focus:ring-emerald-500 cursor-pointer"
            />
          </div>

          <p className="text-xs text-neutral-400">
            When enabled, the application continuously monitors ambient speech for your programmed trigger phrase to automatically initialize immediate evidence collection without touching the screen.
          </p>

          <div className="space-y-1.5">
            <label className="text-xs text-neutral-300 font-medium">
              Programmed Voice Trigger Phrase
            </label>
            <input
              type="text"
              value={form.voiceTriggerPhrase}
              onChange={(e) => setForm({ ...form, voiceTriggerPhrase: e.target.value })}
              placeholder="e.g. start evidence, record now, log incident"
              className="w-full rounded-xl bg-neutral-950 border border-neutral-800 px-3.5 py-2.5 text-sm text-white focus:outline-none focus:border-emerald-500"
            />
            <span className="text-[11px] text-neutral-500">
              Saying "<strong>{form.voiceTriggerPhrase}</strong>" or "start recording" triggers the 1-click capture pipeline.
            </span>
          </div>
        </div>

        <EmergencySetup value={settings.emergencySetup} save={async emergencySetup => {
          const lease = vaultSession.lease();
          vaultSession.require(lease);
          const updated = await dbService.saveSettings({ emergencySetup });
          vaultSession.require(lease);
          onSettingsUpdate(updated);
        }} />

        {/* Existing quick recorder controls */}
        <div className="p-6 rounded-2xl bg-neutral-900 border border-neutral-800 space-y-4">
          <div className="flex items-center justify-between">
            <h2 className="text-sm font-bold text-white flex items-center gap-2">
              <Smartphone className="h-4 w-4 text-emerald-400" />
              <span>Recorder shortcut</span>
            </h2>
            <input
              type="checkbox"
              checked={form.hardwareTriggerActive}
              onChange={(e) => setForm({ ...form, hardwareTriggerActive: e.target.checked })}
              className="h-5 w-5 rounded border-neutral-700 bg-neutral-950 text-emerald-500 focus:ring-emerald-500 cursor-pointer"
            />
          </div>

          <p className="text-xs text-neutral-400">
            Use three quick Spacebar presses on a desktop. Phone hardware key events depend on the native Android bridge.
          </p>

          <div className="space-y-1.5">
            <label className="text-xs text-neutral-300 font-medium">
              Physical Trigger Gesture Mapping
            </label>
            <select
              value={form.simulatedHardwareTrigger}
              onChange={(e) => setForm({ ...form, simulatedHardwareTrigger: e.target.value as AppSettings['simulatedHardwareTrigger'] })}
              className="w-full rounded-xl bg-neutral-950 border border-neutral-800 px-3.5 py-2.5 text-sm text-white focus:outline-none focus:border-emerald-500"
            >
              <option value="power_triple">Press Power Button 3 Times</option>
              <option value="volume_up_triple">Press Volume Up Button 3 Times</option>
              <option value="volume_down_triple">Press Volume Down Button 3 Times</option>
              <option value="space_triple">Press Spacebar 3 Times (Desktop Shortcut)</option>
            </select>
          </div>

          <div className="pt-2 flex items-center justify-between">
            <span className="text-xs text-neutral-400">
              Start a regular test capture.
            </span>
            <button
              onClick={onTestEmergencyTrigger}
              className="py-1.5 px-3 rounded-lg bg-neutral-800 hover:bg-neutral-700 text-neutral-200 text-xs font-semibold border border-neutral-700 transition-colors"
            >
              Test recorder shortcut
            </button>
          </div>
        </div>

        {/* Section 4: Lock-Screen & Background Continuous Evidence Collection */}
        <div className="p-6 rounded-2xl bg-neutral-900 border border-neutral-800 space-y-4">
          <div className="flex items-center justify-between">
            <h2 className="text-sm font-bold text-white flex items-center gap-2">
              <Lock className="h-4 w-4 text-emerald-400" />
              <span>Keep the capture screen awake</span>
            </h2>
            <input
              type="checkbox"
              checked={form.lockScreenRecordingEnabled ?? true}
              onChange={(e) => setForm({ ...form, lockScreenRecordingEnabled: e.target.checked })}
              className="h-5 w-5 rounded border-neutral-700 bg-neutral-950 text-emerald-500 focus:ring-emerald-500 cursor-pointer"
            />
          </div>

          <p className="text-xs text-neutral-400 leading-relaxed">
            The browser can keep a visible recording screen awake when it grants a wake lock. Locking your phone or switching away can interrupt camera and microphone access.
          </p>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 pt-1">
            <div className="p-3 rounded-xl bg-neutral-950 border border-neutral-800/80 space-y-1">
              <span className="text-[11px] font-bold text-white flex items-center gap-1.5">
                <Shield className="h-3.5 w-3.5 text-emerald-400" />
                <span>Screen WakeLock & Audio Loop</span>
              </span>
              <p className="text-[10px] text-neutral-400">
                Attempts to keep the screen awake during a visible recording.
              </p>
            </div>

            <div className="p-3 rounded-xl bg-neutral-950 border border-neutral-800/80 space-y-1">
              <span className="text-[11px] font-bold text-white flex items-center gap-1.5">
                <Cpu className="h-3.5 w-3.5 text-emerald-400" />
                <span>Dedicated Web Worker Timer</span>
              </span>
              <p className="text-[10px] text-neutral-400">
                Updates the timer while the browser allows execution.
              </p>
            </div>
          </div>

          <div className="pt-2 border-t border-neutral-800/80 flex items-center justify-between">
            <div className="space-y-0.5">
              <span className="text-xs font-semibold text-white block">Stealth Screen Blackout Mode</span>
              <span className="text-[11px] text-neutral-400">
                Adds a 1-tap stealth black screen button to the Recorder HUD for discreet pocket or table recording.
              </span>
            </div>
            <input
              type="checkbox"
              checked={form.stealthBlackoutEnabled ?? false}
              onChange={(e) => setForm({ ...form, stealthBlackoutEnabled: e.target.checked })}
              className="h-5 w-5 rounded border-neutral-700 bg-neutral-950 text-emerald-500 focus:ring-emerald-500 cursor-pointer"
            />
          </div>
        </div>

        {/* Section 4: Accessibility & Display Adjustments */}
        <div className="p-6 rounded-2xl bg-neutral-900 border border-neutral-800 space-y-4">
          <h2 className="text-sm font-bold text-white flex items-center gap-2">
            <Type className="h-4 w-4 text-emerald-400" />
            <span>Accessibility & High-Stress Readability</span>
          </h2>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
            <div className="space-y-1.5">
              <label className="text-xs text-neutral-300 font-medium">
                Font Size Scale
              </label>
              <select
                value={form.fontSize}
                onChange={(e) => setForm({ ...form, fontSize: e.target.value as AppSettings['fontSize'] })}
                className="w-full rounded-xl bg-neutral-950 border border-neutral-800 px-3.5 py-2.5 text-sm text-white focus:outline-none focus:border-emerald-500"
              >
                <option value="normal">Standard (Default)</option>
                <option value="large">Large (High-Stress Field Scale)</option>
                <option value="xlarge">Extra Large (Maximum Visibility)</option>
              </select>
            </div>

            <div className="space-y-1.5">
              <label className="text-xs text-neutral-300 font-medium">
                High-Contrast Mode
              </label>
              <div className="pt-2 flex items-center justify-between">
                <span className="text-xs text-neutral-400">Ultra-high contrast borders</span>
                <input
                  type="checkbox"
                  checked={form.highContrast}
                  onChange={(e) => setForm({ ...form, highContrast: e.target.checked })}
                  className="h-5 w-5 rounded border-neutral-700 bg-neutral-950 text-emerald-500 focus:ring-emerald-500 cursor-pointer"
                />
              </div>
            </div>
          </div>

          <div className="flex items-center justify-between pt-2 border-t border-neutral-800">
            <div>
              <span className="text-xs font-semibold text-neutral-200 block">
                Live Closed Captions Overlay
              </span>
              <span className="text-[11px] text-neutral-400">
                Display live subtitle transcript and ambient noise descriptions directly on recorder screen.
              </span>
            </div>
            <input
              type="checkbox"
              checked={form.liveClosedCaptions}
              onChange={(e) => setForm({ ...form, liveClosedCaptions: e.target.checked })}
              className="h-5 w-5 rounded border-neutral-700 bg-neutral-950 text-emerald-500 focus:ring-emerald-500 cursor-pointer"
            />
          </div>
        </div>

        {/* Section 5: Device Accessibility & Hardware Permissions Audit */}
        <div className="p-6 rounded-2xl bg-neutral-900 border border-neutral-800 space-y-4">
          <div className="flex items-center justify-between">
            <h2 className="text-sm font-bold text-white flex items-center gap-2">
              <Cpu className="h-4 w-4 text-emerald-400" />
              <span>System & Hardware Permissions Hub</span>
            </h2>
            <button
              onClick={requestHardwarePermissions}
              className="text-xs text-emerald-400 hover:text-emerald-300 underline font-medium"
            >
              Request All Access
            </button>
          </div>

          <p className="text-xs text-neutral-400">
            Auditing device accessibility permissions to ensure immediate, zero-latency sensor activation during emergency recording.
          </p>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs font-mono">
            <div className="p-3 rounded-xl bg-neutral-950 border border-neutral-800 flex items-center justify-between">
              <span className="text-neutral-400 flex items-center gap-1.5">
                <Camera className="h-3.5 w-3.5" />
                <span>Video Camera:</span>
              </span>
              <span className="text-emerald-400 font-bold uppercase">{permissionStates.camera}</span>
            </div>

            <div className="p-3 rounded-xl bg-neutral-950 border border-neutral-800 flex items-center justify-between">
              <span className="text-neutral-400 flex items-center gap-1.5">
                <Mic className="h-3.5 w-3.5" />
                <span>Microphone Audio:</span>
              </span>
              <span className="text-emerald-400 font-bold uppercase">{permissionStates.microphone}</span>
            </div>

            <div className="p-3 rounded-xl bg-neutral-950 border border-neutral-800 flex items-center justify-between">
              <span className="text-neutral-400 flex items-center gap-1.5">
                <Shield className="h-3.5 w-3.5" />
                <span>Encrypted IndexedDB:</span>
              </span>
              <span className="text-emerald-400 font-bold uppercase">{permissionStates.storage}</span>
            </div>

            <div className="p-3 rounded-xl bg-neutral-950 border border-neutral-800 flex items-center justify-between">
              <span className="text-neutral-400 flex items-center gap-1.5">
                <Volume2 className="h-3.5 w-3.5" />
                <span>Speech Recognition API:</span>
              </span>
              <span className="text-emerald-400 font-bold uppercase">{permissionStates.speech}</span>
            </div>
          </div>
        </div>

      </div>
    </div>
  );
};
