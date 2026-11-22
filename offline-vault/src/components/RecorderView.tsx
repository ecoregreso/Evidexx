import React, { useState, useEffect, useRef } from 'react';
import { Video, Mic, StopCircle, Bookmark, MapPin, Gauge, Activity, AlertCircle, RefreshCw } from 'lucide-react';
import { EvidenceRecord, EvidenceChunk, IncidentBookmark, TelemetryData, TranscriptEntry } from '../types/evidence';
import { DurableRecorder } from '../services/durableRecorder';
import { vaultSession } from '../services/vaultSession';
import { audioTranscriptionService } from '../services/speechTranscription';

interface RecorderViewProps {
  onIncidentSealed: (record: EvidenceRecord) => void;
  subView?: 'video' | 'transcriber';
  onCaptureStateChange: (active:boolean)=>void;
}
export const RecorderView: React.FC<RecorderViewProps> = ({onIncidentSealed,subView='video',onCaptureStateChange}) => {
  const [mediaType,setMediaType]=useState<'video'|'audio'>(subView==='transcriber'?'audio':'video');
  const [isRecording,setIsRecording]=useState(false);
  const [elapsedSeconds,setElapsedSeconds]=useState(0);
  const [title,setTitle]=useState('');
  const [chunks,setChunks]=useState<EvidenceChunk[]>([]);
  const [bookmarks,setBookmarks]=useState<IncidentBookmark[]>([]);
  const [transcripts,setTranscripts]=useState<TranscriptEntry[]>([]);
  const [telemetry,setTelemetry]=useState<TelemetryData[]>([]);
  const [currentTelemetry,setCurrentTelemetry]=useState<TelemetryData|null>(null);
  const [isSealing,setIsSealing]=useState(false);
  const [cameraError,setCameraError]=useState<string|null>(null);
  const [bookmarkLabel,setBookmarkLabel]=useState('');
  const [bookmarkNote,setBookmarkNote]=useState('');
  const [showBookmarkForm,setShowBookmarkForm]=useState(false);
  const videoRef=useRef<HTMLVideoElement>(null);
  const canvasRef=useRef<HTMLCanvasElement>(null);
  const streamRef=useRef<MediaStream|null>(null);
  const controllerRef=useRef<DurableRecorder|null>(null);
  const timerRef=useRef<ReturnType<typeof setInterval>|null>(null);
  const generation=useRef(0);
  const busy=useRef(false);
  const callback=useRef(onCaptureStateChange);callback.current=onCaptureStateChange;
  const cleanupStream=()=>{streamRef.current?.getTracks().forEach(t=>t.stop());streamRef.current=null;};
  const startCameraPreview=async()=>{
    const epoch=generation.current;const lease=vaultSession.lease();cleanupStream();setCameraError(null);
    let stream:MediaStream|undefined;
    try{
      stream=await navigator.mediaDevices.getUserMedia({audio:true,video:mediaType==='video'?{facingMode:'environment',width:{ideal:1280},height:{ideal:720}}:false});
      vaultSession.require(lease);if(epoch!==generation.current){stream.getTracks().forEach(t=>t.stop());return;}
      streamRef.current=stream;if(videoRef.current)videoRef.current.srcObject=stream;
    }catch(e){stream?.getTracks().forEach(t=>t.stop());if(epoch===generation.current)setCameraError(e instanceof Error?e.message:String(e));}
  };
  useEffect(()=>{
    generation.current++;void startCameraPreview().catch(e=>setCameraError(String(e)));
    const watch=navigator.geolocation?.watchPosition(pos=>{
      const point:TelemetryData={timestamp:Date.now(),latitude:pos.coords.latitude,longitude:pos.coords.longitude,altitude:pos.coords.altitude,accuracy:pos.coords.accuracy,speed:pos.coords.speed,heading:pos.coords.heading};
      setCurrentTelemetry(point);if(controllerRef.current)try{controllerRef.current.telemetry(point);}catch{}
    },()=>{},{enableHighAccuracy:true,maximumAge:0});
    return()=>{generation.current++;if(watch!==undefined)navigator.geolocation.clearWatch(watch);if(timerRef.current)clearInterval(timerRef.current);
      const capture=controllerRef.current;if(capture)void capture.stop().catch(()=>{}).finally(cleanupStream);else cleanupStream();};
  },[mediaType]);
  const startRecording=async()=>{
    if(busy.current)return;busy.current=true;const epoch=generation.current;
    try{
      const lease=vaultSession.lease();callback.current(true);
      if(!streamRef.current?.getTracks().some(t=>t.readyState==='live'))await startCameraPreview();
      vaultSession.require(lease);if(epoch!==generation.current)throw Error('Capture view changed before permission completed.');
      if(!streamRef.current)throw Error('Camera or microphone is unavailable.');
      const preferred=mediaType==='video'?'video/webm;codecs=vp9,opus':'audio/webm;codecs=opus';
      const fallback=mediaType==='video'?'video/webm':'audio/webm';
      const mimeType=MediaRecorder.isTypeSupported(preferred)?preferred:fallback;
      const capture=new DurableRecorder({mediaType,title:title.trim()||'Incident recording',locationDescription:currentTelemetry?`${currentTelemetry.latitude}, ${currentTelemetry.longitude}`:undefined},r=>{
        if(epoch!==generation.current)return;setChunks(r.chunks);setBookmarks(r.bookmarks);setTranscripts(r.transcripts);setTelemetry(r.telemetry);
      },undefined,undefined,()=>audioTranscriptionService.stopListening());
      controllerRef.current=capture;await capture.start(streamRef.current,mimeType);
      void capture.settled().then(record=>{
        if(epoch!==generation.current)return;vaultSession.require(lease);onIncidentSealed(record);
      }).catch(e=>{if(epoch===generation.current&&vaultSession.snapshot()==='master')setCameraError('Capture remains pending: '+String(e));}).finally(()=>{
        if(timerRef.current)clearInterval(timerRef.current);busy.current=false;controllerRef.current=null;callback.current(false);
        if(epoch===generation.current){setIsRecording(false);setIsSealing(false);}
      });
      setElapsedSeconds(0);setIsRecording(true);
      audioTranscriptionService.startListening(entry=>{try{capture.transcript(entry);}catch{}});
      timerRef.current=setInterval(()=>{if(epoch===generation.current)setElapsedSeconds(capture.elapsed());},250);
    }catch(e){cleanupStream();controllerRef.current=null;callback.current(false);setCameraError(e instanceof Error?e.message:String(e));busy.current=false;}
  };
  const stopAndSealRecording=async()=>{
    const capture=controllerRef.current;if(!capture||isSealing)return;setIsSealing(true);const epoch=generation.current;
    try{await capture.stop();}
    catch(e){if(epoch===generation.current)setCameraError(`Capture retained as pending: ${e instanceof Error?e.message:String(e)}`);}
    finally{if(timerRef.current)clearInterval(timerRef.current);controllerRef.current=null;cleanupStream();busy.current=false;callback.current(false);
      if(epoch===generation.current){setIsRecording(false);setIsSealing(false);}}
  };
  const handleAddBookmark=()=>{
    if(!bookmarkLabel.trim()||!controllerRef.current)return;
    controllerRef.current.bookmark({id:crypto.randomUUID(),timestamp:controllerRef.current.elapsed(),label:bookmarkLabel.trim(),note:bookmarkNote.trim(),tag:'FLAG'});
    setBookmarkLabel('');setBookmarkNote('');setShowBookmarkForm(false);
  };
  return (
    <div className="max-w-4xl mx-auto p-4 space-y-4">
      <div className="bg-neutral-900 border border-neutral-800 rounded-3xl p-5 shadow-xl">
        <div className="flex flex-col sm:flex-row justify-between items-start sm:items-center gap-4 mb-4">
          <div>
            <h2 className="text-xl font-bold font-mono tracking-wide text-white flex items-center space-x-2">
              <span>CAPTURE CONSOLE</span>
              {isRecording && (
                <span className="inline-flex items-center space-x-1.5 px-2.5 py-0.5 rounded-full text-xs bg-rose-500/20 border border-rose-500/30 text-rose-400">
                  <span className="w-2 h-2 rounded-full bg-rose-500 animate-ping"></span>
                  <span>LIVE RECORDING</span>
                </span>
              )}
            </h2>
            <p className="text-xs text-neutral-400">Real-time cryptographic hash chaining & continuous segment preservation</p>
          </div>

          {!isRecording && (
            <div className="flex bg-neutral-950 p-1 rounded-2xl border border-neutral-800">
              <button
                onClick={() => setMediaType('video')}
                className={`px-4 py-1.5 rounded-xl text-xs font-semibold font-mono flex items-center space-x-1.5 transition ${
                  mediaType === 'video' ? 'bg-neutral-800 text-white shadow' : 'text-neutral-400 hover:text-white'
                }`}
              >
                <Video className="w-3.5 h-3.5" />
                <span>VIDEO & AUDIO</span>
              </button>
              <button
                onClick={() => setMediaType('audio')}
                className={`px-4 py-1.5 rounded-xl text-xs font-semibold font-mono flex items-center space-x-1.5 transition ${
                  mediaType === 'audio' ? 'bg-neutral-800 text-white shadow' : 'text-neutral-400 hover:text-white'
                }`}
              >
                <Mic className="w-3.5 h-3.5" />
                <span>AUDIO ONLY</span>
              </button>
            </div>
          )}
        </div>

        <input
          type="text"
          placeholder="Incident Description or Title (e.g. Traffic Stop on 5th Ave)"
          value={title}
          disabled={isRecording}
          onChange={(e) => setTitle(e.target.value)}
          className="w-full bg-neutral-950 border border-neutral-800 rounded-2xl px-4 py-2.5 text-sm text-white placeholder-neutral-500 focus:outline-none focus:border-emerald-500 font-sans"
        />
      </div>

      <div className="relative rounded-3xl overflow-hidden bg-black border border-neutral-800 aspect-video shadow-2xl flex items-center justify-center">
        {mediaType === 'video' ? (
          <video
            ref={videoRef}
            autoPlay
            playsInline
            muted
            className="w-full h-full object-cover"
          />
        ) : (
          <div className="flex flex-col items-center justify-center space-y-4 text-center p-6">
            <div className="w-20 h-20 rounded-full bg-neutral-900 border border-neutral-800 flex items-center justify-center shadow-inner">
              <Mic className={`w-10 h-10 ${isRecording ? 'text-emerald-400 animate-pulse' : 'text-neutral-500'}`} />
            </div>
            <div>
              <p className="text-base font-bold text-white font-mono">AUDIO FORENSIC TRANSCRIBER</p>
              <p className="text-xs text-neutral-400">Capturing high-fidelity microphone audio with live verbatim speech-to-text</p>
            </div>
          </div>
        )}

        {cameraError && (
          <div className="absolute inset-0 bg-neutral-950/90 flex flex-col items-center justify-center p-6 text-center">
            <AlertCircle className="w-10 h-10 text-rose-400 mb-2" />
            <p className="text-rose-300 text-sm font-mono max-w-md">{cameraError}</p>
            <button
              onClick={startCameraPreview}
              className="mt-4 px-4 py-2 bg-neutral-800 hover:bg-neutral-700 text-white rounded-xl text-xs font-mono flex items-center space-x-1.5"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              <span>Retry Permissions</span>
            </button>
          </div>
        )}

        <div className="absolute top-4 left-4 right-4 flex justify-between items-start pointer-events-none">
          <div className="bg-black/60 backdrop-blur-md border border-white/10 rounded-2xl px-3 py-1.5 text-xs font-mono text-white flex items-center space-x-2">
            <span className="w-2.5 h-2.5 rounded-full bg-emerald-500 animate-pulse"></span>
            <span>
              {String(Math.floor(elapsedSeconds / 60)).padStart(2, '0')}:
              {String(elapsedSeconds % 60).padStart(2, '0')}
            </span>
            <span className="text-neutral-500">|</span>
            <span className="text-emerald-400">{chunks.length} BLOCKS HASHED</span>
          </div>

          {currentTelemetry && (
            <div className="bg-black/60 backdrop-blur-md border border-white/10 rounded-2xl px-3 py-1.5 text-[11px] font-mono text-neutral-300 flex items-center space-x-3">
              <span className="flex items-center space-x-1 text-emerald-400">
                <MapPin className="w-3 h-3" />
                <span>
                  {currentTelemetry.latitude?.toFixed(4)}, {currentTelemetry.longitude?.toFixed(4)}
                </span>
              </span>
              {currentTelemetry.speed !== null && (
                <span className="flex items-center space-x-1 text-teal-400">
                  <Gauge className="w-3 h-3" />
                  <span>{(currentTelemetry.speed * 3.6).toFixed(1)} km/h</span>
                </span>
              )}
            </div>
          )}
        </div>

        <div className="absolute bottom-4 left-4 right-4 pointer-events-none flex items-center justify-between">
          <canvas ref={canvasRef} width={240} height={32} className="rounded-lg bg-black/40 backdrop-blur-sm px-2" />
          <div className="bg-black/60 backdrop-blur-md border border-white/10 rounded-xl px-2.5 py-1 text-[10px] font-mono text-neutral-400">
            SHA-256 RUNNING
          </div>
        </div>
      </div>

      <div className="bg-neutral-900 border border-neutral-800 rounded-3xl p-4 flex flex-wrap items-center justify-between gap-4">
        <div className="flex items-center space-x-3">
          {!isRecording ? (
            <button
              onClick={startRecording}
              className="px-6 py-3 rounded-2xl bg-emerald-600 hover:bg-emerald-500 text-white font-bold font-mono text-sm flex items-center space-x-2 shadow-lg shadow-emerald-950 transition active:scale-95"
            >
              <Video className="w-5 h-5" />
              <span>START RECORDING</span>
            </button>
          ) : (
            <button
              onClick={stopAndSealRecording}
              disabled={isSealing}
              className="px-6 py-3 rounded-2xl bg-rose-600 hover:bg-rose-500 text-white font-bold font-mono text-sm flex items-center space-x-2 shadow-lg shadow-rose-950 transition active:scale-95 disabled:opacity-50"
            >
              <StopCircle className="w-5 h-5" />
              <span>{isSealing ? 'SEALING RECORD...' : 'STOP & SEAL EVIDENCE'}</span>
            </button>
          )}

          {isRecording && (
            <button
              onClick={() => setShowBookmarkForm(!showBookmarkForm)}
              className="px-4 py-3 rounded-2xl bg-neutral-800 hover:bg-neutral-700 text-amber-300 font-mono text-xs flex items-center space-x-1.5 transition"
            >
              <Bookmark className="w-4 h-4" />
              <span>BOOKMARK (+{elapsedSeconds}s)</span>
            </button>
          )}
        </div>

        <div className="text-right font-mono text-xs text-neutral-400">
          <div>TELEMETRY: <span className="text-emerald-400">{telemetry.length} PTS</span></div>
          <div>TRANSCRIPT: <span className="text-emerald-400">{transcripts.length} LINES</span></div>
        </div>
      </div>

      {showBookmarkForm && (
        <div className="bg-neutral-900/90 border border-amber-500/30 rounded-2xl p-4 space-y-3">
          <div className="text-xs font-mono font-bold text-amber-400">CREATE EVIDENCE BOOKMARK AT +{elapsedSeconds}s</div>
          <input
            type="text"
            placeholder="Event Tag or Label (e.g. Officer Badge Requested)"
            value={bookmarkLabel}
            onChange={(e) => setBookmarkLabel(e.target.value)}
            className="w-full bg-neutral-950 border border-neutral-800 rounded-xl px-3 py-2 text-xs text-white"
          />
          <textarea
            placeholder="Detailed observation notes..."
            value={bookmarkNote}
            onChange={(e) => setBookmarkNote(e.target.value)}
            className="w-full bg-neutral-950 border border-neutral-800 rounded-xl px-3 py-2 text-xs text-white h-16"
          />
          <div className="flex justify-end space-x-2">
            <button
              onClick={() => setShowBookmarkForm(false)}
              className="px-3 py-1.5 rounded-lg text-xs text-neutral-400 hover:text-white"
            >
              Cancel
            </button>
            <button
              onClick={handleAddBookmark}
              className="px-4 py-1.5 bg-amber-500 hover:bg-amber-400 text-black font-bold font-mono text-xs rounded-xl"
            >
              Save Bookmark
            </button>
          </div>
        </div>
      )}

      {transcripts.length > 0 && (
        <div className="bg-neutral-900 border border-neutral-800 rounded-3xl p-5 shadow-xl">
          <div className="text-xs font-mono text-emerald-400 font-bold mb-3 flex items-center space-x-2">
            <Activity className="w-3.5 h-3.5" />
            <span>LIVE VERBATIM TRANSCRIPT</span>
          </div>
          <div className="max-h-48 overflow-y-auto space-y-2 pr-2 text-xs font-mono">
            {transcripts.map((t) => (
              <div key={t.id} className="p-2.5 rounded-xl bg-neutral-950 border border-neutral-800 flex justify-between items-start">
                <span className="text-neutral-300">"{t.text}"</span>
                <span className="text-[10px] text-neutral-500 ml-2 whitespace-nowrap">
                  {Math.round(t.confidence * 100)}% conf
                </span>
              </div>
            ))}
          </div>
        </div>
      )}
    </div>
  );
};
