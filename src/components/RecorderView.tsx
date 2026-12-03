import { vaultSession } from '../services/vaultSession';
import React, { useState, useRef, useEffect, useSyncExternalStore } from 'react';
import {
  Video,
  Mic,
  Square,
  Bookmark,
  ShieldCheck,
  AlertTriangle,
  Radio,
  FileText,
  Volume2,
  HardDrive,
  Camera,
  Layers,
  Sparkles,
  PlusCircle,
  Loader2,
  Lock,
  Unlock,
  EyeOff,
  Moon
} from 'lucide-react';
import { BookmarkItem, TranscriptItem, AmbientEventItem, EvidenceRecord, TranscriberDataPackage } from '../types/evidence';
import { audioTranscriptionService } from '../services/speechTranscription';
import { dbService } from '../services/db';
import { firebaseDb } from '../services/firebaseDb';
import { isAndroidApp } from '../services/android';
import {
  generateEvidenceBlockchainProof,
  sha256,
  computeProgressiveMediaHash,
  ledgerChainManager,
  GENESIS_PREVIOUS_HASH
} from '../services/cryptoLedger';
import { backgroundRecordingService } from '../services/backgroundService';
import { TranscriberStudio } from './TranscriberStudio';
import { emergencyMessage, emergencyPhraseMatches, requestEmergencyMedia, type EmergencyLocation, type EmergencyRequest, type EmergencySetup } from '../services/emergencyCapture';
import { EmergencyCloudBackup } from '../services/emergencyCloud';

interface RecorderViewProps {
  isRecording: boolean;
  onRecordingStateChange: (recording: boolean) => void;
  onEvidenceCreated: (evidence: EvidenceRecord) => void;
  highContrast: boolean;
  fontSize: 'normal' | 'large' | 'xlarge';
  liveClosedCaptions: boolean;
  ambientSoundDetection: boolean;
  lockScreenRecordingEnabled?: boolean;
  autoStartTrigger?: number;
  emergencyRequest?: EmergencyRequest | null;
  onEmergencyHandled?: () => void;
  onOpenChatbotWidget?: () => void;
  autoStartAudioTrigger?: number;
  activeSubView?: 'video' | 'transcriber';
  onChangeSubView?: (view: 'video' | 'transcriber') => void;
  onDataSentToChatbot?: (pkg: TranscriberDataPackage) => void;
}

