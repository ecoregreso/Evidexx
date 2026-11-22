import React, { useState, useEffect, useRef } from 'react';
import { PhoneCall, PhoneForwarded, PhoneIncoming, PhoneOff, Bookmark, ShieldCheck, Scale } from 'lucide-react';
import { EvidenceRecord, EvidenceChunk, IncidentBookmark, TranscriptEntry, PermissionSyncStatus } from '../types/evidence';
import { DurableRecorder } from '../services/durableRecorder';
import { vaultSession } from '../services/vaultSession';
import { audioTranscriptionService } from '../services/speechTranscription';
interface CallRecorderViewProps {
 onCallSealed:(record:EvidenceRecord)=>void;permissionStatus:PermissionSyncStatus;
 onOpenPermissionsSync:()=>void;onCaptureStateChange:(active:boolean)=>void;
}
export const CallRecorderView:React.FC<CallRecorderViewProps>=({onCallSealed,permissionStatus,onOpenPermissionsSync,onCaptureStateChange})=>{
 const [callState,setCallState]=useState<'idle'|'ringing'|'connected'|'sealing'>('idle');
 const [callerNumber,setCallerNumber]=useState('');const [callerName,setCallerName]=useState('Recorded Contact');
 const [callDirection,setCallDirection]=useState<'incoming'|'outgoing'>('incoming');const [elapsedSeconds,setElapsedSeconds]=useState(0);
 const [chunks,setChunks]=useState<EvidenceChunk[]>([]);const [bookmarks,setBookmarks]=useState<IncidentBookmark[]>([]);
 const [transcripts,setTranscripts]=useState<TranscriptEntry[]>([]);const [isAudioDisclosurePlayed,setIsAudioDisclosurePlayed]=useState(false);
 const [customNote,setCustomNote]=useState('');const [showNoteInput,setShowNoteInput]=useState(false);const [error,setError]=useState('');
 const controllerRef=useRef<DurableRecorder|null>(null);const streamRef=useRef<MediaStream|null>(null);
 const timerRef=useRef<ReturnType<typeof setInterval>|null>(null);const canvasRef=useRef<HTMLCanvasElement>(null);
 const audioContextRef=useRef<AudioContext|null>(null);const analyserRef=useRef<AnalyserNode|null>(null);const animFrameRef=useRef<number|null>(null);
 const generation=useRef(0);const busy=useRef(false);const callback=useRef(onCaptureStateChange);callback.current=onCaptureStateChange;
 const stopStreams=()=>{streamRef.current?.getTracks().forEach(t=>t.stop());streamRef.current=null;void audioContextRef.current?.close().catch(()=>{});audioContextRef.current=null;};
 useEffect(()=>{generation.current++;return()=>{generation.current++;if(timerRef.current)clearInterval(timerRef.current);if(animFrameRef.current)cancelAnimationFrame(animFrameRef.current);
   if(controllerRef.current)void controllerRef.current.stop().catch(()=>{}).finally(stopStreams);else stopStreams();};},[]);
 const playDisclosureChime=()=>{try{const context=new AudioContext();const osc=context.createOscillator();osc.connect(context.destination);osc.frequency.value=880;osc.start();osc.stop(context.currentTime+0.3);osc.onended=()=>{void context.close();};setIsAudioDisclosurePlayed(true);}catch{setIsAudioDisclosurePlayed(false);}};
  const setupAudioVisualizer = (stream: MediaStream) => {
    try {
      const AudioContextClass = window.AudioContext || (window as any).webkitAudioContext;
      const audioCtx = new AudioContextClass();
      audioContextRef.current = audioCtx;
      const source = audioCtx.createMediaStreamSource(stream);
      const analyser = audioCtx.createAnalyser();
      analyser.fftSize = 64;
      source.connect(analyser);
      analyserRef.current = analyser;

      const draw = () => {
        if (!canvasRef.current || !analyserRef.current) return;
        const canvas = canvasRef.current;
        const ctx = canvas.getContext('2d');
        if (!ctx) return;

        const bufferLength = analyserRef.current.frequencyBinCount;
        const dataArray = new Uint8Array(bufferLength);
        analyserRef.current.getByteFrequencyData(dataArray);

        ctx.clearRect(0, 0, canvas.width, canvas.height);
        const barWidth = (canvas.width / bufferLength) * 1.5;
        let x = 0;

        for (let i = 0; i < bufferLength; i++) {
          const barHeight = (dataArray[i] / 255) * canvas.height;
          ctx.fillStyle = '#10b981';
          ctx.fillRect(x, canvas.height - barHeight, barWidth - 1, barHeight);
          x += barWidth;
        }

        animFrameRef.current = requestAnimationFrame(draw);
      };
      draw();
    } catch (e) {
      console.warn('Call visualizer error:', e);
    }
  };

 const handleStartCall=async(direction:'incoming'|'outgoing')=>{
   if(busy.current)return;busy.current=true;const epoch=generation.current;setError('');let stream:MediaStream|undefined;
   try{
     const lease=vaultSession.lease();callback.current(true);setCallDirection(direction);
     stream=await navigator.mediaDevices.getUserMedia({audio:true});vaultSession.require(lease);
     if(epoch!==generation.current)throw Error('View changed before microphone permission completed.');
     streamRef.current=stream;setupAudioVisualizer(stream);
     if(permissionStatus.autoAudioDisclosure)playDisclosureChime();
     const capture=new DurableRecorder({mediaType:'call',title:`Phone notes: ${callerName} (${callerNumber})`,callerNumber,callerName,callDirection:direction,consentAcknowledged:false,
       locationDescription:'Browser microphone capture. Contact labels are user-entered; remote-party consent is not inferred.'},r=>{
         if(epoch!==generation.current)return;setChunks(r.chunks);setBookmarks(r.bookmarks);setTranscripts(r.transcripts);
       },undefined,undefined,()=>audioTranscriptionService.stopListening());
     controllerRef.current=capture;
     await capture.start(stream,MediaRecorder.isTypeSupported('audio/webm;codecs=opus')?'audio/webm;codecs=opus':'audio/webm');
     void capture.settled().then(record=>{if(epoch===generation.current){vaultSession.require(lease);onCallSealed(record);}})
       .catch(e=>{if(epoch===generation.current&&vaultSession.snapshot()==='master')setError('Capture remains pending: '+String(e));})
       .finally(()=>{if(timerRef.current)clearInterval(timerRef.current);if(animFrameRef.current)cancelAnimationFrame(animFrameRef.current);
         busy.current=false;controllerRef.current=null;callback.current(false);if(epoch===generation.current)setCallState('idle');});
     capture.bookmark({id:crypto.randomUUID(),timestamp:0,label:direction.toUpperCase()+' MICROPHONE CAPTURE',note:'User-labeled contact: '+callerName+' '+callerNumber,tag:'CAPTURE_START'});
     audioTranscriptionService.startListening(entry=>{try{capture.transcript({...entry,speaker:'Unknown speaker'});}catch{}});
     setElapsedSeconds(0);setCallState('connected');timerRef.current=setInterval(()=>{if(epoch===generation.current)setElapsedSeconds(capture.elapsed());},250);
   }catch(e){stream?.getTracks().forEach(t=>t.stop());stopStreams();controllerRef.current=null;busy.current=false;callback.current(false);if(epoch===generation.current){setError(String(e));setCallState('idle');}}
 };
 const handleAddQuickBookmark=(tag:string,label:string)=>{
   const capture=controllerRef.current;if(!capture)return;
   capture.bookmark({id:crypto.randomUUID(),timestamp:capture.elapsed(),label,note:customNote.trim(),tag});setCustomNote('');setShowNoteInput(false);
 };
 const handleStopAndSealCall=async()=>{
   const capture=controllerRef.current;if(!capture||callState==='sealing')return;const epoch=generation.current;setCallState('sealing');
   try{await capture.stop();}
   catch(e){if(epoch===generation.current)setError('Capture retained as pending: '+String(e));}
   finally{if(timerRef.current)clearInterval(timerRef.current);if(animFrameRef.current)cancelAnimationFrame(animFrameRef.current);
     stopStreams();controllerRef.current=null;busy.current=false;callback.current(false);if(epoch===generation.current)setCallState('idle');}
 };
  return (
    <div className="max-w-4xl mx-auto p-4 space-y-4">
      {error&&<p role="alert" className="text-rose-300 text-xs">{error}</p>}
      <div className="bg-neutral-900 border border-neutral-800 rounded-3xl p-5 shadow-xl flex flex-col sm:flex-row justify-between items-start sm:items-center gap-4">
        <div>
          <div className="flex items-center space-x-2">
            <h2 className="text-xl font-bold font-mono tracking-wide text-white flex items-center space-x-2">
              <PhoneCall className="w-5 h-5 text-emerald-400" />
              <span>OFFICIAL CALL RECORDER</span>
            </h2>
            <span className="text-[10px] font-mono px-2 py-0.5 rounded-full bg-emerald-500/10 text-emerald-400 border border-emerald-500/20 font-bold">
              LOCAL HASH SEAL
            </span>
          </div>
          <p className="text-xs text-neutral-400 mt-0.5">
            Microphone recording with durable local storage; not native telephone-line capture
          </p>
        </div>

        <button
          onClick={onOpenPermissionsSync}
          className="px-3.5 py-2 bg-neutral-950 hover:bg-neutral-800 border border-neutral-800 hover:border-emerald-500/40 text-neutral-200 rounded-2xl text-xs font-mono flex items-center space-x-2 transition"
        >
          <span
            className={`w-2 h-2 rounded-full ${
              permissionStatus.microphone
                ? 'bg-emerald-400'
                : 'bg-amber-400 animate-ping'
            }`}
          />
          <span>BROWSER PERMISSIONS</span>
        </button>
      </div>

      <div className="bg-neutral-900 border border-neutral-800 rounded-3xl p-6 shadow-2xl relative overflow-hidden">
        {callState === 'idle' ? (
          <div className="space-y-6">
            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
              <div>
                <label className="block text-xs font-mono text-neutral-400 mb-1.5">Caller / Target Contact Name</label>
                <input
                  type="text"
                  value={callerName}
                  onChange={(e) => setCallerName(e.target.value)}
                  placeholder="e.g. Detective Smith / Landlord / Insurance"
                  className="w-full bg-neutral-950 border border-neutral-800 rounded-2xl px-4 py-3 text-sm text-white font-sans focus:outline-none focus:border-emerald-500"
                />
              </div>

              <div>
                <label className="block text-xs font-mono text-neutral-400 mb-1.5">Phone Number / Caller ID</label>
                <input
                  type="text"
                  value={callerNumber}
                  onChange={(e) => setCallerNumber(e.target.value)}
                  placeholder="+1 (555) 000-0000"
                  className="w-full bg-neutral-950 border border-neutral-800 rounded-2xl px-4 py-3 text-sm font-mono text-white focus:outline-none focus:border-emerald-500"
                />
              </div>
            </div>

            <div className="p-3.5 rounded-2xl bg-neutral-950 border border-neutral-800/80 flex items-center justify-between text-xs font-mono">
              <div className="flex items-center space-x-2">
                <Scale className="w-4 h-4 text-amber-400" />
                <span className="text-neutral-300">
                  Consent preference: <span className="text-amber-400 font-bold uppercase">{permissionStatus.consentJurisdiction} consent</span>
                </span>
              </div>
              <span className="text-[11px] text-neutral-500">
                {permissionStatus.autoAudioDisclosure ? 'Local tone: Enabled' : 'Local tone: Off'}
              </span>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 pt-2">
              <button
                onClick={() => handleStartCall('incoming')}
                className="py-4 px-6 rounded-2xl bg-emerald-600 hover:bg-emerald-500 text-white font-mono font-bold text-xs flex items-center justify-center space-x-2 shadow-lg shadow-emerald-950 transition active:scale-95"
              >
                <PhoneIncoming className="w-4 h-4" />
                <span>RECORD INCOMING CALL</span>
              </button>

              <button
                onClick={() => handleStartCall('outgoing')}
                className="py-4 px-6 rounded-2xl bg-teal-600 hover:bg-teal-500 text-white font-mono font-bold text-xs flex items-center justify-center space-x-2 shadow-lg shadow-teal-950 transition active:scale-95"
              >
                <PhoneForwarded className="w-4 h-4" />
                <span>RECORD OUTGOING CALL</span>
              </button>
            </div>
          </div>
        ) : (
          <div className="space-y-6">
            <div className="flex flex-col sm:flex-row justify-between items-start sm:items-center border-b border-neutral-800 pb-4 gap-3">
              <div className="flex items-center space-x-3">
                <div className="w-12 h-12 rounded-2xl bg-emerald-500/10 border border-emerald-500/30 flex items-center justify-center text-emerald-400">
                  <PhoneCall className="w-6 h-6 animate-pulse" />
                </div>
                <div>
                  <div className="flex items-center space-x-2">
                    <span className="text-base font-bold text-white font-sans">{callerName}</span>
                    <span className="text-[10px] font-mono px-2 py-0.5 rounded bg-emerald-500/20 text-emerald-400 uppercase font-bold">
                      {callDirection} CALL ACTIVE
                    </span>
                  </div>
                  <div className="text-xs font-mono text-neutral-400">{callerNumber}</div>
                </div>
              </div>

              <div className="flex items-center space-x-3">
                <div className="bg-neutral-950 border border-neutral-800 rounded-2xl px-4 py-2 font-mono text-xs text-white flex items-center space-x-2">
                  <span className="w-2.5 h-2.5 rounded-full bg-rose-500 animate-ping" />
                  <span className="text-sm font-bold">
                    {String(Math.floor(elapsedSeconds / 60)).padStart(2, '0')}:
                    {String(elapsedSeconds % 60).padStart(2, '0')}
                  </span>
                </div>
                <div className="text-[11px] font-mono text-emerald-400">
                  {chunks.length} HASHED CHUNKS
                </div>
              </div>
            </div>

            <div className="bg-black/50 border border-neutral-800 rounded-2xl p-4 flex flex-col items-center justify-center space-y-2">
              <canvas ref={canvasRef} width={400} height={40} className="w-full max-w-md h-10 rounded-lg" />
              <div className="text-[10px] font-mono text-neutral-500 flex items-center space-x-2">
                <ShieldCheck className="w-3.5 h-3.5 text-emerald-400" />
                <span>DURABLE ENCRYPTED MICROPHONE CHUNKS</span>
              </div>
            </div>

            <div className="space-y-2">
              <div className="text-xs font-mono text-neutral-400 font-bold flex items-center justify-between">
                <span>IN-CALL EVIDENCE ANCHOR TAGS:</span>
                <button
                  onClick={() => setShowNoteInput(!showNoteInput)}
                  className="text-amber-400 hover:underline text-[11px]"
                >
                  {showNoteInput ? 'Cancel Note' : '+ Custom Note'}
                </button>
              </div>

              <div className="flex flex-wrap gap-2">
                {[
                  { tag: 'THREAT', label: 'Threat or Coercion' },
                  { tag: 'ADMISSION', label: 'Admission of Fact' },
                  { tag: 'CONSENT', label: 'Consent Acknowledged' },
                  { tag: 'TERMS', label: 'Terms / Demands Stated' },
                  { tag: 'IDENTITY', label: 'Identity Confirmed' }
                ].map((item) => (
                  <button
                    key={item.tag}
                    onClick={() => handleAddQuickBookmark(item.tag, item.label)}
                    className="px-3 py-1.5 rounded-xl bg-neutral-950 hover:bg-neutral-800 border border-neutral-800 text-xs font-mono text-neutral-300 hover:text-white transition flex items-center space-x-1"
                  >
                    <Bookmark className="w-3 h-3 text-amber-400" />
                    <span>{item.label}</span>
                  </button>
                ))}
              </div>

              {showNoteInput && (
                <div className="flex gap-2 pt-2">
                  <input
                    type="text"
                    value={customNote}
                    onChange={(e) => setCustomNote(e.target.value)}
                    placeholder="Enter observation notes for this timestamp..."
                    className="flex-1 bg-neutral-950 border border-neutral-800 rounded-xl px-3 py-1.5 text-xs text-white"
                  />
                  <button
                    onClick={() => handleAddQuickBookmark('CUSTOM', 'Custom Observation')}
                    className="px-4 py-1.5 bg-amber-500 hover:bg-amber-400 text-black font-bold font-mono text-xs rounded-xl"
                  >
                    Save Flag
                  </button>
                </div>
              )}
            </div>

            {transcripts.length > 0 && (
              <div className="bg-neutral-950 border border-neutral-800 rounded-2xl p-4 space-y-2 max-h-48 overflow-y-auto">
                <div className="text-xs font-mono text-teal-400 font-bold mb-2">LIVE CALL TRANSCRIPT:</div>
                {transcripts.map((t) => (
                  <div key={t.id} className="text-xs font-mono flex items-start space-x-2">
                    <span className={`font-bold ${t.speaker === 'Civilian' ? 'text-emerald-400' : 'text-teal-400'}`}>
                      {t.speaker}:
                    </span>
                    <span className="text-neutral-200">"{t.text}"</span>
                  </div>
                ))}
              </div>
            )}

            <div className="pt-2">
              <button
                onClick={handleStopAndSealCall}
                disabled={callState === 'sealing'}
                className="w-full py-4 rounded-2xl bg-rose-600 hover:bg-rose-500 text-white font-mono font-bold text-sm flex items-center justify-center space-x-2 shadow-xl shadow-rose-950 transition active:scale-95 disabled:opacity-50"
              >
                <PhoneOff className="w-5 h-5" />
                <span>{callState === 'sealing' ? 'SEALING CALL EVIDENCE...' : 'END CALL & SEAL EVIDENCE PACKAGE'}</span>
              </button>
            </div>
          </div>
        )}
      </div>

      <div className="bg-neutral-900/60 border border-neutral-800 rounded-3xl p-5 text-xs font-mono text-neutral-400 space-y-2">
        <div className="text-white font-bold uppercase flex items-center space-x-2">
          <ShieldCheck className="w-4 h-4 text-emerald-400" />
          <span>Telephony Evidence Protocol Specifications</span>
        </div>
        <p className="text-[11px] leading-relaxed">
          Microphone recordings bind stored audio segments, user-entered contact labels, transcript logs, and bookmarks to a local SHA-256 seal. This does not capture a telephone line or establish consent, legal compliance, independent custody, or court admissibility.
        </p>
      </div>
    </div>
  );
};
