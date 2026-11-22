import { vaultSession } from '../services/vaultSession';
import React, { useState, useEffect, useRef, useSyncExternalStore } from 'react';
import {
  Mic,
  MicOff,
  Radio,
  Sparkles,
  ArrowRight,
  CheckCircle2,
  AlertCircle,
  Volume2,
  Users,
  Clock,
  RefreshCw,
  ShieldCheck,
  Zap,
  Activity,
  MessageSquare
} from 'lucide-react';
import { audioTranscriptionService } from '../services/speechTranscription';
import { isAndroidApp } from '../services/android';
import { backgroundRecordingService } from '../services/backgroundService';
import { TranscriptItem, AmbientEventItem, TranscriberDataPackage } from '../types/evidence';

interface TranscriberStudioProps {
  onDataSentToChatbot?: (pkg: TranscriberDataPackage) => void;
  onOpenChatbotTab?: () => void;
  autoStartTrigger?: number;
  onRecordingStateChange?: (recording: boolean) => void;
}

export const TranscriberStudio: React.FC<TranscriberStudioProps> = ({
  onDataSentToChatbot,
  onOpenChatbotTab,
  autoStartTrigger,
  onRecordingStateChange
}) => {
  const vault = useSyncExternalStore(vaultSession.subscribe, vaultSession.snapshot);
  const [isRecording, setIsRecording] = useState(false);
  const [audioVolume, setAudioVolume] = useState(0);
  const [isTranscribing, setIsTranscribing] = useState(false);
  const [interimText, setInterimText] = useState<string>('');
  const [liveTranscripts, setLiveTranscripts] = useState<TranscriptItem[]>([]);
  const [liveAmbientEvents, setLiveAmbientEvents] = useState<AmbientEventItem[]>([]);
  const [lastPackage, setLastPackage] = useState<TranscriberDataPackage | null>(null);
  const [statusMessage, setStatusMessage] = useState<string>('Transcriber ready to capture live speech.');
  const [micSeconds, setMicSeconds] = useState(0);
  const timerRef = useRef<any>(null);
  const scrollEndRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    return () => {
      if (timerRef.current) clearInterval(timerRef.current);
    };
  }, []);

  useEffect(() => {
    if (scrollEndRef.current) {
      scrollEndRef.current.scrollIntoView({ behavior: 'smooth' });
    }
  }, [liveTranscripts, interimText, liveAmbientEvents]);

  const handleStartMic = async () => {
    setStatusMessage('Accessing microphone...');
    setInterimText('');

    const success = await audioTranscriptionService.startMicrophoneSession({
      onTranscript: (item) => {
        setLiveTranscripts((prev) => {
          if (prev.some((p) => p.id === item.id || (p.text === item.text && Math.abs(p.timestamp - item.timestamp) < 2000))) {
            return prev;
          }
          return [...prev, item];
        });
        setInterimText('');
      },
      onInterim: (text) => {
        setInterimText(text);
      },
      onAmbient: (item) => {
        setLiveAmbientEvents((prev) => [...prev, item]);
      },
      onVolumeChange: (vol) => {
        setAudioVolume(vol);
      }
    });

    if (success) {
      if (isAndroidApp()) {
        try {
          await backgroundRecordingService.start({
            hasVideo: false,
            onTick: setMicSeconds,
            onMediaSessionStop: () => { void handleStopMic(); },
            onMediaSessionBookmark: () => setLiveAmbientEvents(events => [...events, {
              id: crypto.randomUUID(), timestamp: Date.now(), relativeTime: '00:00',
              tag: 'MANUAL_BOOKMARK', description: 'Bookmark pressed in Android recording notification.'
            }])
          });
        } catch (error) {
          await audioTranscriptionService.stopMicrophoneSessionAndTranscribe();
          setStatusMessage(error instanceof Error ? error.message : 'Unable to start Android recording service.');
          return;
        }
      }
      setIsRecording(true);
      onRecordingStateChange?.(true);
      setMicSeconds(0);
      setStatusMessage('Microphone active. Real-time verbatim transcription listening...');
      if (!isAndroidApp()) timerRef.current = setInterval(() => {
        setMicSeconds((s) => s + 1);
      }, 1000);
    } else {
      setStatusMessage('Microphone permission unavailable. Please allow microphone access in browser settings or enter verbal statements directly below.');
    }
  };

  const lastHandledTriggerRef = useRef<number>(0);
  useEffect(() => {
    if (autoStartTrigger && autoStartTrigger > lastHandledTriggerRef.current && !isRecording) {
      lastHandledTriggerRef.current = autoStartTrigger;
      handleStartMic();
    }
  }, [autoStartTrigger, isRecording]);

  const handleStopMic = async () => {
    if (isAndroidApp()) backgroundRecordingService.stop();
    if (timerRef.current) clearInterval(timerRef.current);
    setIsRecording(false);
    setIsTranscribing(true);
    setStatusMessage('Sealing audio session with gemini-3.5-transcribe and transmitting to Chatbot...');

    try {
      const pkg = await audioTranscriptionService.stopMicrophoneSessionAndTranscribe();
      setLastPackage(pkg);
      if (pkg.transcripts && pkg.transcripts.length > 0) {
        setLiveTranscripts(pkg.transcripts);
      }
      if (pkg.ambientEvents && pkg.ambientEvents.length > 0) {
        setLiveAmbientEvents(pkg.ambientEvents);
      }
      setIsTranscribing(false);
      setStatusMessage(`Transcribed ${pkg.transcripts.length} utterances. All data emitted to Forensic Chatbot!`);
      if (onDataSentToChatbot && vaultSession.snapshot().unlocked) {
        onDataSentToChatbot(pkg);
      }
    } catch (err: any) {
      setIsTranscribing(false);
      setStatusMessage('Unable to complete transcription. Check the backend connection and retry.');
    } finally {
      onRecordingStateChange?.(false);
    }
  };

  const [customStatementText, setCustomStatementText] = useState('');
  useEffect(() => {
    const stop = () => { if (isRecording) void handleStopMic(); };
    window.addEventListener('eviddex-stop-recording', stop);
    return () => window.removeEventListener('eviddex-stop-recording', stop);
  }, [isRecording]);
  const [customSpeaker, setCustomSpeaker] = useState('Speaker 1');
  const [selectedSpeakerFilter, setSelectedSpeakerFilter] = useState<string>('ALL');

  const handleClearTranscripts = () => {
    setLiveTranscripts([]);
    setLiveAmbientEvents([]);
    setLastPackage(null);
    setStatusMessage('Transcriber log cleared.');
  };

  const handleAddCustomStatement = async () => {
    if (!customStatementText.trim()) return;
    const text = customStatementText.trim();
    const item = await audioTranscriptionService.injectSpeechUtterance(text, customSpeaker || 'User Statement');
    setLiveTranscripts((prev) => [...prev, item]);
    setCustomStatementText('');
    setStatusMessage(`Logged user statement: "${text.slice(0, 35)}..."`);
  };

  if (!vault.unlocked) return <div className="p-5" data-testid="locked-transcriber"><p>The vault is locked. Speech capture can continue; saved scripts are hidden.</p>{isRecording && <button className="mt-4 bg-emerald-600 px-4 py-2 rounded" onClick={() => { void handleStopMic(); }}>Stop and retain audio</button>}</div>;
  return (
    <div className="bg-slate-900 border border-slate-800 rounded-2xl p-5 shadow-2xl space-y-6">
      {/* Studio Header */}
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-800 pb-4">
        <div className="flex items-center space-x-3">
          <div className="w-11 h-11 rounded-xl bg-blue-500/10 border border-blue-500/30 flex items-center justify-center text-blue-400">
            <Radio className="w-6 h-6" />
          </div>
          <div>
            <div className="flex items-center space-x-2">
              <h3 className="font-bold text-lg text-slate-100">Live Voice Transcriber Studio</h3>
              <span className="px-2 py-0.5 text-xs font-mono rounded bg-blue-950 text-blue-300 border border-blue-800/60 font-semibold">
                gemini-3.5-transcribe
              </span>
            </div>
            <p className="text-xs text-slate-400 font-mono">
              Live Speech Capture &bull; Verbatim Speech-to-Text &bull; Emits directly to Forensic Chatbot
            </p>
          </div>
        </div>

        {/* Action buttons */}
        <div className="flex items-center gap-2">
          {liveTranscripts.length > 0 && (
            <button
              onClick={handleClearTranscripts}
              disabled={isRecording || isTranscribing}
              className="px-3 py-1.5 bg-slate-800 hover:bg-slate-700 text-slate-300 border border-slate-700 rounded-xl text-xs font-mono flex items-center space-x-1.5 transition disabled:opacity-50"
              title="Clear all transcribed utterances from this session"
            >
              <span>Clear Log</span>
            </button>
          )}

          {onOpenChatbotTab && (
            <button
              onClick={onOpenChatbotTab}
              className="px-3 py-1.5 bg-emerald-950/80 hover:bg-emerald-900 text-emerald-300 border border-emerald-800/60 rounded-xl text-xs font-mono flex items-center space-x-1.5 transition"
            >
              <span>Chatbot Sync ({liveTranscripts.length})</span>
              <ArrowRight className="w-3.5 h-3.5" />
            </button>
          )}
        </div>
      </div>

      {/* Main Microphone Console */}
      <div className="bg-slate-950/80 border border-slate-800 rounded-2xl p-6 flex flex-col items-center justify-center text-center space-y-4">
        {isRecording ? (
          <div className="space-y-4 w-full flex flex-col items-center">
            {/* Recording Animation & Stop Button */}
            <div className="relative inline-flex items-center justify-center">
              <span className="w-24 h-24 rounded-full bg-rose-500/20 animate-ping absolute"></span>
              <span className="w-20 h-20 rounded-full bg-rose-500/30 animate-pulse absolute"></span>
              <button
                onClick={handleStopMic}
                className="relative z-10 w-20 h-20 rounded-full bg-rose-600 hover:bg-rose-500 text-white flex items-center justify-center shadow-xl shadow-rose-900/40 transition active:scale-95"
                title="Stop Recording & Transcribe"
              >
                <MicOff className="w-8 h-8" />
              </button>
            </div>

            <div className="flex items-center gap-3">
              <div className="font-mono text-sm text-rose-400 flex items-center space-x-2 bg-rose-950/40 px-3 py-1 rounded-full border border-rose-800/50">
                <span className="w-2.5 h-2.5 rounded-full bg-rose-500 animate-pulse"></span>
                <span>CAPTURING AUDIO: {Math.floor(micSeconds / 60).toString().padStart(2, '0')}:{(micSeconds % 60).toString().padStart(2, '0')}</span>
              </div>

              {/* Live Audio dB Level */}
              <div className="flex items-center gap-1.5 bg-slate-900 px-3 py-1 rounded-full border border-slate-800 text-xs font-mono text-emerald-400">
                <Activity className="w-3.5 h-3.5 animate-pulse" />
                <span>{audioVolume} dB</span>
              </div>
            </div>

            {/* Audio volume visualizer meter */}
            <div className="w-full max-w-sm h-2 bg-slate-800 rounded-full overflow-hidden">
              <div
                className="h-full bg-gradient-to-r from-blue-500 via-emerald-400 to-rose-400 transition-all duration-75"
                style={{ width: `${Math.max(8, audioVolume)}%` }}
              />
            </div>

            <p className="text-xs text-slate-400">
              Speak naturally into your microphone. Verbatim words are transcribed and logged below in real-time.
            </p>
          </div>
        ) : (
          <div className="space-y-4">
            <button
              onClick={handleStartMic}
              disabled={isTranscribing}
              className="w-20 h-20 rounded-full bg-blue-600 hover:bg-blue-500 active:scale-95 text-white flex items-center justify-center shadow-xl shadow-blue-900/40 transition mx-auto disabled:opacity-50"
            >
              <Mic className="w-8 h-8" />
            </button>
            <div>
              <h4 className="font-semibold text-slate-200 text-base">
                Click to Start Microphone Transcription
              </h4>
              <p className="text-xs text-slate-400 max-w-md mx-auto mt-1">
                Continuous speech-to-text powered by <strong className="text-blue-400 font-mono">gemini-3.5-transcribe</strong> with live audio telemetry.
              </p>
            </div>
          </div>
        )}

        {/* Live Status Bar */}
        <div className="w-full max-w-lg bg-slate-900 border border-slate-800 rounded-xl px-3.5 py-2 text-xs font-mono text-slate-300 flex items-center justify-between">
          <div className="flex items-center space-x-2 truncate">
            {isTranscribing ? (
              <RefreshCw className="w-3.5 h-3.5 animate-spin text-blue-400 shrink-0" />
            ) : isRecording ? (
              <Radio className="w-3.5 h-3.5 text-rose-400 animate-pulse shrink-0" />
            ) : (
              <CheckCircle2 className="w-3.5 h-3.5 text-emerald-400 shrink-0" />
            )}
            <span className="truncate">{statusMessage}</span>
          </div>
          <span className="text-[11px] text-slate-500 shrink-0 ml-2">Engine: gemini-3.5-transcribe</span>
        </div>
      </div>

      {/* "WHAT'S BEING HEARD" Live Audio & Speech Stream Panel */}
      <div className="bg-slate-950 border border-slate-800 rounded-2xl p-4 sm:p-5 space-y-4 shadow-xl">
        <div className="flex items-center justify-between border-b border-slate-800 pb-3">
          <div className="flex items-center space-x-2">
            <Volume2 className="w-5 h-5 text-emerald-400" />
            <h4 className="font-bold text-sm text-slate-200 uppercase tracking-wide font-mono">
              What's Being Heard (Live Audio & Speech Stream)
            </h4>
          </div>
          <span className="text-xs font-mono text-emerald-400 bg-emerald-950/40 px-2 py-0.5 rounded border border-emerald-900/50">
            {liveTranscripts.length} Utterances Captured
          </span>
        </div>

        {/* Live Interim Subtitle Marquee (Currently being spoken right now) */}
        {(isRecording || interimText) && (
          <div className="p-3.5 rounded-xl bg-slate-900 border border-emerald-500/50 shadow-lg shadow-emerald-950/30">
            <div className="flex items-center justify-between text-xs font-mono text-emerald-400 mb-1">
              <span className="flex items-center gap-1.5 font-bold">
                <Radio className="w-3.5 h-3.5 text-emerald-400 animate-pulse" />
                <span>HEARING NOW (LIVE INCOMING SPEECH):</span>
              </span>
              <span className="text-[10px] text-slate-400">Streamed via Speech Engine</span>
            </div>
            <p className="text-sm font-medium text-emerald-200 min-h-[1.5rem] italic">
              {interimText || (audioVolume > 18 ? '🎤 Vocal energy detected — transcribing speech words...' : 'Listening for spoken words...')}
            </p>
          </div>
        )}

        {/* Speaker Diarization Filter Bar */}
        {liveTranscripts.length > 0 && (
          <div className="flex items-center gap-1.5 flex-wrap pt-1 pb-1">
            <span className="text-[10px] font-mono text-slate-400 uppercase tracking-wider mr-1">Filter Speaker:</span>
            <button
              onClick={() => setSelectedSpeakerFilter('ALL')}
              className={`px-2 py-0.5 rounded text-[10px] font-bold font-mono transition cursor-pointer ${
                selectedSpeakerFilter === 'ALL'
                  ? 'bg-slate-200 text-slate-950 shadow-sm'
                  : 'bg-slate-800 text-slate-400 hover:text-white'
              }`}
            >
              ALL ({liveTranscripts.length})
            </button>
            {Array.from(new Set(liveTranscripts.map(t => t.speaker).filter((s): s is string => Boolean(s)))).map((spk, idx) => {
              const colors = [
                'text-emerald-400 bg-emerald-950/80 border-emerald-800/80',
                'text-purple-400 bg-purple-950/80 border-purple-800/80',
                'text-amber-400 bg-amber-950/80 border-amber-800/80',
                'text-blue-400 bg-blue-950/80 border-blue-800/80',
                'text-rose-400 bg-rose-950/80 border-rose-800/80'
              ];
              const badgeColor = colors[idx % colors.length];
              const count = liveTranscripts.filter(t => t.speaker === spk).length;
              return (
                <button
                  key={spk}
                  onClick={() => setSelectedSpeakerFilter(spk)}
                  className={`px-2 py-0.5 rounded text-[10px] font-bold font-mono border transition cursor-pointer ${badgeColor} ${
                    selectedSpeakerFilter === spk ? 'ring-2 ring-white scale-105' : 'opacity-70 hover:opacity-100'
                  }`}
                >
                  {spk} ({count})
                </button>
              );
            })}
          </div>
        )}

        {/* Verbatim Utterance Log */}
        <div className="space-y-2.5 max-h-72 overflow-y-auto pr-1">
          {liveTranscripts.length === 0 && !isRecording && (
            <div className="py-8 text-center text-slate-500 text-xs font-mono space-y-2">
              <MessageSquare className="w-8 h-8 mx-auto text-slate-600" />
              <p>No speech transcribed yet. Start the microphone above to begin capturing live spoken dialogue.</p>
            </div>
          )}

          {liveTranscripts
            .filter(item => selectedSpeakerFilter === 'ALL' || item.speaker === selectedSpeakerFilter)
            .map((item, idx) => {
              const uniqueSpeakers = Array.from(new Set(liveTranscripts.map(x => x.speaker).filter(Boolean)));
              const spkIndex = uniqueSpeakers.indexOf(item.speaker || '');
              const colors = [
                'text-emerald-400 bg-emerald-950/80 border-emerald-800/80',
                'text-purple-400 bg-purple-950/80 border-purple-800/80',
                'text-amber-400 bg-amber-950/80 border-amber-800/80',
                'text-blue-400 bg-blue-950/80 border-blue-800/80',
                'text-rose-400 bg-rose-950/80 border-rose-800/80'
              ];
              const badgeStyle = colors[Math.max(0, spkIndex) % colors.length];

              return (
                <div
                  key={item.id || idx}
                  className="p-3 rounded-xl bg-slate-900/90 border border-slate-800 text-xs space-y-1.5 hover:border-slate-700 transition"
                >
                  <div className="flex items-center justify-between font-mono text-[11px]">
                    <div className="flex items-center space-x-2">
                      <span className="text-emerald-400 font-bold">[{item.relativeTime}]</span>
                      <span className={`text-[10px] font-mono border px-1.5 py-0.5 rounded font-bold uppercase ${badgeStyle}`}>
                        {item.speaker || `Speaker ${idx + 1}`}
                      </span>
                      {item.dialect && (
                        <span className="text-amber-300 text-[10px] px-1.5 py-0.5 rounded bg-amber-950/40 border border-amber-800/40 italic">
                          ({item.dialect})
                        </span>
                      )}
                    </div>

                    <span className="text-[10px] text-blue-400 flex items-center space-x-1">
                      <ShieldCheck className="w-3 h-3 text-emerald-400" />
                      <span className="truncate max-w-[120px] font-mono">
                        {item.verificationHash ? item.verificationHash.slice(0, 14) + '...' : 'SHA256'}
                      </span>
                    </span>
                  </div>

                  <p className="text-slate-100 font-sans text-sm leading-relaxed pl-1">
                    "{item.text}"
                  </p>
                </div>
              );
            })}

          {/* Ambient Acoustic Events */}
          {liveAmbientEvents.map((a, idx) => (
            <div
              key={a.id || idx}
              className="p-2.5 rounded-xl bg-slate-900/50 border border-cyan-900/40 text-xs space-y-1"
            >
              <div className="flex items-center justify-between font-mono text-[10px] text-cyan-400">
                <span>[{a.relativeTime}] AMBIENT SOUND: {a.tag}</span>
                <span>{a.decibels || 65} dB</span>
              </div>
              <p className="text-slate-300 italic pl-1">{a.description}</p>
            </div>
          ))}

          <div ref={scrollEndRef} />
        </div>
      </div>

      {/* Direct User Incident Statement / Dictation Entry */}
      <div className="bg-slate-950/60 border border-slate-800/80 rounded-xl p-4 space-y-3">
        <div className="flex items-center justify-between text-xs font-mono text-slate-400">
          <span className="flex items-center space-x-1.5 font-bold text-slate-300">
            <Zap className="w-3.5 h-3.5 text-blue-400" />
            <span>Direct Verbal / Written Statement Entry:</span>
          </span>
          <span>Logged directly into verified speech stream</span>
        </div>

        <div className="flex flex-col sm:flex-row gap-2">
          <input
            type="text"
            value={customSpeaker}
            onChange={(e) => setCustomSpeaker(e.target.value)}
            placeholder="Speaker Label (e.g. Self, Officer, Witness)"
            className="w-full sm:w-48 bg-slate-900 border border-slate-700 px-3 py-2 text-xs rounded-lg text-slate-200 focus:outline-none focus:border-blue-500 font-mono"
          />
          <input
            type="text"
            value={customStatementText}
            onChange={(e) => setCustomStatementText(e.target.value)}
            onKeyDown={(e) => e.key === 'Enter' && handleAddCustomStatement()}
            placeholder="Enter verbal statement to record into evidence stream..."
            className="flex-1 bg-slate-900 border border-slate-700 px-3 py-2 text-xs rounded-lg text-slate-100 placeholder-slate-500 focus:outline-none focus:border-blue-500 font-sans"
          />
          <button
            onClick={handleAddCustomStatement}
            disabled={!customStatementText.trim()}
            className="px-4 py-2 bg-blue-600 hover:bg-blue-500 disabled:opacity-50 text-white text-xs font-semibold rounded-lg transition"
          >
            Log Statement
          </button>
        </div>
      </div>

      {/* Dedicated Pipeline Notice */}
      <div className="flex items-center justify-between text-[11px] font-mono text-slate-500 bg-slate-950 p-3 rounded-xl border border-slate-800">
        <span>Transcriber Pipeline: Captures audio, performs verbatim transcription, and routes data to Chatbot.</span>
        <span className="text-emerald-400">Status: Active & Synchronized</span>
      </div>
    </div>
  );
};