export const RecorderView: React.FC<RecorderViewProps> = ({
  isRecording,
  onRecordingStateChange,
  onEvidenceCreated,
  highContrast,
  fontSize,
  liveClosedCaptions,
  ambientSoundDetection,
  lockScreenRecordingEnabled = true,
  autoStartTrigger,
  emergencyRequest,
  onEmergencyHandled,
  onOpenChatbotWidget,
  autoStartAudioTrigger,
  activeSubView: activeSubViewProp,
  onChangeSubView,
  onDataSentToChatbot
}) => {
  const vault = useSyncExternalStore(vaultSession.subscribe, vaultSession.snapshot);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const mediaRecorderRef = useRef<MediaRecorder | null>(null);
  const streamRef = useRef<MediaStream | null>(null);
  const cameraGeneration = useRef(0);
  const starting = useRef(false);
  const mounted = useRef(false);
  const backupRef = useRef<EmergencyCloudBackup | null>(null);
  useEffect(() => { if (vault.unlocked && videoRef.current && streamRef.current) videoRef.current.srcObject = streamRef.current; }, [vault.unlocked]);
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const recordedBlobsRef = useRef<Blob[]>([]);
  const chunkWriteQueueRef = useRef<Promise<void>>(Promise.resolve());
  const bookmarksRef = useRef<BookmarkItem[]>([]);
  const audioRecorderRef = useRef<MediaRecorder | null>(null);
  const recordedAudioBlobsRef = useRef<Blob[]>([]);
  const transcriptsRef = useRef<TranscriptItem[]>([]);
  const ambientEventsRef = useRef<AmbientEventItem[]>([]);
  const sessionStartTimeRef = useRef<number>(0);
  const sessionIdRef = useRef<string>('');
  const rollingProgressiveHashRef = useRef<string>('');

  const [activeSessionId, setActiveSessionId] = useState<string>('');
  const [elapsedSeconds, setElapsedSeconds] = useState<number>(0);
  const [chunksStored, setChunksStored] = useState<number>(0);
  const [bytesWritten, setBytesWritten] = useState<number>(0);
  const [audioVolume, setAudioVolume] = useState<number>(0);
  const [liveBlockHash, setLiveBlockHash] = useState<string>('');
  const [interimTranscript, setInterimTranscript] = useState<string>('');
  const [transcripts, setTranscripts] = useState<TranscriptItem[]>([]);
  const [ambientEvents, setAmbientEvents] = useState<AmbientEventItem[]>([]);
  const [bookmarks, setBookmarks] = useState<BookmarkItem[]>([]);
  const [cameraActive, setCameraActive] = useState<boolean>(false);
  const [cameraFacingMode, setCameraFacingMode] = useState<'environment' | 'user'>('environment');
  const [cameraError, setCameraError] = useState<string | null>(null);
  const [isSimulatedStream, setIsSimulatedStream] = useState<boolean>(false);
  const [isProcessingSeal, setIsProcessingSeal] = useState<boolean>(false);
  const [quickNoteText, setQuickNoteText] = useState<string>('');
  const [isQuickNoteOpen, setIsQuickNoteOpen] = useState<boolean>(false);
  const [activeSubView, setActiveSubView] = useState<'video' | 'transcriber'>('video');
  const [isScreenLocked, setIsScreenLocked] = useState<boolean>(false);
  const [isStealthBlackout, setIsStealthBlackout] = useState<boolean>(false);
  const [emergency, setEmergency] = useState<EmergencySetup | null>(null);
  const [emergencyDetected, setEmergencyDetected] = useState(false);
  const [emergencyCloudStatus, setEmergencyCloudStatus] = useState('');
  const [emergencySpeechError, setEmergencySpeechError] = useState('');
  const [emergencyLocation, setEmergencyLocation] = useState<EmergencyLocation | null>(null);
  const [dispatcherCopyStatus, setDispatcherCopyStatus] = useState('');
  useEffect(() => setDispatcherCopyStatus(''), [emergency]);

  useEffect(() => {
    if (activeSubViewProp) {
      setActiveSubView(activeSubViewProp);
    }
  }, [activeSubViewProp]);

  const handleSubViewChange = (mode: 'video' | 'transcriber') => {
    if (isRecording || isProcessingSeal) return;
    setActiveSubView(mode);
    if (onChangeSubView) {
      onChangeSubView(mode);
    }
  };

  const timerIntervalRef = useRef<number | null>(null);
  const animationFrameRef = useRef<number | null>(null);

  // Sync ref with state
  useEffect(() => {
    transcriptsRef.current = transcripts;
  }, [transcripts]);

  useEffect(() => {
    ambientEventsRef.current = ambientEvents;
  }, [ambientEvents]);
  useEffect(() => { bookmarksRef.current = bookmarks; }, [bookmarks]);

  // Setup camera preview on mount or fallback canvas simulation
  useEffect(() => {
    mounted.current = true;
    if (!emergencyRequest) void initCameraStream();
    return () => {
      mounted.current = false;
      backupRef.current?.dispose();
      stopCameraStream();
      if (timerIntervalRef.current) clearInterval(timerIntervalRef.current);
      if (animationFrameRef.current) cancelAnimationFrame(animationFrameRef.current);
    };
  }, []);

  const initCameraStream = async (facing: 'environment' | 'user' = cameraFacingMode) => {
    stopCameraStream();
    const generation = cameraGeneration.current;
    const current = () => generation === cameraGeneration.current;
    try {
      setCameraError(null);
      let stream: MediaStream | null = null;

      // Attempt 1: High-res requested camera facing mode with audio
      try {
        stream = await navigator.mediaDevices.getUserMedia({
          video: { width: { ideal: 1280 }, height: { ideal: 720 }, facingMode: facing },
          audio: true
        });
      } catch {
        if (!current()) return;
        // Attempt 2: Any camera with audio
        try {
          stream = await navigator.mediaDevices.getUserMedia({
            video: true,
            audio: true
          });
        } catch {
          if (!current()) return;
          // Attempt 3: Audio only with synthetic video
          try {
            const audioStream = await navigator.mediaDevices.getUserMedia({ audio: true });
            if (!current()) { audioStream.getTracks().forEach(track => track.stop()); return; }
            if (isAndroidApp()) {
              streamRef.current = audioStream;
              audioTranscriptionService.attachStream(audioStream);
              setCameraError('Camera unavailable. Only the microphone is available; grant camera permission to record video.');
              setCameraActive(false);
              return;
            }
            setupSimulatedCanvasStream(audioStream);
            return;
          } catch (micErr) {
            console.warn('Physical camera and microphone permissions unavailable:', micErr);
          }
        }
      }

      if (!current()) { stream?.getTracks().forEach(track => track.stop()); return; }
      if (stream) {
        streamRef.current = stream;
        if (videoRef.current) {
          videoRef.current.srcObject = stream;
        }
        setCameraActive(true);
        setIsSimulatedStream(false);
        audioTranscriptionService.attachStream(stream);
      } else {
        if (isAndroidApp()) { setCameraActive(false); setCameraError('Grant camera and microphone permission to record evidence.'); return; }
        setupSimulatedCanvasStream();
      }
    } catch (err: unknown) {
      if (!current()) return;
      if (isAndroidApp()) { setCameraActive(false); setCameraError('Unable to access camera and microphone. Check Android permissions.'); return; }
      console.warn('Physical camera setup fallback:', err);
      setupSimulatedCanvasStream();
    }
  };

  const toggleCameraFacingMode = async () => {
    const nextMode = cameraFacingMode === 'environment' ? 'user' : 'environment';
    setCameraFacingMode(nextMode);
    await initCameraStream(nextMode);
  };

  // Canvas-based stream so the app always records verifiable video even without webcam hardware
  const setupSimulatedCanvasStream = (realAudioStream?: MediaStream) => {
    try {
      const canvas = canvasRef.current || document.createElement('canvas');
      canvas.width = 640;
      canvas.height = 360;
      const ctx = canvas.getContext('2d');
      if (!ctx) return;

      const drawLoop = () => {
        const now = new Date();
        // Background dark gradient
        const grad = ctx.createLinearGradient(0, 0, 640, 360);
        grad.addColorStop(0, '#090d16');
        grad.addColorStop(1, '#131b2e');
        ctx.fillStyle = grad;
        ctx.fillRect(0, 0, 640, 360);

        // Grid lines
        ctx.strokeStyle = 'rgba(255, 255, 255, 0.05)';
        ctx.lineWidth = 1;
        for (let x = 0; x < 640; x += 40) {
          ctx.beginPath();
          ctx.moveTo(x, 0);
          ctx.lineTo(x, 360);
          ctx.stroke();
        }
        for (let y = 0; y < 360; y += 40) {
          ctx.beginPath();
          ctx.moveTo(0, y);
          ctx.lineTo(640, y);
          ctx.stroke();
        }

        // Crosshairs
        ctx.strokeStyle = 'rgba(16, 185, 129, 0.6)';
        ctx.beginPath();
        ctx.arc(320, 180, 50, 0, Math.PI * 2);
        ctx.stroke();

        // Watermark and Timestamp
        ctx.fillStyle = '#ffffff';
        ctx.font = 'bold 16px monospace';
        ctx.fillText(`EVIDDEX EVIDENCE CAPTURE`, 20, 35);
        ctx.font = '14px monospace';
        ctx.fillStyle = '#10b981';
        ctx.fillText(`UTC: ${now.toISOString()}`, 20, 60);
        ctx.fillText(`SESSION: ${activeSessionId || 'READY'}`, 20, 85);
        ctx.fillText(`AUDIO: ${realAudioStream ? 'LIVE MICROPHONE' : 'SYNTHETIC AUDIO'}`, 20, 110);

        animationFrameRef.current = requestAnimationFrame(drawLoop);
      };

      drawLoop();

      // Create synthetic canvas stream
      const syntheticStream = canvas.captureStream(30);

      // Attach audio: Either real microphone or synthetic oscillator
      if (realAudioStream && realAudioStream.getAudioTracks().length > 0) {
        const audioTrack = realAudioStream.getAudioTracks()[0];
        syntheticStream.addTrack(audioTrack);
        audioTranscriptionService.attachStream(realAudioStream);
      } else {
        try {
          const AudioCtx = window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
          if (AudioCtx) {
            const audioCtx = new AudioCtx();
            const osc = audioCtx.createOscillator();
            const dst = audioCtx.createMediaStreamDestination();
            osc.connect(dst);
            osc.start();
            const audioTrack = dst.stream.getAudioTracks()[0];
            syntheticStream.addTrack(audioTrack);
          }
        } catch {
          // ignore
        }
      }

      streamRef.current = syntheticStream;
      if (videoRef.current) {
        videoRef.current.srcObject = syntheticStream;
      }
      setCameraActive(true);
      setIsSimulatedStream(true);
    } catch (e) {
      setCameraError('Unable to access media stream.');
    }
  };

  const stopCameraStream = () => {
    cameraGeneration.current++;
    if (streamRef.current) {
      streamRef.current.getTracks().forEach((track) => track.stop());
      streamRef.current = null;
    }
  };

  // Helper to select best supported MediaRecorder MIME type
  const getSupportedMimeType = (preferMP4: boolean): string => {
    const webm = [
      'video/webm;codecs=vp9,opus',
      'video/webm;codecs=vp8,opus',
      'video/webm'
    ];
    const mp4 = [
      'video/mp4;codecs=avc1,mp4a.40.2',
      'video/mp4'
    ];
    const candidates = preferMP4 ? [...mp4, ...webm] : [...webm, ...mp4];
    for (const t of candidates) {
      if (typeof MediaRecorder !== 'undefined' && MediaRecorder.isTypeSupported(t)) {
        return t;
      }
    }
    return '';
  };

  // --- START 1-CLICK EVIDENCE RECORDING ---
  const handleStartRecording = async (emergencyProfile?: EmergencySetup) => {
    if (isRecording || isProcessingSeal || starting.current || mediaRecorderRef.current?.state === 'recording') return;
    starting.current = true;
    setCameraError(null);
    setEmergency(emergencyProfile ?? null);
    setEmergencyDetected(false);
    setEmergencySpeechError('');
    setEmergencyLocation(null);
    setEmergencyCloudStatus('');
    backupRef.current?.dispose();
    backupRef.current = null;
    try {
      if (emergencyProfile) {
        if (animationFrameRef.current) cancelAnimationFrame(animationFrameRef.current);
        stopCameraStream();
        const generation = cameraGeneration.current;
        const physical = await requestEmergencyMedia();
        if (!mounted.current || generation !== cameraGeneration.current || document.visibilityState !== 'visible') {
          physical.getTracks().forEach(track => track.stop());
          throw new Error('Keep Eviddex visible to start Emergency Mode.');
        }
        streamRef.current = physical;
        if (videoRef.current) videoRef.current.srcObject = physical;
        setCameraActive(true);
        setIsSimulatedStream(false);
      } else if (!streamRef.current || streamRef.current.getTracks().some(track => track.readyState === 'ended')) {
        await initCameraStream();
      }
      const stream = streamRef.current;
      if (!stream || (isAndroidApp() && stream.getVideoTracks().length === 0)) {
        setCameraError('Camera and microphone access are required. Grant permissions or use the standalone audio recorder.');
        return;
      }
      const sessionId = emergencyProfile ? `EVD-${crypto.randomUUID()}` : 'EVD-' + Math.random().toString(36).substring(2, 9).toUpperCase();
      sessionIdRef.current = sessionId;
      setActiveSessionId(sessionId);
      setElapsedSeconds(0);
      setChunksStored(0);
      setBytesWritten(0);
      setTranscripts([]);
      setAmbientEvents([]);
      setBookmarks([]);
      setInterimTranscript('');
      recordedBlobsRef.current = [];
      chunkWriteQueueRef.current = Promise.resolve();
      bookmarksRef.current = [];
      transcriptsRef.current = [];
      ambientEventsRef.current = [];

      sessionStartTimeRef.current = Date.now();
      const initBlock = await ledgerChainManager.appendBlock(
        sessionId,
        'RECORDING_INIT',
        `${emergencyProfile ? 'Emergency Mode' : 'Live session'} started: ${new Date().toISOString()}`,
        `INIT:${sessionId}`
      );
      rollingProgressiveHashRef.current = initBlock.currentHash;
      setLiveBlockHash(initBlock.currentHash);

      if (emergencyProfile && (!mounted.current || document.visibilityState !== 'visible' || stream.getTracks().some(track => track.readyState !== 'live'))) {
        throw new Error('Camera or microphone access ended before Emergency Mode could start.');
      }
      if (isAndroidApp() && stream.getVideoTracks().length === 0) {
        setCameraError('Video recording requires camera access. Use the standalone audio recorder or grant camera permission.');
        return;
      }
      const mimeType = getSupportedMimeType(!!emergencyProfile);
      const recorderOptions = mimeType ? { mimeType } : undefined;
      const recorder = new MediaRecorder(stream, recorderOptions);
      const captureMime = recorder.mimeType || mimeType || 'video/webm';
      const draft = emergencyProfile ? { id: sessionId, startedAt: sessionStartTimeRef.current, mimeType: captureMime } : null;
      let captionWrites = Promise.resolve();
      if (draft) {
        await dbService.saveEmergencyDraft({ ...draft, transcript: [] });
        if (!mounted.current || document.visibilityState !== 'visible') throw new Error('Keep Eviddex visible to start Emergency Mode.');
      }
      const backup = emergencyProfile ? new EmergencyCloudBackup(sessionId, sessionStartTimeRef.current, captureMime, message => {
        if (mounted.current && sessionIdRef.current === sessionId) setEmergencyCloudStatus(message);
      }) : null;
      backupRef.current = backup;
      let chunkCount = 0;
      let totalBytesAccumulated = 0;

      recorder.ondataavailable = (e: BlobEvent) => {
        chunkWriteQueueRef.current = chunkWriteQueueRef.current.then(async () => {
          if (e.data && e.data.size > 0) {
            recordedBlobsRef.current.push(e.data);
            chunkCount++;
            totalBytesAccumulated += e.data.size;
            setChunksStored(chunkCount);
            setBytesWritten(totalBytesAccumulated);

            // REAL-TIME CRASH PROOF PERSISTENCE TO INDEXEDDB
            await dbService.saveLiveChunk(sessionId, chunkCount, e.data, Date.now());
            backup?.chunk(e.data);

            // Progressive real-time binary chunk hashing into ledger
            try {
              const chunkBuffer = await e.data.arrayBuffer();
              const { chunkContentHash, progressiveHash } = await computeProgressiveMediaHash(
                rollingProgressiveHashRef.current,
                chunkCount,
                chunkBuffer
              );
              rollingProgressiveHashRef.current = progressiveHash;
              setLiveBlockHash(progressiveHash);

              const chunkBlock = await ledgerChainManager.appendBlock(
                sessionId,
                'CHUNK_STREAMED',
                `Media Chunk #${chunkCount} (${e.data.size} B) SHA: ${chunkContentHash.slice(0, 10)}...`,
                `${chunkCount}:${chunkContentHash}:${progressiveHash}`
              );
              setLiveBlockHash(chunkBlock.currentHash);
            } catch (hashErr) {
              console.warn('Progressive chunk hashing error:', hashErr);
            }
          }
        });
        if (emergencyProfile) void chunkWriteQueueRef.current.catch(() => {
          setCameraError('Device storage could only retain completed segments. Saving the available recording.');
          void handleStopRecording();
        });
      };

      // Fired when recorder.stop() completes and ALL chunks are flushed
      recorder.onstop = async () => {
        if (emergencyProfile) {
          stopCameraStream();
          setCameraActive(false);
        }
        try { await chunkWriteQueueRef.current; }
        catch (error) { backup?.finish(); setCameraError('Storage could only retain completed segments. Review the saved evidence.'); setIsProcessingSeal(false); onRecordingStateChange(false); return; }
        await captionWrites;
        backup?.finish();
        await finalizeAndSealRecord(sessionId, captureMime, !!emergencyProfile);
      };

      // Setup dedicated audio recorder for ultra-lightweight, fast AI transcription
      recordedAudioBlobsRef.current = [];
      const audioTracks = stream.getAudioTracks();
      if (audioTracks.length > 0) {
        try {
          const audioOnlyStream = new MediaStream(audioTracks);
          const audioMime = MediaRecorder.isTypeSupported('audio/webm;codecs=opus')
            ? 'audio/webm;codecs=opus'
            : (MediaRecorder.isTypeSupported('audio/webm') ? 'audio/webm' : undefined);
          const aRec = audioMime ? new MediaRecorder(audioOnlyStream, { mimeType: audioMime }) : new MediaRecorder(audioOnlyStream);
          aRec.ondataavailable = (e) => {
            if (e.data && e.data.size > 0) {
              recordedAudioBlobsRef.current.push(e.data);
            }
          };
          aRec.start(1000);
          audioRecorderRef.current = aRec;
        } catch (e) {
          console.warn('Audio recorder initialization note:', e);
        }
      }

      recorder.start(emergencyProfile ? 5000 : 1000);
      mediaRecorderRef.current = recorder;
      onRecordingStateChange(true);

      // Start Background & Lock-Screen Keep-Alive service (Screen WakeLock, MediaSession, Web Worker timer, silent audio loop)
      if (!emergencyProfile && (lockScreenRecordingEnabled || isAndroidApp())) {
        await backgroundRecordingService.start({
          hasVideo: stream.getVideoTracks().length > 0,
          onTick: (elapsed) => {
            setElapsedSeconds(elapsed);
          },
          onScreenLocked: async () => {
            setIsScreenLocked(true);
            try {
              if (mediaRecorderRef.current && mediaRecorderRef.current.state === 'recording') {
                mediaRecorderRef.current.requestData();
              }
            } catch {}

            try {
              const lockBlock = await ledgerChainManager.appendBlock(
                sessionId,
                'SCREEN_LOCKED',
                'Device screen turned off / locked. Background audio stream & cryptographic hashing continuing.',
                `LOCK:${Date.now()}`
              );
              setLiveBlockHash(lockBlock.currentHash);
            } catch (e) {
              console.warn('Screen locked ledger block note:', e);
            }
          },
          onScreenUnlocked: async () => {
            setIsScreenLocked(false);
            try {
              const unlockBlock = await ledgerChainManager.appendBlock(
                sessionId,
                'SCREEN_UNLOCKED',
                'Device screen turned on / unlocked. Foreground HUD active.',
                `UNLOCK:${Date.now()}`
              );
              setLiveBlockHash(unlockBlock.currentHash);
            } catch (e) {
              console.warn('Screen unlocked ledger block note:', e);
            }

            // Revive or inspect video stream if OS paused it during lock
            if (streamRef.current) {
              const videoTracks = streamRef.current.getVideoTracks();
              for (const t of videoTracks) {
                if (t.readyState === 'ended' || !t.enabled) {
                  initCameraStream().catch(console.warn);
                  break;
                }
              }
            }
          },
          onMediaSessionStop: () => {
            handleStopRecording();
          },
          onMediaSessionBookmark: () => {
            addBookmark('Lock-Screen Physical Tag', 'warning');
          }
        });
      } else {
        timerIntervalRef.current = window.setInterval(() => {
          setElapsedSeconds((prev) => prev + 1);
        }, 1000);
      }

      // Start speech-to-text & ambient noise transcription with real stream attached
      audioTranscriptionService.startRecording({
        stream,
        onSpeechError: emergencyProfile ? setEmergencySpeechError : undefined,
        onTranscript: async (item) => {
          if (sessionIdRef.current !== sessionId) return;
          transcriptsRef.current = [...transcriptsRef.current, item];
          setTranscripts((prev) => [...prev, item]);
          if (draft) {
            const transcript = transcriptsRef.current;
            captionWrites = captionWrites.then(() => dbService.saveEmergencyDraft({ ...draft, transcript })).catch(() => {
              setCameraError('The browser could not save the latest caption checkpoint.');
            });
          }
          backup?.captions(transcriptsRef.current);
          if (emergencyProfile && emergencyPhraseMatches(item.text, emergencyProfile.phrase)) setEmergencyDetected(true);
          try {
            // Progressively seal transcript into ledger
            const transBlock = await ledgerChainManager.appendBlock(
              sessionId,
              'TRANSCRIPT_APPEND',
              `Speech [${item.speaker}]: "${item.text.slice(0, 32)}..."`,
              `${item.timestamp}:${item.text}:${item.verificationHash || ''}`
            );
            setLiveBlockHash(transBlock.currentHash);
          } catch (e) {
            console.warn('Transcript ledger block save note:', e);
          }
        },
        onAmbient: async (item) => {
          ambientEventsRef.current = [...ambientEventsRef.current, item];
          setAmbientEvents((prev) => [...prev, item]);
          try {
            const ambBlock = await ledgerChainManager.appendBlock(
              sessionId,
              'AMBIENT_LOG',
              `Ambient [${item.tag}]: ${item.description.slice(0, 30)}...`,
              `${item.timestamp}:${item.tag}:${item.description}`
            );
            setLiveBlockHash(ambBlock.currentHash);
          } catch (e) {
            console.warn('Ambient ledger block save note:', e);
          }
        },
        onInterim: (text) => {
          setInterimTranscript(text);
        },
        onVolumeChange: (vol) => {
          setAudioVolume(vol);
        }
      });
    } catch (err) {
      if (audioRecorderRef.current?.state === 'recording') audioRecorderRef.current.stop();
      if (mediaRecorderRef.current?.state === 'recording') mediaRecorderRef.current.stop();
      else if (emergencyProfile) { stopCameraStream(); setCameraActive(false); backupRef.current?.dispose(); }
      backgroundRecordingService.stop();
      onRecordingStateChange(false);
      setCameraError(err instanceof Error ? err.message : 'Could not start real-time media recorder.');
    } finally {
      starting.current = false;
    }
  };

  const handledEmergency = useRef<string | null>(null);
  useEffect(() => {
    if (!emergencyRequest || emergencyRequest.id === handledEmergency.current) return;
    let current = true;
    queueMicrotask(() => {
      if (!current) return;
      handledEmergency.current = emergencyRequest.id;
      void handleStartRecording(emergencyRequest.profile).finally(onEmergencyHandled);
    });
    return () => { current = false; };
  }, [emergencyRequest]);

  // Auto-start recording when triggered by emergency shortcut or voice
  const lastHandledTriggerRef = useRef<number>(0);
  useEffect(() => {
    if (autoStartTrigger && autoStartTrigger > lastHandledTriggerRef.current && !isRecording) {
      lastHandledTriggerRef.current = autoStartTrigger;
      handleStartRecording();
    }
  }, [autoStartTrigger, isRecording]);

  // --- STOP & SEAL EVIDENCE RECORDING ---
  const handleStopRecording = async () => {
    if (!mediaRecorderRef.current || mediaRecorderRef.current.state === 'inactive') {
      return;
    }

    if (timerIntervalRef.current) {
      clearInterval(timerIntervalRef.current);
      timerIntervalRef.current = null;
    }

    backgroundRecordingService.stop();
    setIsScreenLocked(false);
    setIsStealthBlackout(false);

    audioTranscriptionService.stopRecording();
    setIsProcessingSeal(true);

    // Stop MediaRecorder - this will trigger recorder.onstop handler
    if (audioRecorderRef.current && audioRecorderRef.current.state !== 'inactive') {
      try {
        audioRecorderRef.current.stop();
      } catch {}
    }
    mediaRecorderRef.current.stop();
  };

  useEffect(() => {
    if (!emergency || !isRecording) return;
    const visibility = () => {
      if (document.visibilityState === 'hidden') void handleStopRecording();
    };
    const pageHide = () => { void handleStopRecording(); };
    const interrupted = () => {
      setCameraError('Camera or microphone was interrupted. Saving the available recording.');
      void handleStopRecording();
    };
    const tracks = streamRef.current?.getTracks() ?? [];
    for (const track of tracks) track.addEventListener('ended', interrupted);
    document.addEventListener('visibilitychange', visibility);
    window.addEventListener('pagehide', pageHide);
    visibility();
    const watch = navigator.geolocation?.watchPosition(({ coords, timestamp }) => {
      setEmergencyLocation({ latitude: coords.latitude, longitude: coords.longitude, accuracy: coords.accuracy, timestamp });
    }, () => setEmergencyLocation(null), { enableHighAccuracy: true, maximumAge: 0 });

    let released = false;
    let lock: WakeLockSentinel | undefined;
    void navigator.wakeLock?.request('screen').then(sentinel => {
      if (released) void sentinel.release(); else lock = sentinel;
    }).catch(() => {});
    return () => {
      released = true;
      void lock?.release();
      for (const track of tracks) track.removeEventListener('ended', interrupted);
      document.removeEventListener('visibilitychange', visibility);
      window.removeEventListener('pagehide', pageHide);
      if (watch !== undefined) navigator.geolocation.clearWatch(watch);
    };
  }, [emergency, isRecording]);

  useEffect(() => {
    const stop = () => { void handleStopRecording(); };
    const bookmark = ((event: CustomEvent) => { void addBookmark(event.detail?.note || 'Voice flagged event', 'warning'); }) as EventListener;
    window.addEventListener('eviddex-stop-recording', stop);
    window.addEventListener('eviddex-add-bookmark', bookmark);
    return () => {
      window.removeEventListener('eviddex-stop-recording', stop);
      window.removeEventListener('eviddex-add-bookmark', bookmark);
    };
  }, []);

  useEffect(() => {
    return () => {
      backgroundRecordingService.stop();
    };
  }, []);

  const finalizeAndSealRecord = async (sessionId: string, actualMimeType: string, isEmergency = false) => {
    try {
      // 1. Gather recorded blobs from memory, or fallback to IndexedDB chunks
      let combinedBlob: Blob;
      if (recordedBlobsRef.current.length > 0) {
        combinedBlob = new Blob(recordedBlobsRef.current, { type: actualMimeType });
      } else {
        const rawChunks = await dbService.getLiveChunks(sessionId);
        const blobParts = rawChunks.map((c) => c.blob);
        combinedBlob = new Blob(blobParts, { type: actualMimeType });
      }

      const finalBytes = combinedBlob.size;
      if (isEmergency && !finalBytes) throw new Error('Camera and microphone produced no usable recording.');
      const finalDuration = Math.max(1, Math.round((Date.now() - sessionStartTimeRef.current) / 1000));
      const finalChunksCount = recordedBlobsRef.current.length || (await dbService.getLiveChunks(sessionId)).length;

      // 2. Cloud AI transcription fallback using the recorded audio track
      let finalTranscripts = [...transcriptsRef.current];
      let finalAmbient = [...ambientEventsRef.current];
      let transcriptionModel = 'Live speech recognition';

      if (finalTranscripts.length === 0) {
        try {
          const audioBlobToTranscribe =
            recordedAudioBlobsRef.current.length > 0
              ? new Blob(recordedAudioBlobsRef.current, { type: 'audio/webm' })
              : combinedBlob;

          const aiTranscription = await audioTranscriptionService.transcribeWithCloudAi(audioBlobToTranscribe, sessionId);
          if (aiTranscription.error) setCameraError(`Recording saved without AI transcription: ${aiTranscription.error}`);
          if (aiTranscription.transcript && aiTranscription.transcript.length > 0) {
            finalTranscripts = aiTranscription.transcript;
            transcriptionModel = aiTranscription.modelUsed || 'Cloud transcription';
            setTranscripts(finalTranscripts);
          }

          if (finalAmbient.length === 0 && aiTranscription.ambientEvents && aiTranscription.ambientEvents.length > 0) {
            finalAmbient = aiTranscription.ambientEvents;
            setAmbientEvents(finalAmbient);
          }
        } catch (err) {
          console.warn('AI transcription processing fallback note:', err);
        }
      }

      if (finalAmbient.length === 0) {
        finalAmbient = [
          {
            id: 'amb-1',
            timestamp: Date.now(),
            relativeTime: '00:00',
            tag: 'AMBIENT_AUDIO',
            description: 'Microphone ambient audio channel recorded.',
          }
        ];
        setAmbientEvents(finalAmbient);
      }

      // 3. Cryptographic Blockchain Proof computation
      const latestBlockBeforeProof = await ledgerChainManager.getLatestBlock();
      const parentHash = latestBlockBeforeProof ? latestBlockBeforeProof.currentHash : GENESIS_PREVIOUS_HASH;
      const proofBlockIndex = latestBlockBeforeProof ? latestBlockBeforeProof.index + 1 : 1;

      const blockchainProof = await generateEvidenceBlockchainProof(
        sessionId,
        sessionStartTimeRef.current || Date.now(),
        finalDuration,
        finalBytes,
        finalChunksCount,
        finalTranscripts,
        bookmarksRef.current,
        parentHash,
        proofBlockIndex
      );

      // 4. Create complete Evidence Record
      const record: EvidenceRecord = {
        id: sessionId,
        title: `${isEmergency ? 'Emergency Mode' : 'Field Incident'} ${sessionId} (${new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })})`,
        timestamp: Date.now(),
        isoTimestamp: new Date().toISOString(),
        duration: finalDuration,
        mediaType: 'video',
        mimeType: actualMimeType,
        blobData: combinedBlob,
        videoBlobUrl: URL.createObjectURL(combinedBlob),
        chunksCount: finalChunksCount,
        totalBytes: finalBytes,
        transcript: finalTranscripts,
        ambientEvents: finalAmbient,
        bookmarks: bookmarksRef.current,
        blockchain: blockchainProof,
        deviceMetadata: {
          userAgent: navigator.userAgent,
          networkStatus: navigator.onLine ? 'online' : 'offline',
          location: null,
          batteryLevel: null
        },
        syncStatus: 'pending',
        cloudSynced: false,
        lastSyncedAt: undefined
      };

      // 5. Save to permanent encrypted DB (IndexedDB)
      await dbService.saveEvidence(record);
      if (isEmergency) await dbService.removeEmergencyDraft(sessionId).catch(() => {});

      // Local sealing must not wait for unavailable cloud services or claim media upload.
      // Firestore stores metadata only; raw media stays on this device.
      if (!isEmergency && navigator.onLine) void firebaseDb.saveEvidenceToCloud(record).catch(console.warn);

      // 7. Add final sealing block to blockchain ledger
      try {
        const sealBlock = await ledgerChainManager.appendBlock(
          sessionId,
          'RECORDING_SEALED',
          `Sealed Evidence ${sessionId}: ${finalDuration}s, ${(finalBytes / 1024 / 1024).toFixed(2)}MB, ${finalTranscripts.length} Transcripts`,
          blockchainProof.merkleRoot
        );
        setLiveBlockHash(sealBlock.currentHash);
      } catch (ledgerErr) {
        console.warn('Sealing ledger block note:', ledgerErr);
      }

      // 8. Transcriber's isolated job: emit verbatim transcripts & ambient information to Chatbot
      audioTranscriptionService.emitToChatbot({
        sessionId,
        transcripts: finalTranscripts,
        ambientEvents: finalAmbient,
        summary: `Field Evidence ${sessionId}: ${finalTranscripts.length} verbatim transcripts, ${finalAmbient.length} ambient cues sealed.`,
        modelUsed: transcriptionModel,
        audioDurationSeconds: finalDuration
      });

      // 9. Notify parent and refresh evidence vault
      onEvidenceCreated(record);
    } catch (sealFatalErr) {
      console.error('Fatal finalize and seal error:', sealFatalErr);
      if (isEmergency) setCameraError(sealFatalErr instanceof Error ? sealFatalErr.message : 'The emergency recording could not be sealed.');
    } finally {
      setIsProcessingSeal(false);
      onRecordingStateChange(false);
    }
  };

  // High-stress 1-click incident bookmark tags
  const addBookmark = async (label: string, severity: BookmarkItem['severity'] = 'info') => {
    if (mediaRecorderRef.current?.state !== 'recording') return;
    const now = Date.now();
    const elapsedSec = Math.max(0, Math.floor((now - sessionStartTimeRef.current) / 1000));
    const minutes = Math.floor(elapsedSec / 60).toString().padStart(2, '0');
    const seconds = (elapsedSec % 60).toString().padStart(2, '0');

    const newBookmark: BookmarkItem = {
      id: 'bm-' + Math.random().toString(36).substring(2, 9),
      timestamp: now,
      relativeTime: `${minutes}:${seconds}`,
      label,
      severity
    };

    setBookmarks((prev) => [...prev, newBookmark]);

    // Progressive ledger block for bookmark
    try {
      const block = await ledgerChainManager.appendBlock(
        sessionIdRef.current,
        'BOOKMARK_LOG',
        `Bookmark: [${label}]`,
        `${newBookmark.relativeTime}:${label}:${now}`
      );
      setLiveBlockHash(block.currentHash);
    } catch (e) {
      console.warn('Bookmark ledger append note:', e);
    }
  };

  // User quick verbal/text statement injection into transcript stream
  const handleAddQuickNote = async () => {
    if (!quickNoteText.trim() || !isRecording) return;
    const now = Date.now();
    const elapsedSec = elapsedSeconds;
    const minutes = Math.floor(elapsedSec / 60).toString().padStart(2, '0');
    const seconds = (elapsedSec % 60).toString().padStart(2, '0');

    const noteItem: TranscriptItem = {
      id: 'tr-user-' + Math.random().toString(36).substring(2, 9),
      timestamp: now,
      relativeTime: `${minutes}:${seconds}`,
      text: quickNoteText.trim(),
      speaker: 'User Note',
      confidence: 1.0
    };

    setTranscripts((prev) => [...prev, noteItem]);
    setQuickNoteText('');
    setIsQuickNoteOpen(false);

    try {
      const block = await ledgerChainManager.appendBlock(
        activeSessionId,
        'TRANSCRIPT_APPEND',
        `User Note: "${noteItem.text}"`,
        `${noteItem.timestamp}:${noteItem.text}`
      );
      setLiveBlockHash(block.currentHash);
    } catch (e) {
      console.warn('Quick note ledger append note:', e);
    }
  };

  const formatTimer = (totalSeconds: number) => {
    const mins = Math.floor(totalSeconds / 60).toString().padStart(2, '0');
    const secs = (totalSeconds % 60).toString().padStart(2, '0');
    return `${mins}:${secs}`;
  };

  const formatBytes = (bytes: number) => {
    if (bytes < 1024) return `${bytes} B`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / 1024 / 1024).toFixed(2)} MB`;
  };

  if (!vault.unlocked && activeSubView === 'video') return <div className="p-6 space-y-4" data-testid="locked-recorder"><p>The vault is locked. {isRecording ? 'Capture continues; transcript and evidence history are hidden.' : 'Unlock to view saved evidence.'}</p>{isRecording && <button className="bg-emerald-600 px-4 py-2 rounded" onClick={() => { void handleStopRecording(); }}>Stop and retain recording</button>}</div>;
  return (
    <div className={`w-full max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-6 space-y-6 ${fontSize === 'large' ? 'text-lg' : fontSize === 'xlarge' ? 'text-xl' : 'text-base'}`}>
      {/* Top Banner / Operational Status */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 border-b border-neutral-800 pb-4">
        <div>
          <h1 className="text-xl sm:text-2xl font-bold tracking-tight text-white flex items-center gap-2.5">
            <span>{emergency ? 'Emergency Mode' : 'Evidence Capture Console'}</span>
            {isRecording && (
              <span className="inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded text-xs font-mono font-semibold bg-rose-950/80 text-rose-400 border border-rose-800 animate-pulse">
                <span className="h-2 w-2 rounded-full bg-rose-500" />
                LIVE STREAMING
              </span>
            )}
            {isProcessingSeal && (
              <span className="inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded text-xs font-mono font-semibold bg-emerald-950/80 text-emerald-400 border border-emerald-800 animate-pulse">
                <Loader2 className="h-3 w-3 animate-spin" />
                SEALING & TRANSCRIBING...
              </span>
            )}
          </h1>
          <p className="text-xs sm:text-sm text-neutral-400 mt-1">
            Real-time video & audio streaming directly into tamper-proof cryptographic ledger.
          </p>
        </div>

        {/* Live Storage & Blockchain metrics */}
        <div className="flex items-center gap-4 text-xs font-mono text-neutral-400">
          <div className="flex items-center gap-1.5 bg-neutral-900 border border-neutral-800 px-3 py-1.5 rounded-lg">
            <HardDrive className="h-3.5 w-3.5 text-emerald-400" />
            <span>Chunks: <strong className="text-neutral-200 tabular-nums">{chunksStored}</strong></span>
          </div>
          <div className="flex items-center gap-1.5 bg-neutral-900 border border-neutral-800 px-3 py-1.5 rounded-lg">
            <Layers className="h-3.5 w-3.5 text-emerald-400" />
            <span>Size: <strong className="text-neutral-200 tabular-nums">{formatBytes(bytesWritten)}</strong></span>
          </div>
        </div>
      </div>

      {emergency && <section className="space-y-3 rounded-xl border border-amber-500/40 bg-neutral-900 p-4 text-sm" aria-label="Emergency actions">
        <p>Keep Eviddex visible. This capture ends when your browser moves to the background.</p>
        {emergencyCloudStatus && <p role="status">{emergencyCloudStatus}</p>}
        {emergencySpeechError && <p className="text-amber-300">Live speech recognition is unavailable. Camera and microphone capture can continue.</p>}
        {emergencyDetected && <p role="status" className="font-bold text-amber-300">Trigger heard. Confirm the call in Phone to connect to 911.</p>}
        <a href="tel:911" className="inline-flex rounded-lg bg-amber-400 px-4 py-2 font-bold text-neutral-950">Open 911 dialer</a>
        <p className="font-semibold">Message for the dispatcher</p>
        <p className="whitespace-pre-wrap break-words">{emergencyMessage(emergency.callerName, emergencyLocation, Date.now(), emergency.messageTemplate)}</p>
        <button type="button" className="rounded-lg border border-neutral-700 px-3 py-2 font-semibold" onClick={async () => {
          try {
            await navigator.clipboard.writeText(emergencyMessage(emergency.callerName, emergencyLocation, Date.now(), emergency.messageTemplate));
            setDispatcherCopyStatus('Message copied.');
          } catch {
            setDispatcherCopyStatus('Select the message text to copy it.');
          }
        }}>Copy message</button>
        {dispatcherCopyStatus && <p role="status">{dispatcherCopyStatus}</p>}
      </section>}

      {/* Sub-navigation to toggle between Video Recorder & Standalone Transcriber */}
      <div className="flex border-b border-neutral-800 pb-px mb-2">
        <button
          onClick={() => handleSubViewChange('video')}
          className={`px-4 py-2 text-xs font-bold font-mono tracking-wider uppercase border-b-2 transition-all flex items-center gap-2 ${
            activeSubView === 'video'
              ? 'border-emerald-500 text-emerald-400'
              : 'border-transparent text-neutral-400 hover:text-neutral-200'
          }`}
        >
          <Video className="h-4 w-4" />
          <span>🎥 Video & Audio Capture console</span>
        </button>
        <button
          onClick={() => handleSubViewChange('transcriber')}
          className={`px-4 py-2 text-xs font-bold font-mono tracking-wider uppercase border-b-2 transition-all flex items-center gap-2 ${
            activeSubView === 'transcriber'
              ? 'border-emerald-500 text-emerald-400'
              : 'border-transparent text-neutral-400 hover:text-neutral-200'
          }`}
        >
          <Mic className="h-4 w-4" />
          <span>🎤 Standalone Voice Transcriber Studio</span>
        </button>
      </div>

      {activeSubView === 'video' ? (
        /* Main Viewport & Console Layout */
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-6 animate-in fade-in duration-150">
          {/* Left 2 Cols: High-Visibility Video Viewport & Captions */}
          <div className="lg:col-span-2 space-y-4">
            <div className="relative aspect-video w-full rounded-2xl overflow-hidden bg-neutral-950 border border-neutral-800 shadow-2xl flex items-center justify-center">
              {/* Live Camera Video */}
              <video
                ref={videoRef}
                autoPlay
                playsInline
                muted
                className="h-full w-full object-cover"
              />

              <canvas ref={canvasRef} className="hidden" />

              {/* Error or No Camera Fallback Notice */}
              {cameraError && (
                <div className="absolute inset-0 flex flex-col items-center justify-center p-4 bg-neutral-950/90 text-center">
                  <AlertTriangle className="h-10 w-10 text-amber-400 mb-2" />
                  <p className="text-sm font-medium text-white mb-2">{cameraError}</p>
                  <button
                    onClick={() => initCameraStream()}
                    className="px-4 py-2 text-xs font-semibold bg-neutral-800 hover:bg-neutral-700 text-neutral-200 rounded-lg cursor-pointer"
                  >
                    Retry Camera Initialization
                  </button>
                </div>
              )}

              {/* In-Frame Status HUD Overlay */}
              <div className="absolute top-3 left-3 right-3 flex items-center justify-between pointer-events-none">
                <div className="flex items-center gap-2 bg-neutral-950/80 backdrop-blur-md px-3 py-1.5 rounded-lg border border-neutral-800 text-xs font-mono">
                  {isRecording ? (
                    <>
                      <span className="h-2.5 w-2.5 rounded-full bg-rose-500 animate-ping" />
                      <span className="text-white font-bold tabular-nums text-sm">
                        {formatTimer(elapsedSeconds)}
                      </span>
                      <span className="text-neutral-500">·</span>
                      <span className="text-emerald-400">SEALED IN FLIGHT</span>
                    </>
                  ) : (
                    <>
                      <span className="h-2 w-2 rounded-full bg-neutral-500" />
                      <span className="text-neutral-400">STANDBY MODE</span>
                      {isSimulatedStream && (
                        <span className="text-xs text-amber-400">· Sensor Telemetry Feed</span>
                      )}
                    </>
                  )}
                </div>

                {/* Audio visualizer meter */}
                {isRecording && (
                  <div className="flex items-center gap-2">
                    {lockScreenRecordingEnabled && !emergency && (
                      <div className="hidden sm:flex items-center gap-1.5 bg-neutral-950/80 backdrop-blur-md px-2.5 py-1.5 rounded-lg border border-emerald-800/60 text-xs font-mono text-emerald-400">
                        {isScreenLocked ? <Lock className="h-3 w-3 text-amber-400" /> : <ShieldCheck className="h-3 w-3 text-emerald-400" />}
                        <span className="text-[10px]">
                          {isScreenLocked ? 'SCREEN LOCKED • CAPTURING' : 'LOCK-SCREEN READY'}
                        </span>
                      </div>
                    )}
                    <div className="flex items-center gap-2 bg-neutral-950/80 backdrop-blur-md px-2.5 py-1.5 rounded-lg border border-neutral-800 text-xs font-mono">
                      <div className="flex items-center gap-1 text-emerald-400">
                        <Mic className="h-3.5 w-3.5" />
                        <span className="text-[11px] font-bold">MIC</span>
                      </div>
                      <div className="w-16 h-2 bg-neutral-800 rounded-full overflow-hidden">
                        <div
                          className="h-full bg-emerald-400 transition-all duration-75"
                          style={{ width: `${Math.max(5, audioVolume)}%` }}
                        />
                      </div>
                      <span className="text-[10px] text-neutral-400 tabular-nums">{audioVolume}dB</span>
                    </div>
                  </div>
                )}
              </div>

              {/* Live Closed Caption & Ambient Noise Subtitle Bar */}
              {(liveClosedCaptions || emergency) && (
                <div className="absolute bottom-3 inset-x-3 pointer-events-none">
                  <div className="bg-neutral-950/85 backdrop-blur-md border border-neutral-700/80 rounded-xl p-3 shadow-lg">
                    <div className="flex items-center justify-between text-xs font-mono text-emerald-400 mb-1">
                      <div className="flex items-center gap-1.5">
                        <Radio className="h-3 w-3 animate-pulse" />
                        <span>LIVE TRANSCRIPT & SPEECH CAPTION</span>
                      </div>
                      <span className="text-[10px] text-neutral-400">
                        {audioTranscriptionService.speechRecognitionAvailable
                          ? 'Web Speech Engine'
                          : 'Cloud transcription on seal'}
                      </span>
                    </div>
                    <p className="text-sm font-medium text-white min-h-[1.5rem] leading-relaxed">
                      {interimTranscript ||
                        (transcripts.length > 0
                          ? transcripts[transcripts.length - 1].text
                          : isRecording
                          ? audioVolume > 20
                            ? '🎤 Voice acoustic energy detected — transcribing speech...'
                            : 'Listening for speech and ambient audio...'
                          : 'Captions active during recording.')}
                    </p>
                  </div>
                </div>
              )}
            </div>

            {/* Primary Action Console Bar (Ultra Simple 1-Click Interface) */}
            <div className="flex flex-col sm:flex-row items-center justify-between gap-4 p-4 rounded-2xl bg-neutral-900 border border-neutral-800">
              {!isRecording ? (
                <button
                  onClick={() => void handleStartRecording(emergency ?? undefined)}
                  disabled={isProcessingSeal}
                  className="w-full sm:w-auto flex-1 flex items-center justify-center gap-3 py-3.5 px-6 rounded-xl bg-rose-600 hover:bg-rose-500 text-white font-bold text-base transition-all shadow-lg hover:shadow-rose-600/30 active:scale-95 disabled:opacity-50"
                >
                  <Camera className="h-5 w-5" />
                  <span>Start One-Touch Recording</span>
                </button>
              ) : (
                <button
                  onClick={handleStopRecording}
                  disabled={isProcessingSeal}
                  className="w-full sm:w-auto flex-1 flex items-center justify-center gap-3 py-3.5 px-6 rounded-xl bg-neutral-100 hover:bg-white text-neutral-950 font-bold text-base transition-all shadow-lg active:scale-95 disabled:opacity-50"
                >
                  {isProcessingSeal ? (
                    <>
                      <Loader2 className="h-5 w-5 animate-spin text-neutral-950" />
                      <span>Sealing Video & Transcribing...</span>
                    </>
                  ) : (
                    <>
                      <Square className="h-5 w-5 fill-current text-rose-600" />
                      <span>Stop & Cryptographically Seal</span>
                    </>
                  )}
                </button>
              )}

              {/* Quick statement input toggle */}
              {isRecording && (
                <>
                  <button
                    onClick={() => setIsQuickNoteOpen(!isQuickNoteOpen)}
                    className="px-3.5 py-3 rounded-xl bg-neutral-800 hover:bg-neutral-700 text-neutral-200 text-xs font-semibold border border-neutral-700 flex items-center gap-1.5 transition-colors whitespace-nowrap"
                  >
                    <PlusCircle className="h-4 w-4 text-emerald-400" />
                    <span>Log Spoken Note</span>
                  </button>

                  <button
                    onClick={() => setIsStealthBlackout(true)}
                    className="px-3.5 py-3 rounded-xl bg-neutral-800 hover:bg-neutral-700 text-neutral-200 text-xs font-semibold border border-neutral-700 flex items-center gap-1.5 transition-colors whitespace-nowrap"
                    title="Simulate blacked-out screen while recording continues silently"
                  >
                    <EyeOff className="h-4 w-4 text-amber-400" />
                    <span className="hidden sm:inline">Stealth Blackout</span>
                  </button>
                </>
              )}

              {/* Camera flip / hardware reconnect button */}
              <button
                onClick={cameraActive ? toggleCameraFacingMode : () => initCameraStream()}
                className="px-3.5 py-3 rounded-xl bg-neutral-800 hover:bg-neutral-700 text-neutral-300 text-xs font-semibold border border-neutral-700 transition-colors whitespace-nowrap flex items-center gap-1.5 cursor-pointer"
                title="Flip between Front and Rear environment cameras or retry hardware connection"
              >
                <Camera className="h-4 w-4 text-emerald-400" />
                <span>{cameraActive ? `Flip Camera (${cameraFacingMode === 'environment' ? 'Rear' : 'Front'})` : 'Connect Hardware Camera'}</span>
              </button>
            </div>

            {/* Lock-Screen Continuous Evidence Collection Banner */}
            {isRecording && lockScreenRecordingEnabled && !emergency && (
              <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 p-3.5 rounded-2xl bg-neutral-900/90 border border-emerald-900/50 shadow-sm text-xs font-mono">
                <div className="flex items-center gap-2.5">
                  <div className="p-2 rounded-xl bg-emerald-500/10 text-emerald-400 border border-emerald-500/20 shrink-0">
                    <Lock className="h-4 w-4" />
                  </div>
                  <div>
                    <span className="font-bold text-white block">
                      Lock-Screen Continuous Evidence Collection Active
                    </span>
                    <span className="text-[11px] text-neutral-400">
                      You can lock your phone or turn off the screen. Audio capture, verbatim transcripts, and blockchain hashes will keep running uninterrupted.
                    </span>
                  </div>
                </div>
                <div className="flex items-center gap-2 shrink-0">
                  <span className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg text-[10px] font-bold bg-emerald-950 text-emerald-400 border border-emerald-800">
                    <span className="h-1.5 w-1.5 rounded-full bg-emerald-400 animate-pulse" />
                    <span>WAKELOCK & WORKER ENGAGED</span>
                  </span>
                </div>
              </div>
            )}

            {/* Quick statement text entry modal / drawer */}
            {isQuickNoteOpen && isRecording && (
              <div className="p-3 bg-neutral-900/90 border border-emerald-500/40 rounded-xl space-y-2">
                <label className="text-xs font-bold text-emerald-400 block">
                  Direct Verbal / Incident Statement
                </label>
                <div className="flex gap-2">
                  <input
                    type="text"
                    value={quickNoteText}
                    onChange={(e) => setQuickNoteText(e.target.value)}
                    onKeyDown={(e) => e.key === 'Enter' && handleAddQuickNote()}
                    placeholder="e.g. Officer Badge #491, Vehicle Plate CA 7XYZ123..."
                    className="flex-1 bg-neutral-950 border border-neutral-700 px-3 py-2 text-xs rounded-lg text-white focus:outline-none focus:border-emerald-500"
                  />
                  <button
                    onClick={handleAddQuickNote}
                    className="px-3 py-2 bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-bold rounded-lg"
                  >
                    Append
                  </button>
                </div>
              </div>
            )}

            {/* Rapid Incident Bookmarking (High-Stress Touch Targets) */}
            {isRecording && (
              <div className="p-4 rounded-2xl bg-neutral-900/60 border border-neutral-800 space-y-2.5">
                <div className="flex items-center justify-between text-xs text-neutral-400 font-medium">
                  <span className="flex items-center gap-1.5">
                    <Bookmark className="h-3.5 w-3.5 text-emerald-400" />
                    <span>High-Stress Rapid Bookmarking (1-Touch Incident Logging)</span>
                  </span>
                  <span className="font-mono tabular-nums">{bookmarks.length} pinned</span>
                </div>

                <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
                  <button
                    onClick={() => addBookmark('Verbal Notice / Advisory', 'info')}
                    className="py-2.5 px-3 rounded-xl bg-neutral-800 hover:bg-neutral-700 border border-neutral-700 text-xs font-semibold text-neutral-200 text-left transition-all active:scale-95"
                  >
                    Verbal Warning
                  </button>
                  <button
                    onClick={() => addBookmark('Physical Interaction', 'warning')}
                    className="py-2.5 px-3 rounded-xl bg-amber-950/40 hover:bg-amber-900/50 border border-amber-800/80 text-xs font-semibold text-amber-200 text-left transition-all active:scale-95"
                  >
                    Physical Contact
                  </button>
                  <button
                    onClick={() => addBookmark('ID Badge / Credentials Declared', 'info')}
                    className="py-2.5 px-3 rounded-xl bg-neutral-800 hover:bg-neutral-700 border border-neutral-700 text-xs font-semibold text-neutral-200 text-left transition-all active:scale-95"
                  >
                    Badge / ID Sighted
                  </button>
                  <button
                    onClick={() => addBookmark('Hostile / Threat Escalation', 'critical')}
                    className="py-2.5 px-3 rounded-xl bg-rose-950/40 hover:bg-rose-900/50 border border-rose-800/80 text-xs font-semibold text-rose-200 text-left transition-all active:scale-95"
                  >
                    Threat Escalation
                  </button>
                </div>
              </div>
            )}
          </div>

          {/* Right Col: Live Cryptographic Ledger Stream & Transcripts */}
          <div className="space-y-4">
            {/* Live Blockchain Stream Card */}
            <div className="p-4 rounded-2xl bg-neutral-900 border border-neutral-800 space-y-3">
              <div className="flex items-center justify-between text-xs">
                <span className="font-bold text-neutral-200 flex items-center gap-1.5">
                  <ShieldCheck className="h-4 w-4 text-emerald-400" />
                  <span>Cryptographic Chain</span>
                </span>
                <span className="font-mono text-emerald-400 text-[11px]">SHA-256 ACTIVE</span>
              </div>

              <div className="space-y-2 font-mono text-xs">
                <div className="bg-neutral-950 p-2.5 rounded-lg border border-neutral-800">
                  <div className="text-neutral-500 text-[10px] uppercase">Active Session ID</div>
                  <div className="text-neutral-200 font-bold truncate">
                    {activeSessionId || 'SESSION-STANDBY'}
                  </div>
                </div>

                <div className="bg-neutral-950 p-2.5 rounded-lg border border-neutral-800">
                  <div className="text-neutral-500 text-[10px] uppercase">Current Live Block Hash</div>
                  <div className="text-emerald-400 font-mono text-[11px] truncate">
                    {liveBlockHash || 'Pending recording initialization...'}
                  </div>
                </div>
              </div>
            </div>

            {/* Real-Time Transcript & Ambient Audio Feed */}
            <div className="p-4 rounded-2xl bg-neutral-900 border border-neutral-800 space-y-3 flex flex-col h-[320px]">
              <div className="flex items-center justify-between text-xs border-b border-neutral-800 pb-2">
                <span className="font-bold text-neutral-200 flex items-center gap-1.5">
                  <FileText className="h-4 w-4 text-emerald-400" />
                  <span>Live Audio & Ambient Log</span>
                </span>
                <span className="font-mono text-neutral-500 text-[11px]">
                  {transcripts.length + ambientEvents.length} events
                </span>
              </div>

              <div className="flex-1 overflow-y-auto space-y-2.5 pr-1 text-xs">
                {transcripts.length === 0 && ambientEvents.length === 0 ? (
                  <div className="h-full flex flex-col items-center justify-center text-neutral-500 text-center p-4">
                    <Mic className="h-6 w-6 mb-2 opacity-50" />
                    <p>Audio transcribing will populate here with exact millisecond timestamps.</p>
                    <p className="text-[11px] text-neutral-600 mt-2">
                      Speech is also transcribed when cloud AI access is available during sealing.
                    </p>
                  </div>
                ) : (
                  <>
                    {transcripts.map((t) => (
                      <div
                        key={t.id}
                        className="p-2 rounded-lg bg-neutral-950 border border-neutral-800 space-y-0.5"
                      >
                        <div className="flex items-center justify-between text-[10px] font-mono text-neutral-500">
                          <span>{t.relativeTime}</span>
                          {t.speaker && <span className="text-emerald-400">{t.speaker}</span>}
                          {t.isAmbient && <span className="text-amber-400">[Ambient Noise]</span>}
                        </div>
                        <p className="text-neutral-200">{t.text}</p>
                      </div>
                    ))}

                    {ambientEvents.map((a) => (
                      <div
                        key={a.id}
                        className="p-2 rounded-lg bg-neutral-950 border border-amber-900/40 text-[11px] space-y-0.5"
                      >
                        <div className="flex items-center justify-between font-mono text-[10px] text-amber-400">
                          <span>{a.relativeTime}</span>
                          <span>{a.tag}</span>
                        </div>
                        <p className="text-neutral-300">{a.description}</p>
                      </div>
                    ))}
                  </>
                )}
              </div>
            </div>
          </div>
        </div>
      ) : (
        /* Standalone Voice Transcriber Studio */
        <div className="animate-in fade-in duration-150 max-w-4xl mx-auto">
          <TranscriberStudio
            onRecordingStateChange={onRecordingStateChange}
            onOpenChatbotTab={onOpenChatbotWidget}
            autoStartTrigger={autoStartAudioTrigger}
            onDataSentToChatbot={onDataSentToChatbot}
          />
        </div>
      )}

      {/* Full-Screen Stealth Blackout Mode (Simulates powered-off phone screen) */}
      {isRecording && isStealthBlackout && (
        <div
          onClick={() => setIsStealthBlackout(false)}
          className="fixed inset-0 z-50 bg-black flex flex-col items-center justify-between p-8 select-none cursor-pointer"
        >
          <div className="text-[10px] text-neutral-900 font-mono select-none">.</div>
          <div className="text-center space-y-2 opacity-30 hover:opacity-90 transition duration-300">
            <div className="flex items-center justify-center gap-2 text-neutral-500 text-xs font-mono">
              <EyeOff className="h-4 w-4" />
              <span>STEALTH BLACKOUT ACTIVE</span>
            </div>
            <p className="text-[11px] text-neutral-500 font-mono">
              Audio, verbatim speech & cryptographic ledger active.
            </p>
            <p className="text-[10px] text-neutral-600 font-mono">
              Tap anywhere on screen to restore HUD controls
            </p>
          </div>
          <div className="text-[10px] text-neutral-900 font-mono select-none">.</div>
        </div>
      )}
    </div>
  );
};
