import { EvidenceRecord, IncidentBookmark, TranscriptEntry, TelemetryData } from '../types/evidence';
import { dbService, IndexedDbService } from './db';
import { cryptoLedger } from './cryptoLedger';
import { vaultSession } from './vaultSession';

let active: DurableRecorder | null=null;
export const stopActiveCapture=async()=>{if(active)await active.stop();};
export const captureActive=()=>Boolean(active);
export class DurableRecorder {
  private recorder:MediaRecorder|null=null;
  private queue:Promise<void>=Promise.resolve();
  private nextIndex=0;
  private started=0;
  private endedAt=0;
  private failed:Error|null=null;
  private stopping:Promise<EvidenceRecord>|null=null;
  private flushing:Promise<void>|null=null;
  private metadataClosed=false;
  private finishing=false;
  private resolve!:(r:EvidenceRecord)=>void;
  private reject!:(e:unknown)=>void;
  private ended:Promise<EvidenceRecord>;
  private lease:number;
  private pageHide=()=>{void this.stop().catch(()=>{});};
  record:EvidenceRecord;
  constructor(initial:Partial<EvidenceRecord>,private changed:(r:EvidenceRecord)=>void=()=>{},private store:IndexedDbService=dbService,
    private factory:(s:MediaStream,o:MediaRecorderOptions)=>MediaRecorder=(s,o)=>new MediaRecorder(s,o),private beforeStop:()=>Promise<void>=async()=>{}) {
    this.lease=vaultSession.lease();
    this.record={id:crypto.randomUUID(),caseNumber:`INC-${crypto.randomUUID().slice(0,8)}`,title:'Incident recording',createdAt:Date.now(),durationSeconds:0,
      mediaType:'video',chunks:[],bookmarks:[],transcripts:[],telemetry:[],isSealed:false,cloudSynced:false,sealVersion:2,captureStatus:'recording',...initial};
    this.ended=new Promise((resolve,reject)=>{this.resolve=resolve;this.reject=reject;});this.ended.catch(()=>{});
  }
  private notify(){vaultSession.require(this.lease);this.changed(structuredClone(this.record));}
  elapsed(){return this.started ? Math.max(0,Math.floor(((this.endedAt||performance.now())-this.started)/1000)) : this.record.durationSeconds;}
  settled(){return this.ended;}
  async start(stream:MediaStream,mimeType:string) {
    if(active)throw Error('Another capture is already active.');vaultSession.require(this.lease);active=this;this.record.mimeType=mimeType;
    try {
      await this.store.saveSession(this.record);vaultSession.require(this.lease);
      this.recorder=this.factory(stream,{mimeType});this.started=performance.now();
      this.recorder.ondataavailable=e=>{
        if(!e.data?.size)return;const index=this.nextIndex++;
        this.enqueue(async()=>{
          this.record.durationSeconds=this.elapsed();
          const chunk=await this.store.appendChunk(this.record,index,e.data);this.record.chunks.push(chunk);this.notify();
        });
      };
      this.recorder.onstop=()=>{this.endedAt=performance.now();void this.finish();};
      this.recorder.onerror=()=>{this.failed=Error('Media recorder failed; committed chunks remain recoverable.');void this.stop().catch(()=>{});};
      this.recorder.start(1000);if(typeof window!=='undefined')window.addEventListener('pagehide',this.pageHide);this.notify();
    }catch(e){active=null;stream.getTracks().forEach(t=>t.stop());throw e;}
  }
  private enqueue(work:()=>Promise<void>) {
    this.queue=this.queue.then(async()=>{if(this.failed)return;try{vaultSession.require(this.lease);await work();}catch(e){this.failed=e instanceof Error?e:Error(String(e));void this.stop().catch(()=>{});}});
  }
  private checkpoint(){this.enqueue(async()=>{this.record.durationSeconds=this.elapsed();await this.store.saveSession(this.record);});}
  bookmark(value:IncidentBookmark){if(this.metadataClosed)return;vaultSession.require(this.lease);this.record.bookmarks.push(value);this.checkpoint();this.notify();}
  transcript(value:TranscriptEntry){if(this.metadataClosed)return;vaultSession.require(this.lease);this.record.transcripts.push({...value,timestamp:Math.max(0,value.timestamp-this.record.createdAt)});this.checkpoint();this.notify();}
  telemetry(value:TelemetryData){if(this.metadataClosed)return;vaultSession.require(this.lease);this.record.telemetry.push(value);this.checkpoint();}
  private flush(){return this.flushing??=(async()=>{try{await this.beforeStop();}finally{this.metadataClosed=true;}})();}
  stop():Promise<EvidenceRecord> {
    if(this.stopping)return this.stopping;
    this.stopping=(async()=>{
      try {
        await this.flush();
        if(this.recorder?.state!=='inactive')this.recorder?.stop();
        else if(!this.recorder)throw Error('Capture did not start.');
      }catch(e){this.failed=e instanceof Error?e:Error(String(e));if(this.recorder?.state!=='inactive')this.recorder?.stop();else void this.finish();}
      let timeout:ReturnType<typeof setTimeout>;
      try{return await Promise.race([this.ended,new Promise<never>((_,reject)=>{timeout=setTimeout(()=>reject(Error('Stop timed out. Committed chunks remain pending; unlock and recover them.')),15000);})]);}
      catch(e){this.failed=e instanceof Error?e:Error(String(e));this.recorder?.stream.getTracks().forEach(t=>t.stop());if(active===this)active=null;throw e;}
      finally{clearTimeout(timeout!);}
    })();
    return this.stopping;
  }
  private async finish() {
    if(this.finishing)return;this.finishing=true;
    try {
      await this.flush();
      // onstop follows final dataavailable, but its async persistence must finish too.
      await this.queue;vaultSession.require(this.lease);
      if(this.failed)throw this.failed;
      this.record.durationSeconds=this.elapsed();this.record.isSealed=true;this.record.captureStatus='sealed';
      if(!this.record.chunks.length)throw Error('No media was committed; capture remains pending.');
      const snapshot=structuredClone(this.record);
      Object.assign(snapshot,await cryptoLedger.generateSeal(snapshot));
      vaultSession.require(this.lease);
      const sealed=await this.store.finalize(snapshot);vaultSession.require(this.lease);this.record=sealed;this.resolve(sealed);
    }catch(e){
      this.record.isSealed=false;this.record.captureStatus='interrupted';this.record.interruptionReason=e instanceof Error?e.message:String(e);
      try{vaultSession.require(this.lease);await this.store.saveSession(this.record);}catch{}this.reject(e);
    }finally{
      this.recorder?.stream.getTracks().forEach(t=>t.stop());if(active===this)active=null;
      if(typeof window!=='undefined')window.removeEventListener('pagehide',this.pageHide);
    }
  }
}
