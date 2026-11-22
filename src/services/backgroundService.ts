/**
 * Background & Lock-Screen Evidence Collection Service
 * 
 * Ensures continuous recording, timer accuracy, chunk streaming, and cryptographic
 * anchoring even when:
 * 1. The phone screen is turned off or locked with the hardware button.
 * 2. The browser tab is hidden / minimized in the background.
 * 3. Aggressive mobile OS power-saving (Doze mode, WebKit background throttling) engages.
 */

import { androidCall, isAndroidApp } from './android';

export interface BackgroundRecordingCallbacks {
  onTick: (elapsedSeconds: number) => void;
  onScreenLocked?: () => void;
  onScreenUnlocked?: () => void;
  onMediaSessionStop?: () => void;
  onMediaSessionBookmark?: () => void;
  hasVideo?: boolean;
}

class BackgroundRecordingService {
  private wakeLockSentinel: any = null;
  private isRecordingActive: boolean = false;
  private worker: Worker | null = null;
  private silentAudio: HTMLAudioElement | null = null;
  private audioContext: AudioContext | null = null;
  private silentSourceNode: AudioBufferSourceNode | null = null;
  private elapsedSeconds: number = 0;
  private callbacks: BackgroundRecordingCallbacks | null = null;
  private isScreenCurrentlyLocked: boolean = false;
  private nativeListener: EventListener | null = null;

  constructor() {
    if (typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', this.handleVisibilityChange.bind(this));
    }
  }

  /**
   * Generates a 1-second silent stereo WAV file in memory (Base64)
   * Used to keep the mobile OS audio pipeline alive during lock-screen state
   */
  private getSilentWavDataUri(): string {
    // 1 second 8000Hz 8-bit mono silent WAV header + data
    const header = [
      0x52, 0x49, 0x46, 0x46, // "RIFF"
      0x24, 0x1f, 0x00, 0x00, // file length - 8 (8000 + 36 = 8036)
      0x57, 0x41, 0x56, 0x45, // "WAVE"
      0x66, 0x6d, 0x74, 0x20, // "fmt "
      0x10, 0x00, 0x00, 0x00, // Subchunk1Size (16 for PCM)
      0x01, 0x00,             // AudioFormat (1 = PCM)
      0x01, 0x00,             // NumChannels (1 = mono)
      0x40, 0x1f, 0x00, 0x00, // SampleRate (8000)
      0x40, 0x1f, 0x00, 0x00, // ByteRate (8000)
      0x01, 0x00,             // BlockAlign (1)
      0x08, 0x00,             // BitsPerSample (8)
      0x64, 0x61, 0x74, 0x61, // "data"
      0x00, 0x1f, 0x00, 0x00  // Subchunk2Size (8000 bytes)
    ];
    const data = new Uint8Array(8036);
    data.set(new Uint8Array(header), 0);
    // Fill the rest with 128 (silence in unsigned 8-bit PCM)
    data.fill(128, 44);

    let binary = '';
    const len = data.byteLength;
    for (let i = 0; i < len; i++) {
      binary += String.fromCharCode(data[i]);
    }
    return 'data:audio/wav;base64,' + btoa(binary);
  }

  /**
   * Initializes the in-memory Web Worker timer
   * Web Workers do not suffer from the 1000ms -> 60000ms background DOM throttling
   */
  private initWorker(): void {
    if (this.worker) return;

    try {
      const workerCode = `
        let timer = null;
        self.onmessage = function(e) {
          if (e.data === 'start') {
            if (timer) clearInterval(timer);
            timer = setInterval(function() {
              self.postMessage('tick');
            }, 1000);
          } else if (e.data === 'stop') {
            if (timer) {
              clearInterval(timer);
              timer = null;
            }
          }
        };
      `;
      const blob = new Blob([workerCode], { type: 'application/javascript' });
      this.worker = new Worker(URL.createObjectURL(blob));
      this.worker.onmessage = (e) => {
        if (e.data === 'tick' && this.isRecordingActive) {
          this.elapsedSeconds += 1;
          this.callbacks?.onTick(this.elapsedSeconds);
        }
      };
    } catch (e) {
      console.warn('Web Worker timer initialization note:', e);
    }
  }

  /**
   * Requests Screen WakeLock
   */
  public async requestWakeLock(): Promise<boolean> {
    if (typeof navigator === 'undefined' || !('wakeLock' in navigator)) {
      return false;
    }

    try {
      this.wakeLockSentinel = await (navigator as any).wakeLock.request('screen');
      this.wakeLockSentinel.addEventListener('release', () => {
        // If recording is still active and screen became visible, re-acquire
        if (this.isRecordingActive && document.visibilityState === 'visible') {
          this.requestWakeLock();
        }
      });
      return true;
    } catch (err) {
      console.warn('Screen WakeLock request note:', err);
      return false;
    }
  }

  /**
   * Releases Screen WakeLock
   */
  public releaseWakeLock(): void {
    if (this.wakeLockSentinel) {
      try {
        this.wakeLockSentinel.release();
      } catch {}
      this.wakeLockSentinel = null;
    }
  }

