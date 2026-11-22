import React, { useState, useEffect, useCallback } from 'react';
import {
  Download,
  Smartphone,
  CheckCircle2,
  X,
  ExternalLink,
  Shield,
  Layers,
  Sparkles,
  ArrowDownToLine,
  Share2,
  HardDrive,
  Copy,
  Check,
  RefreshCw,
  Terminal,
  GitBranch
} from 'lucide-react';
import { usePWAInstall } from '../hooks/usePWAInstall';
import { isAndroidApp } from '../services/android';

interface DownloadModalProps {
  isOpen: boolean;
  onClose: () => void;
}

interface ApkMetadataResponse {
  available: boolean;
  source?: 'local' | 'github-release' | 'unavailable';
  filename?: string;
  size?: number;
  sha256?: string;
  buildType?: string;
  downloadUrl?: string;
  releaseTag?: string;
  publishedAt?: string;
  repositoryUrl?: string;
  actionsUrl?: string;
  error?: string;
}

export const DownloadModal: React.FC<DownloadModalProps> = ({ isOpen, onClose }) => {
  const { isInstallable, isInstalled, isIOS, install } = usePWAInstall();
  const [copiedSha, setCopiedSha] = useState(false);
  const [copiedCmd, setCopiedCmd] = useState(false);
  const [installSuccess, setInstallSuccess] = useState(false);
  const [isCheckingApk, setIsCheckingApk] = useState(false);
  const [showBuildPipeline, setShowBuildPipeline] = useState(false);
  const [apkMetadata, setApkMetadata] = useState<ApkMetadataResponse | null>(null);

  const checkApkMetadata = useCallback(async (forceRefresh = false) => {
    setIsCheckingApk(true);
    try {
      const url = forceRefresh ? '/api/download/apk/metadata?refresh=1' : '/api/download/apk/metadata';
      const response = await fetch(url);
      const data: ApkMetadataResponse = await response.json().catch(() => ({ available: false }));
      setApkMetadata(data);
    } catch {
      setApkMetadata({ available: false, source: 'unavailable' });
    } finally {
      setIsCheckingApk(false);
    }
  }, []);

  useEffect(() => {
    if (!isOpen) return;
    void checkApkMetadata(false);
  }, [isOpen, checkApkMetadata]);

  if (!isOpen) return null;

  const isApkReady = Boolean(apkMetadata?.available);
  const apkSha256 = isApkReady && apkMetadata?.sha256 ? apkMetadata.sha256 : 'Awaiting compiled APK artifact';
  const actionsUrl = apkMetadata?.actionsUrl || 'https://github.com/ecoregreso/EVIDDEX-Android-APK/actions/workflows/android-verification.yml';
  const repositoryUrl = apkMetadata?.repositoryUrl || 'https://github.com/ecoregreso/EVIDDEX-Android-APK';
  const syncCommand = 'npm run android:fetch-ci';

  const handleCopySha = () => {
    if (!isApkReady || !apkMetadata?.sha256) return;
    navigator.clipboard.writeText(apkSha256);
    setCopiedSha(true);
    setTimeout(() => setCopiedSha(false), 2000);
  };

  const handleCopyCommand = () => {
    navigator.clipboard.writeText(syncCommand);
    setCopiedCmd(true);
    setTimeout(() => setCopiedCmd(false), 2000);
  };

  const handlePWAInstall = async () => {
    const success = await install();
    if (success) {
      setInstallSuccess(true);
      setTimeout(() => {
        setInstallSuccess(false);
        onClose();
      }, 2000);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/80 backdrop-blur-sm animate-in fade-in duration-200">
      <div className="relative w-full max-w-2xl bg-neutral-900 border border-neutral-800 rounded-2xl shadow-2xl overflow-hidden flex flex-col max-h-[90vh]">
        {/* Header */}
        <div className="flex items-center justify-between px-6 py-4 border-b border-neutral-800 bg-neutral-950">
          <div className="flex items-center gap-2.5">
            <div className="p-2 rounded-xl bg-emerald-500/10 border border-emerald-500/20 text-emerald-400">
              <Download className="h-5 w-5" />
            </div>
            <div>
              <h2 className="text-base font-bold text-white flex items-center gap-2">
                <span>Download & Install EVIDDEX</span>
                <span className="text-[11px] font-mono text-emerald-400">
                  · Production Release
                </span>
              </h2>
              <p className="text-xs text-neutral-400">Native Android APK and Progressive Web App (PWA)</p>
            </div>
          </div>
          <button
            onClick={onClose}
            className="p-1.5 rounded-lg text-neutral-400 hover:text-white hover:bg-neutral-800 transition"
            aria-label="Close download modal"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {/* Content Body */}
        <div className="p-6 overflow-y-auto space-y-6 text-neutral-300 text-xs">
          {/* Option 1: Progressive Web App (Instant Home Screen App) */}
          <div className="p-5 rounded-2xl bg-neutral-950/70 border border-emerald-900/40 relative overflow-hidden">
            <div className="flex items-start justify-between gap-4">
              <div className="space-y-1.5 max-w-md">
                <div className="flex items-center gap-2">
                  <Sparkles className="h-4 w-4 text-emerald-400" />
                  <h3 className="text-sm font-bold text-white">1. Progressive Web App (Recommended)</h3>
                </div>
                <p className="text-neutral-400 leading-relaxed text-xs">
                  Installs directly to your home screen or desktop without going through an app store. Provides instant offline access, hardware camera hooks, and background indexing.
                </p>
              </div>

              <div>
                {isInstalled ? (
                  <span className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-emerald-950/80 border border-emerald-800/60 text-emerald-400 font-mono text-[11px] font-bold whitespace-nowrap">
                    <CheckCircle2 className="h-3.5 w-3.5" />
                    <span>Installed</span>
                  </span>
                ) : isInstallable ? (
                  <button
                    onClick={handlePWAInstall}
                    className="py-2.5 px-4 rounded-xl bg-emerald-600 hover:bg-emerald-500 text-white font-bold text-xs flex items-center gap-2 shadow-lg shadow-emerald-950/30 transition active:scale-95 cursor-pointer whitespace-nowrap"
                  >
                    <ArrowDownToLine className="h-4 w-4" />
                    <span>Install PWA Now</span>
                  </button>
                ) : isIOS ? (
                  <div className="px-3 py-1.5 rounded-xl bg-neutral-900 border border-neutral-700 text-neutral-300 font-mono text-[11px] whitespace-nowrap">
                    iOS Safari Ready
                  </div>
                ) : (
                  <button
                    onClick={() => setInstallSuccess(!installSuccess)}
                    className="py-2 px-3 rounded-xl bg-neutral-800 hover:bg-neutral-700 text-neutral-200 font-semibold text-xs transition cursor-pointer whitespace-nowrap"
                  >
                    Install Guide
                  </button>
                )}
              </div>
            </div>

            {/* General Browser Installation Instructions */}
            {(!isInstallable || installSuccess) && !isIOS && (
              <div className="mt-4 pt-4 border-t border-neutral-800/80 p-3.5 bg-neutral-900/60 rounded-xl space-y-2">
                <p className="text-[11px] font-bold text-white flex items-center gap-1.5">
                  <Smartphone className="h-3.5 w-3.5 text-emerald-400" />
                  <span>How to install EVIDDEX on Chrome, Edge & Android:</span>
                </p>
                <ul className="list-disc list-inside space-y-1 text-neutral-300 text-[11px] pl-1 leading-relaxed">
                  <li><strong>Chrome / Android:</strong> Tap the <strong>⋮ (three dots)</strong> menu in the upper right corner and select <strong>"Add to Home screen"</strong> or <strong>"Install app"</strong>.</li>
                  <li><strong>Desktop Chrome / Edge:</strong> Click the <strong>Install icon</strong> in your browser address bar (top right) to launch standalone app mode.</li>
                </ul>
              </div>
            )}

            {/* iOS Safari Guide */}
            {isIOS && (
              <div className="mt-4 pt-4 border-t border-neutral-800/80 p-3 bg-neutral-900/60 rounded-xl space-y-1.5">
                <p className="text-[11px] font-bold text-white flex items-center gap-1.5">
                  <Share2 className="h-3.5 w-3.5 text-emerald-400" />
                  <span>How to install on iOS Safari (iPhone / iPad):</span>
                </p>
                <ol className="list-decimal list-inside space-y-1 text-neutral-400 text-[11px] pl-1">
                  <li>Tap the <strong>Share</strong> button (box with upward arrow) in the Safari toolbar.</li>
                  <li>Scroll down the actions list and tap <strong>Add to Home Screen</strong>.</li>
                  <li>Tap <strong>Add</strong> at top right to launch EVIDDEX in standalone full-screen mode.</li>
                </ol>
              </div>
            )}
          </div>

          {/* Option 2: Android APK Direct Download + CI/CD Distribution */}
          <div className="p-5 rounded-2xl bg-neutral-950/70 border border-neutral-800 space-y-4">
            <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
              <div className="space-y-1.5">
                <div className="flex items-center gap-2 flex-wrap">
                  <Smartphone className="h-4 w-4 text-emerald-400" />
                  <h3 className="text-sm font-bold text-white">2. Android Standalone APK Package</h3>
                  <span className="text-[11px] font-mono text-neutral-400">
                    · {apkMetadata?.source === 'local'
                      ? 'Local Signed Package'
                      : apkMetadata?.source === 'github-release'
                      ? `GitHub Release (${apkMetadata.releaseTag || 'latest'})`
                      : 'CI/CD Pipeline Configured'}
                  </span>
                </div>
                <p className="text-neutral-400 leading-relaxed text-xs">
                  Native Android package archive (<code className="text-neutral-300">.apk</code>) with camera, microphone, Sherpa-ONNX offline speech recognition, and hardware sensor manifest permissions.
                </p>
                <div className="flex flex-wrap items-center gap-2 pt-1 text-[11px] font-mono tabular-nums text-neutral-400">
                  <span>File: {apkMetadata?.filename || 'eviddex-android.apk'}</span>
                  <span aria-hidden="true">·</span>
                  <span>
                    Size: {isApkReady && apkMetadata?.size
                      ? `${(apkMetadata.size / 1024 / 1024).toFixed(1)} MB`
                      : 'Pending CI / Local Build'}
                  </span>
                  <span aria-hidden="true">·</span>
                  <span>Target: Android 7.0+ (API 24+)</span>
                </div>
              </div>

              <div className="flex items-center gap-2 self-start sm:self-auto shrink-0">
                <button
                  type="button"
                  onClick={() => void checkApkMetadata(true)}
                  disabled={isCheckingApk}
                  title="Re-check local public/ folder and GitHub Releases for compiled APK"
                  className="p-2.5 rounded-xl bg-neutral-900 hover:bg-neutral-800 text-neutral-300 border border-neutral-800 transition disabled:opacity-50 cursor-pointer"
                  aria-label="Refresh APK build status"
                >
                  <RefreshCw className={`h-4 w-4 ${isCheckingApk ? 'animate-spin text-emerald-400' : ''}`} />
                </button>

                <a
                  href="/api/download/apk"
                  download={apkMetadata?.source === 'local' ? (apkMetadata?.filename || 'eviddex-android.apk') : undefined}
                  aria-disabled={!isApkReady}
                  onClick={(e) => {
                    if (!isApkReady) {
                      e.preventDefault();
                      setShowBuildPipeline(true);
                    }
                  }}
                  className={`py-2.5 px-4 rounded-xl text-white font-bold text-xs flex items-center justify-center gap-2 border shadow-md transition whitespace-nowrap ${
                    isApkReady
                      ? 'bg-emerald-600 hover:bg-emerald-500 border-emerald-500/50 active:scale-95 cursor-pointer'
                      : 'bg-neutral-800 border-neutral-700 text-neutral-300 hover:bg-neutral-750 cursor-pointer'
                  }`}
                >
                  <Download className="h-4 w-4" />
                  <span>
                    {!isApkReady
                      ? 'Build / Sync APK'
                      : isAndroidApp()
                      ? 'Download APK Copy'
                      : 'Download APK File'}
                  </span>
                </a>
              </div>
            </div>

            {/* Cryptographic SHA-256 Checksum */}
            <div className="flex items-center justify-between p-2.5 bg-neutral-900/70 border border-neutral-800 rounded-xl font-mono tabular-nums text-[11px] text-neutral-400">
              <div className="truncate mr-2">
                <span className="text-neutral-500">SHA-256: </span>
                <span className="text-neutral-200">{apkSha256}</span>
              </div>
              {isApkReady && apkMetadata?.sha256 && (
                <button
                  type="button"
                  onClick={handleCopySha}
                  className="flex items-center gap-1 text-emerald-400 hover:text-emerald-300 shrink-0 ml-2 whitespace-nowrap cursor-pointer"
                >
                  {copiedSha ? <Check className="h-3 w-3" /> : <Copy className="h-3 w-3" />}
                  <span>{copiedSha ? 'Copied' : 'Copy'}</span>
                </button>
              )}
            </div>

            {/* Dual-Mode Distribution & CI/CD Pipeline Panel */}
            <div className="p-3.5 rounded-xl bg-neutral-900 border border-neutral-800/80 space-y-3">
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <GitBranch className="h-3.5 w-3.5 text-emerald-400" />
                  <span className="text-[11px] font-bold text-white">
                    Automated GitHub Actions CI/CD & Local Hosting
                  </span>
                </div>
                <button
                  type="button"
                  onClick={() => setShowBuildPipeline(!showBuildPipeline)}
                  className="text-[11px] font-mono text-emerald-400 hover:text-emerald-300 underline whitespace-nowrap cursor-pointer"
                >
                  {showBuildPipeline ? 'Hide Pipeline Details' : 'Pipeline & Sync Details'}
                </button>
              </div>

              {(!isApkReady || showBuildPipeline) && (
                <div className="space-y-3 pt-2 border-t border-neutral-800 text-[11px] text-neutral-300 leading-relaxed">
                  <p className="text-neutral-400">
                    EVIDDEX supports two complementary ways to package and distribute the Android APK:
                  </p>
                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                    <div className="p-3 rounded-lg bg-neutral-950 border border-neutral-800 space-y-1.5">
                      <div className="font-bold text-white flex items-center justify-between">
                        <span>A. GitHub Actions CI Release</span>
                        <span className="text-[10px] font-mono text-emerald-400">Automated</span>
                      </div>
                      <p className="text-neutral-400 text-[11px]">
                        Every push to <code className="text-neutral-200">main</code> or tag <code className="text-neutral-200">v*</code> runs <code className="text-neutral-200">android-verification.yml</code>, compiling and publishing <code className="text-neutral-200">eviddex-android.apk</code> + SHA-256 to GitHub Releases.
                      </p>
                      <div className="pt-1 flex items-center gap-3">
                        <a
                          href={actionsUrl}
                          target="_blank"
                          rel="noopener noreferrer"
                          className="inline-flex items-center gap-1 text-emerald-400 hover:text-emerald-300 font-semibold"
                        >
                          <span>Open GitHub Actions</span>
                          <ExternalLink className="h-3 w-3" />
                        </a>
                        <a
                          href={`${repositoryUrl}/releases`}
                          target="_blank"
                          rel="noopener noreferrer"
                          className="inline-flex items-center gap-1 text-neutral-300 hover:text-white"
                        >
                          <span>Releases</span>
                          <ExternalLink className="h-3 w-3" />
                        </a>
                      </div>
                    </div>

                    <div className="p-3 rounded-lg bg-neutral-950 border border-neutral-800 space-y-1.5">
                      <div className="font-bold text-white flex items-center justify-between">
                        <span>B. Local Public Directory</span>
                        <span className="text-[10px] font-mono text-neutral-400">Self-Hosted</span>
                      </div>
                      <p className="text-neutral-400 text-[11px]">
                        Place a compiled binary at <code className="text-neutral-200">public/eviddex-android.apk</code> or pull the latest CI build into <code className="text-neutral-200">public/</code> with one command:
                      </p>
                      <div className="flex items-center justify-between px-2.5 py-1.5 rounded bg-neutral-900 border border-neutral-800 font-mono text-[10px] text-emerald-300">
                        <span className="flex items-center gap-1.5 truncate">
                          <Terminal className="h-3 w-3 text-neutral-500 shrink-0" />
                          <span>{syncCommand}</span>
                        </span>
                        <button
                          type="button"
                          onClick={handleCopyCommand}
                          className="text-neutral-400 hover:text-white ml-2 shrink-0 cursor-pointer"
                        >
                          {copiedCmd ? 'Copied' : 'Copy'}
                        </button>
                      </div>
                    </div>
                  </div>
                </div>
              )}

              {/* Sideload Guide */}
              <div className="pt-2 border-t border-neutral-800/80 space-y-1.5">
                <span className="text-[11px] font-bold text-neutral-300 block">
                  Android Sideload Instructions:
                </span>
                <ul className="space-y-1 text-neutral-400 text-[11px] list-disc list-inside">
                  <li>Download <code className="text-neutral-300">eviddex-android.apk</code> directly to your Android phone.</li>
                  <li>Tap the downloaded file in your browser or Downloads folder and allow <strong>Install unknown apps</strong> if prompted.</li>
                  <li>Open <strong>Settings → Cloud AI Server Connection</strong> in the Android app to verify connection to this server.</li>
                </ul>
              </div>
            </div>
          </div>

          {/* Capabilities Summary */}
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-3 pt-1">
            <div className="p-3 rounded-xl bg-neutral-950 border border-neutral-800 space-y-1">
              <span className="font-bold text-white text-[11px] flex items-center gap-1.5">
                <HardDrive className="h-3.5 w-3.5 text-emerald-400" />
                <span>100% Offline Capable</span>
              </span>
              <p className="text-[10px] text-neutral-500">Service workers precache critical assets for zero network recording.</p>
            </div>
            <div className="p-3 rounded-xl bg-neutral-950 border border-neutral-800 space-y-1">
              <span className="font-bold text-white text-[11px] flex items-center gap-1.5">
                <Shield className="h-3.5 w-3.5 text-emerald-400" />
                <span>Tamper Evident</span>
              </span>
              <p className="text-[10px] text-neutral-500">Progressive SHA-256 cryptographic chain of custody locked to device.</p>
            </div>
            <div className="p-3 rounded-xl bg-neutral-950 border border-neutral-800 space-y-1">
              <span className="font-bold text-white text-[11px] flex items-center gap-1.5">
                <Layers className="h-3.5 w-3.5 text-emerald-400" />
                <span>Zero Latency Sensors</span>
              </span>
              <p className="text-[10px] text-neutral-500">Direct MediaRecorder API stream with crash-proof chunk writes.</p>
            </div>
          </div>
        </div>

        {/* Footer */}
        <div className="px-6 py-3 border-t border-neutral-800 bg-neutral-950 flex items-center justify-between text-neutral-500 text-[11px]">
          <span>EVIDDEX · Open Evidence Standard</span>
          <button
            onClick={onClose}
            className="px-4 py-1.5 rounded-lg bg-neutral-800 hover:bg-neutral-700 text-white font-medium text-xs transition"
          >
            Close
          </button>
        </div>
      </div>
    </div>
  );
};
