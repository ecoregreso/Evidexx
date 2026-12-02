import { useEffect, useRef, useState } from 'react';
import { Download, RefreshCw, X } from 'lucide-react';
import { usePWAInstall } from '../hooks/usePWAInstall';

export type DownloadOption = 'android' | 'iphone' | 'all';

interface ApkMetadata {
  available: boolean;
  source?: 'local' | 'github-release' | 'unavailable';
  filename?: string;
  size?: number;
  sha256?: string;
  releaseTag?: string;
  downloadUrl?: string;
}

export function DownloadModal({ option, onClose }: { option: DownloadOption | null; onClose: () => void }) {
  const { isInstallable, isInstalled, isIOS, install } = usePWAInstall();
  const dialog = useRef<HTMLDialogElement>(null);
  const [apk, setApk] = useState<ApkMetadata | null>(null);
  const [refreshCount, setRefreshCount] = useState(0);
  const [feedback, setFeedback] = useState('');
  const showAndroid = option === 'android' || option === 'all';
  const showIPhone = option === 'iphone' || (option === 'all' && isIOS);

  useEffect(() => {
    if (!option || !dialog.current) return;
    const element = dialog.current;
    setFeedback('');
    if (!element.open) element.showModal();
    return () => element.close();
  }, [option]);

  useEffect(() => {
    if (!showAndroid) return;
    const controller = new AbortController();
    setApk(null);

    async function loadApk() {
      try {
        const response = await fetch('/api/download/apk/metadata' + (refreshCount ? '?refresh=1' : ''), {
          cache: 'no-store', signal: controller.signal,
        });
        const data: ApkMetadata = await response.json();
        if (!controller.signal.aborted) setApk(response.ok && data?.available === true ? data : { available: false });
      } catch {
        if (!controller.signal.aborted) setApk({ available: false });
      }
    }

    void loadApk();
    return () => controller.abort();
  }, [showAndroid, refreshCount]);

  if (!option) return null;
  const title = option === 'android' ? 'Download Android APK' : option === 'iphone' ? 'Install on iPhone' : 'Download or install Eviddex';
  const sha256 = apk?.sha256 && /^[a-f0-9]{64}$/i.test(apk.sha256) ? apk.sha256 : null;
  const checkedDownloadUrl = sha256 && `/api/download/apk?sha256=${sha256}`;
  const apkHref = checkedDownloadUrl && apk?.downloadUrl === checkedDownloadUrl ? checkedDownloadUrl : '/api/download/apk';

  return <dialog ref={dialog} aria-labelledby="download-title" onCancel={event => { event.preventDefault(); onClose(); }}
    className="m-auto max-h-[90dvh] w-[calc(100%_-_2rem)] max-w-lg overflow-y-auto rounded-2xl border border-neutral-800 bg-neutral-900 text-neutral-200 shadow-2xl backdrop:bg-black/80">
    <div className="flex items-center justify-between gap-4 border-b border-neutral-800 px-5 py-4">
      <h2 id="download-title" className="font-bold text-white">{title}</h2>
      <button type="button" onClick={onClose} aria-label="Close download modal" className="rounded-lg p-2 hover:bg-neutral-800"><X className="h-5 w-5" /></button>
    </div>

    <div className="space-y-5 p-5 text-sm">
      {showIPhone && <section className="space-y-3" aria-label="iPhone installation">
        {isIOS && isInstalled ? <p>Eviddex is already open from your Home Screen.</p> : <>
          <p>Eviddex installs as a web app from Safari.</p>
          <ol className="list-decimal space-y-2 pl-5">
            <li>Open this Eviddex page in <strong>Safari</strong> on your iPhone.</li>
            <li>Tap <strong>Share</strong>. If it’s hidden, tap <strong>More</strong> first.</li>
            <li>Choose <strong>Add to Home Screen</strong>. Turn on <strong>Open as Web App</strong> if shown, then tap <strong>Add</strong>.</li>
          </ol>
        </>}
      </section>}

      {option === 'all' && !isIOS && <section className="space-y-2" aria-label="Browser installation">
        <h3 className="font-semibold">Install the web app</h3>
        {isInstalled ? <p>Eviddex is already installed on this device.</p>
          : isInstallable ? <button type="button" className="rounded-lg bg-emerald-600 px-4 py-2 font-semibold text-white" onClick={async () => {
            try {
              setFeedback(await install() ? 'Eviddex installed.' : '');
            } catch {
              setFeedback('Open your browser’s menu to install Eviddex.');
            }
          }}>Install Eviddex</button>
          : <p>In your browser’s menu, choose <strong>Install app</strong> or <strong>Add to Home Screen</strong> when available.</p>}
      </section>}

      {showAndroid && <section className="space-y-3" aria-label="Android APK">
        {option === 'all' && <h3 className="font-semibold">Android APK</h3>}
        <div className="flex flex-wrap items-center gap-2">
          {apk?.available ? <a href={apkHref} download={apk.source === 'local' ? apk.filename || 'eviddex-android.apk' : undefined}
            className="inline-flex items-center gap-2 rounded-lg bg-emerald-600 px-4 py-2.5 font-semibold text-white hover:bg-emerald-500">
            <Download className="h-4 w-4" />Download APK
          </a> : <p role="status">{apk === null ? 'Checking for the Android APK…' : 'The Android APK is currently unavailable.'}</p>}
          <button type="button" className="rounded-lg border border-neutral-700 p-2 text-neutral-300 disabled:opacity-50"
            aria-label="Refresh APK availability" disabled={apk === null} onClick={() => setRefreshCount(count => count + 1)}>
            <RefreshCw className="h-4 w-4" />
          </button>
        </div>
        {apk?.available && <>
          <p className="text-xs text-neutral-400">
            {[apk.filename, apk.releaseTag, apk.size ? `${(apk.size / 1024 / 1024).toFixed(1)} MB` : null, 'Android 7.0 or later'].filter(Boolean).join(' · ')}
          </p>
          <p>Open the downloaded file on your Android device. If prompted, allow <strong>Install unknown apps</strong> for your browser or file manager.</p>
          {sha256 && <details className="text-xs text-neutral-400">
            <summary className="cursor-pointer">SHA-256 checksum</summary>
            <code className="mt-2 block break-all text-neutral-300">{sha256}</code>
          </details>}
        </>}
        <details className="text-xs text-neutral-400">
          <summary className="cursor-pointer">Build and release details</summary>
          <p className="mt-2"><a className="text-emerald-300 underline" href="https://github.com/ecoregreso/Evidexx/releases" target="_blank" rel="noreferrer">GitHub releases</a>{' · '}
            <a className="text-emerald-300 underline" href="https://github.com/ecoregreso/Evidexx/actions/workflows/android-verification.yml" target="_blank" rel="noreferrer">Android builds</a>
          </p>
          <p className="mt-2">For local hosting, place the package in <code>public/eviddex-android.apk</code> or run <code>npm run android:fetch-ci</code>.</p>
        </details>
      </section>}
      {feedback && <p role="status">{feedback}</p>}
    </div>
  </dialog>;
}