  /**
   * Setup Android / iOS MediaSession lock-screen widget
   */
  private setupMediaSession(): void {
    if (typeof navigator === 'undefined' || !('mediaSession' in navigator)) {
      return;
    }

    try {
      navigator.mediaSession.metadata = new MediaMetadata({
        title: 'EVIDDEX Evidence Recording Active',
        artist: 'Lock-Screen Continuous Protection',
        album: 'Cryptographic Chain of Custody Active',
        artwork: [
          { src: '/pwa-192x192.png', sizes: '192x192', type: 'image/png' },
          { src: '/pwa-512x512.png', sizes: '512x512', type: 'image/png' },
          { src: '/Assets/eviddex_logo.png', sizes: '512x512', type: 'image/png' }
        ]
      });

      navigator.mediaSession.playbackState = 'playing';

      // Lock-screen notification actions
      navigator.mediaSession.setActionHandler('stop', () => {
        this.callbacks?.onMediaSessionStop?.();
      });

      navigator.mediaSession.setActionHandler('pause', () => {
        // Pressing pause on lock screen acts as emergency bookmark tag
        this.callbacks?.onMediaSessionBookmark?.();
      });

      navigator.mediaSession.setActionHandler('play', () => {
        // Keep in playing state
        navigator.mediaSession.playbackState = 'playing';
      });
    } catch (e) {
      console.warn('MediaSession lockscreen setup note:', e);
    }
  }

  /**
   * Starts inaudible audio loop to keep browser process alive when screen locks
   */
  private startSilentAudioKeepAlive(): void {
    try {
      if (!this.silentAudio) {
        this.silentAudio = new Audio(this.getSilentWavDataUri());
        this.silentAudio.loop = true;
        this.silentAudio.volume = 0.01; // Inaudible tone keeping audio output active
      }
      this.silentAudio.play().catch((e) => {
        console.warn('Silent audio keep-alive play note:', e);
      });
    } catch (e) {
      console.warn('Audio keep-alive fallback note:', e);
    }
  }

  /**
   * Stops inaudible audio loop
   */
  private stopSilentAudioKeepAlive(): void {
    if (this.silentAudio) {
      try {
        this.silentAudio.pause();
        this.silentAudio.currentTime = 0;
      } catch {}
      this.silentAudio = null;
    }

    if (this.audioContext) {
      try {
        this.audioContext.close();
      } catch {}
      this.audioContext = null;
    }
  }

  /**
   * Handles phone screen locking or unlocking
   */
  private handleVisibilityChange(): void {
    if (!this.isRecordingActive) return;

    if (document.visibilityState === 'hidden') {
      this.isScreenCurrentlyLocked = true;
      // Screen was turned off or locked
      this.callbacks?.onScreenLocked?.();
    } else if (document.visibilityState === 'visible') {
      const wasLocked = this.isScreenCurrentlyLocked;
      this.isScreenCurrentlyLocked = false;

      // Screen was turned back on / unlocked
      if (wasLocked) {
        this.callbacks?.onScreenUnlocked?.();
      }

      // Re-request wake lock upon returning to foreground
      this.requestWakeLock();
    }
  }

  /**
   * Starts full background & lock-screen recording keep-alive
   */
  public async start(callbacks: BackgroundRecordingCallbacks): Promise<void> {
    this.isRecordingActive = true;
    this.elapsedSeconds = 0;
    this.callbacks = callbacks;
    this.isScreenCurrentlyLocked = (typeof document !== 'undefined' && document.visibilityState === 'hidden');

    if (isAndroidApp()) {
      if (this.nativeListener) window.removeEventListener('eviddex-native-recording', this.nativeListener);
      this.nativeListener = ((event: CustomEvent) => {
        if (event.detail.type === 'tick') {
          this.elapsedSeconds = event.detail.elapsed;
          this.callbacks?.onTick(this.elapsedSeconds);
        } else if (event.detail.type === 'stop') this.callbacks?.onMediaSessionStop?.();
        else if (event.detail.type === 'bookmark') this.callbacks?.onMediaSessionBookmark?.();
      }) as EventListener;
      window.addEventListener('eviddex-native-recording', this.nativeListener);
      await androidCall('recordingStart', { video: Boolean(callbacks.hasVideo) });
      return;
    }

    // 1. Request Screen WakeLock
    await this.requestWakeLock();

    // 2. Start silent keep-alive audio loop
    this.startSilentAudioKeepAlive();

    // 3. Setup Android / iOS MediaSession lock-screen widget
    this.setupMediaSession();

    // 4. Start un-throttled Web Worker timer
    this.initWorker();
    this.worker?.postMessage('start');
  }

  /**
   * Stops background keep-alive pipeline
   */
  public stop(): void {
    if (isAndroidApp()) {
      if (this.nativeListener) window.removeEventListener('eviddex-native-recording', this.nativeListener);
      this.nativeListener = null;
      void androidCall('recordingStop').catch(console.warn);
    }
    this.isRecordingActive = false;
    this.callbacks = null;

    // 1. Stop Web Worker
    if (this.worker) {
      this.worker.postMessage('stop');
      this.worker.terminate();
      this.worker = null;
    }

    // 2. Stop silent audio
    this.stopSilentAudioKeepAlive();

    // 3. Clear MediaSession
    if (typeof navigator !== 'undefined' && 'mediaSession' in navigator) {
      try {
        navigator.mediaSession.playbackState = 'none';
        navigator.mediaSession.setActionHandler('stop', null);
        navigator.mediaSession.setActionHandler('pause', null);
        navigator.mediaSession.setActionHandler('play', null);
      } catch {}
    }

    // 4. Release WakeLock
    this.releaseWakeLock();
  }

  /**
   * Returns whether the screen is currently locked or in background
   */
  public isScreenLocked(): boolean {
    return this.isScreenCurrentlyLocked || (typeof document !== 'undefined' && document.visibilityState === 'hidden');
  }

  /**
   * Set elapsed seconds if synced from external source
   */
  public setElapsed(seconds: number): void {
    this.elapsedSeconds = seconds;
  }
}

export const backgroundRecordingService = new BackgroundRecordingService();
