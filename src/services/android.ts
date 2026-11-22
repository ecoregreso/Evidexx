/** Shared web UI, with Android-only operations behind an origin-scoped native bridge. */
declare global {
  interface Window {
    EVIDDEXNative?: { postMessage(message: string): void };
  }
}

export const isAndroidApp = () => Boolean(window.EVIDDEXNative);
const pending = new Map<string, { resolve(value: any): void; reject(error: Error): void }>();

export function androidCall<T = any>(method: string, params: Record<string, unknown> = {}, timeout = 30000): Promise<T> {
  if (!window.EVIDDEXNative) return Promise.reject(new Error('Android integration is unavailable.'));
  const id = crypto.randomUUID();
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      pending.delete(id);
      reject(new Error(`Android ${method} timed out.`));
    }, timeout);
    pending.set(id, {
      resolve(value) { clearTimeout(timer); resolve(value); },
      reject(error) { clearTimeout(timer); reject(error); }
    });
    window.EVIDDEXNative!.postMessage(JSON.stringify({ id, method, params }));
  });
}

export async function exportBlob(blob: Blob, filename: string): Promise<void> {
  if (!isAndroidApp()) {
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = filename;
    anchor.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    return;
  }
  const { token } = await androidCall<{ token: string }>('exportBegin', { filename, mimeType: blob.type });
  try {
    // Transfer bounded pieces rather than allocating an entire recording as base64.
    for (let offset = 0; offset < blob.size; offset += 192 * 1024) {
      const part = blob.slice(offset, offset + 192 * 1024);
      const data = await new Promise<string>((resolve, reject) => {
        const reader = new FileReader();
        reader.onerror = () => reject(reader.error);
        reader.onload = () => resolve(String(reader.result).split(',')[1]);
        reader.readAsDataURL(part);
      });
      await androidCall('exportAppend', { token, data });
    }
    await androidCall('exportFinish', { token }, 300000);
  } catch (error) {
    await androidCall('exportCancel', { token }).catch(() => {});
    throw error;
  }
}

export function initializeAndroid() {
  if (!isAndroidApp()) return;
  document.documentElement.dataset.platform = 'android';
  window.addEventListener('eviddex-native-response', ((event: CustomEvent) => {
    const response = event.detail;
    const call = pending.get(response.id);
    if (!call) return;
    pending.delete(response.id);
    if (response.error) call.reject(new Error(response.error));
    else call.resolve(response.result);
  }) as EventListener);

  // Adapt Android speech recognition to the web transcription contract.
  class AndroidSpeechRecognition extends EventTarget {
    continuous = false;
    interimResults = false;
    lang = 'en-US';
    maxAlternatives = 1;
    onstart: (() => void) | null = null;
    onend: (() => void) | null = null;
    onerror: ((event: any) => void) | null = null;
    onresult: ((event: any) => void) | null = null;
    private owner = crypto.randomUUID();
    private active = false;
    private listener = ((event: CustomEvent) => {
      const data = event.detail;
      if (!this.active || data.owner !== this.owner) return;
      if (data.error) {
        const error = data.error === 9 ? 'not-allowed' : data.error === 6 || data.error === 7 ? 'no-speech' : 'network';
        this.onerror?.({ error });
        this.end();
      } else {
        const result: any = [{ transcript: data.text, confidence: 0 }];
        result.isFinal = data.final;
        this.onresult?.({ resultIndex: 0, results: [result] });
        if (data.final) this.end();
      }
    }) as EventListener;
    start() {
      if (this.active) throw new Error('Speech recognition already started.');
      this.active = true;
      window.addEventListener('eviddex-native-speech', this.listener);
      androidCall('speechStart', { owner: this.owner, language: this.lang }).then(() => {
        if (this.active) this.onstart?.();
      }).catch(() => { if (this.active) { this.onerror?.({ error: 'not-allowed' }); this.end(); } });
    }
    stop() { this.abort(); }
    abort() {
      if (!this.active) return;
      void androidCall('speechStop', { owner: this.owner }).catch(() => {});
      this.end();
    }
    private end() {
      this.active = false;
      window.removeEventListener('eviddex-native-speech', this.listener);
      this.onend?.();
    }
  }
  window.SpeechRecognition = AndroidSpeechRecognition as any;

  // Existing same-origin API calls are served by the configured backend, never by APK assets.
  const browserFetch = window.fetch.bind(window);
  window.fetch = async (input, init) => {
    const request = input instanceof Request ? new Request(input, init) : new Request(new URL(String(input), location.href), init);
    const url = new URL(request.url);
    if (url.origin !== location.origin || !url.pathname.startsWith('/api/')) return browserFetch(input, init);
    if (request.signal.aborted) throw new DOMException('Request aborted', 'AbortError');
    const response = await androidCall<{ status: number; body: string; contentType: string }>('api', {
      path: url.pathname + url.search,
      method: request.method,
      body: request.method === 'GET' || request.method === 'HEAD' ? '' : await request.text()
    }, 120000);
    if (request.signal.aborted) throw new DOMException('Request aborted', 'AbortError');
    return new Response(response.body, { status: response.status, headers: { 'Content-Type': response.contentType } });
  };

  // Preserve all existing JSON/HTML/media download buttons, including programmatic anchors.
  document.addEventListener('click', event => {
    const anchor = (event.target as Element | null)?.closest?.('a[download]') as HTMLAnchorElement | null;
    if (!anchor) return;
    if (new URL(anchor.href).origin === location.origin && new URL(anchor.href).pathname === '/api/download/apk') {
      event.preventDefault();
      void androidCall('downloadApk', {}, 300000).catch(error => window.alert(error.message));
      return;
    }
    if (!anchor.href.startsWith('blob:') && !anchor.href.startsWith('data:')) return;
    event.preventDefault();
    browserFetch(anchor.href).then(response => response.blob())
      .then(blob => exportBlob(blob, anchor.download || 'eviddex-export'))
      .catch(error => window.alert(`Export failed: ${error.message}`));
  }, true);
  window.print = () => { void androidCall('print').catch(error => window.alert(error.message)); };
  // Android owns the system Back key; let existing modal handlers close first.
  window.addEventListener('eviddex-native-back', () => {
    const overlays = Array.from(document.querySelectorAll<HTMLElement>('.fixed.inset-0'));
    const top = overlays.at(-1);
    const close = top?.querySelector<HTMLButtonElement>('button[aria-label="Close"], button[title*="Close"]')
      || Array.from(top?.querySelectorAll<HTMLButtonElement>('button') || []).find(button => button.querySelector('.lucide-x') || /^(Close|Cancel)$/.test(button.textContent?.trim() || ''));
    if (close) close.click();
    else if (top?.textContent?.includes('Calculator')) void androidCall('minimize');
    else if (top) window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    else window.dispatchEvent(new CustomEvent('eviddex-navigate-home'));
  });
}
