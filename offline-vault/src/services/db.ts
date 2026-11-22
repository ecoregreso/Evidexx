import { EvidenceRecord, EvidenceChunk, LedgerBlock, AppSettings } from '../types/evidence';
import { cryptoLedger } from './cryptoLedger';
import { vaultSession } from './vaultSession';
import { credential, openCredential, dataKey, encrypt, decrypt, encode, decode, Envelope, VaultCredential } from './vaultCrypto';

const defaults: AppSettings = {masterPin:'',decoyPin:'',stealthModeEnabled:false,autoCloudBackup:false,transcriptionLanguage:'en',biometricEnabled:false};
type Meta = {id:'credential'; master:VaultCredential; decoy:VaultCredential; failures:number; retryAt:number};
type Stored = Envelope & {id?:string;index?:number;sessionId?:string};
const complete = (tx: IDBTransaction) => new Promise<void>((resolve,reject) => {
  tx.oncomplete=()=>resolve(); tx.onabort=()=>reject(tx.error || Error('Storage transaction aborted.'));
});
const result = <T>(request: IDBRequest<T>) => new Promise<T>((resolve,reject)=>{request.onsuccess=()=>resolve(request.result);request.onerror=()=>reject(request.error);});
const write=(db:IDBDatabase,stores:string|string[])=>db.transaction(stores,'readwrite',{durability:'strict'});

export class IndexedDbService {
  private dbPromise: Promise<IDBDatabase> | null = null;
  private serial: Promise<unknown> = Promise.resolve();
  constructor(private name='eviddex_vault_db') {}
  private exclusive<T>(work:()=>Promise<T>):Promise<T> {
    const run=()=>typeof navigator!=='undefined' && navigator.locks ? navigator.locks.request(`eviddex:${this.name}`,work) : work();
    const next=this.serial.then(run,run);this.serial=next.catch(()=>{});return next;
  }
  private async database() {
    if(!this.dbPromise)this.dbPromise=new Promise((resolve,reject)=>{
      const request=indexedDB.open(this.name,2);
      request.onupgradeneeded=()=>{
        const db=request.result;
        for(const [name,keyPath] of [['evidence','id'],['ledger','index'],['settings','key'],['vault','id'],['sessions','id']] as const)
          if(!db.objectStoreNames.contains(name))db.createObjectStore(name,{keyPath});
        if(!db.objectStoreNames.contains('chunks'))db.createObjectStore('chunks',{keyPath:['sessionId','index']});
      };
      request.onsuccess=()=>{request.result.onversionchange=()=>request.result.close();resolve(request.result);};request.onerror=()=>reject(request.error);
    });
    return this.dbPromise;
  }
  private async read<T>(store:string,key?:IDBValidKey):Promise<T> {
    const db=await this.database();const s=db.transaction(store,'readonly').objectStore(store);
    return result((key===undefined?s.getAll():s.get(key)) as IDBRequest<T>);
  }
  private async pack(value:unknown,context:string,lease:number):Promise<Envelope> {
    const encrypted=await encrypt(vaultSession.require(lease),encode(value),context);vaultSession.require(lease);return encrypted;
  }
  private async unpack<T>(value:Stored,context:string,lease:number):Promise<T> {
    const bytes=await decrypt(vaultSession.require(lease),value,context);vaultSession.require(lease);return decode<T>(bytes);
  }
  async status() {
    const meta=await this.read<Meta|undefined>('vault','credential');
    const legacy=await this.read<{value:AppSettings}|undefined>('settings','app_settings');
    return {configured:Boolean(meta),legacy:Boolean(!meta && legacy?.value?.masterPin)};
  }
  async getSettings():Promise<AppSettings> {
    const entry=await this.read<{value:AppSettings}|undefined>('settings','app_settings');
    return {...defaults,...entry?.value,masterPin:'',decoyPin:''};
  }
  private validatePins(master:string,decoy:string) {
    if(!/^\d{6,12}$/.test(master)||!/^\d{6,12}$/.test(decoy)||master===decoy)throw Error('Use distinct master and decoy PINs of 6–12 digits. Longer PINs resist offline guessing better.');
  }
  async initialize(master:string,decoy:string) {
    const ticket=vaultSession.authenticationTicket();
    this.validatePins(master,decoy);
    return this.exclusive(async()=>{
      const status=await this.status();if(status.configured||status.legacy)throw Error('Vault already has credentials. Unlock it first.');
      const raw=crypto.getRandomValues(new Uint8Array(32));
      try{await this.migrate({id:'credential',master:await credential(master,raw,'master'),decoy:await credential(decoy,crypto.getRandomValues(new Uint8Array(32)),'decoy'),failures:0,retryAt:0},await dataKey(raw),ticket);}finally{raw.fill(0);}
    });
  }
  // Ciphertext is prepared first. One transaction replaces plaintext and installs
  // credentials; failure leaves all original records, ledger and PINs untouched.
  private async migrate(meta:Meta,key:CryptoKey,ticket:number) {
    const evidence=await this.read<EvidenceRecord[]>('evidence');const ledger=await this.read<LedgerBlock[]>('ledger');
    const rows=await Promise.all(evidence.map(async row=>({id:row.id,...await encrypt(key,encode(row),`evidence:${row.id}`)})));
    const blocks=await Promise.all(ledger.map(async row=>({index:row.index,...await encrypt(key,encode(row),`ledger:${row.index}`)})));
    const settings=await this.getSettings();const db=await this.database();vaultSession.requireAuthentication(ticket);const tx=write(db,['vault','evidence','ledger','settings']);const done=complete(tx);
    tx.objectStore('vault').add(meta);for(const row of rows)tx.objectStore('evidence').put(row);for(const row of blocks)tx.objectStore('ledger').put(row);
    tx.objectStore('settings').put({key:'app_settings',value:settings});await done;vaultSession.requireAuthentication(ticket);vaultSession.unlock(key);
  }
  async unlock(pin:string):Promise<'master'|'decoy'> {
    const ticket=vaultSession.authenticationTicket();
    return this.exclusive(async()=>{
      const meta=await this.read<Meta|undefined>('vault','credential');
      if(!meta) {
        const old=await this.read<{value:AppSettings}|undefined>('settings','app_settings');
        if(!old?.value.masterPin)throw Error('Set up your vault first.');
        if(pin===old.value.decoyPin){vaultSession.requireAuthentication(ticket);vaultSession.decoy();return 'decoy';}
        if(pin!==old.value.masterPin)throw Error('Incorrect PIN.');
        const raw=crypto.getRandomValues(new Uint8Array(32));
        try{await this.migrate({id:'credential',master:await credential(pin,raw,'master'),decoy:await credential(old.value.decoyPin,crypto.getRandomValues(new Uint8Array(32)),'decoy'),failures:0,retryAt:0},await dataKey(raw),ticket);}finally{raw.fill(0);}return 'master';
      }
      if(Date.now()<meta.retryAt)throw Error('Too many attempts. Wait 30 seconds before retrying.');
      let raw:Uint8Array|undefined;try{raw=await openCredential(pin,meta.master,'master');}catch{}
      let decoy=false;if(!raw)try{await openCredential(pin,meta.decoy,'decoy');decoy=true;}catch{}
      const db=await this.database();const tx=write(db,'vault');const done=complete(tx);
      if(!raw&&!decoy){meta.failures++;if(meta.failures>=5){meta.retryAt=Date.now()+30000;meta.failures=0;}}
      else{meta.failures=0;meta.retryAt=0;}tx.objectStore('vault').put(meta);await done;
      if(decoy){vaultSession.requireAuthentication(ticket);vaultSession.decoy();return 'decoy';}if(!raw)throw Error('Incorrect PIN.');
      const key=await dataKey(raw);raw.fill(0);vaultSession.requireAuthentication(ticket);vaultSession.unlock(key);return 'master';
    });
  }
  async saveSettings(settings:AppSettings) {
    const lease=vaultSession.lease();
    if(settings.masterPin||settings.decoyPin)throw Error('Use credential change with your current master PIN.');
    const db=await this.database();vaultSession.require(lease);const tx=write(db,'settings');const done=complete(tx);
    tx.objectStore('settings').put({key:'app_settings',value:{...settings,masterPin:'',decoyPin:''}});await done;vaultSession.require(lease);
  }
  async changePins(current:string,master:string,decoy:string) {
    this.validatePins(master,decoy);const lease=vaultSession.lease();
    await this.exclusive(async()=>{
      const meta=await this.read<Meta>('vault','credential');let raw:Uint8Array;
      try{raw=await openCredential(current,meta.master,'master');}catch{throw Error('Current master PIN is incorrect.');}
      meta.master=await credential(master,raw,'master');meta.decoy=await credential(decoy,crypto.getRandomValues(new Uint8Array(32)),'decoy');raw.fill(0);
      const db=await this.database();vaultSession.require(lease);const tx=write(db,'vault');const done=complete(tx);tx.objectStore('vault').put(meta);await done;vaultSession.require(lease);
    });
  }
  private async list<T>(store:string):Promise<T[]> {
    const lease=vaultSession.lease();const rows=await this.read<Stored[]>(store);
    return Promise.all(rows.map(row=>this.unpack<T>(row,`${store}:${row.id??row.index}`,lease)));
  }
  async getAllEvidence(){return (await this.list<EvidenceRecord>('evidence')).sort((a,b)=>b.createdAt-a.createdAt);}
  async getEvidenceById(id:string){return (await this.getAllEvidence()).find(r=>r.id===id)||null;}
  async getAllLedgerBlocks(){return (await this.list<LedgerBlock>('ledger')).sort((a,b)=>a.index-b.index);}
  async getPending(){return this.list<EvidenceRecord>('sessions');}
  async saveEvidence(record:EvidenceRecord){await this.saveSession(record,'evidence');}
  async saveSession(record:EvidenceRecord,store='sessions') {
    const lease=vaultSession.lease();const clean={...record};delete clean.mediaUrl;delete clean.audioBlobUrl;
    const row={id:record.id,...await this.pack(clean,`${store}:${record.id}`,lease)};
    const db=await this.database();vaultSession.require(lease);const tx=write(db,store);const done=complete(tx);tx.objectStore(store).put(row);await done;vaultSession.require(lease);
  }
  async appendChunk(record:EvidenceRecord,index:number,blob:Blob):Promise<EvidenceChunk> {
    const lease=vaultSession.lease();const bytes=await blob.arrayBuffer();const hash=await cryptoLedger.sha256(bytes);
    const chunk={id:`${record.id}:${index}`,chunkIndex:index,hash,timestamp:Date.now(),size:blob.size};
    const media=await encrypt(vaultSession.require(lease),bytes,`chunk:${record.id}:${index}`);
    const session={id:record.id,...await this.pack({...record,chunks:[...record.chunks,chunk]},`sessions:${record.id}`,lease)};
    const db=await this.database();vaultSession.require(lease);const tx=write(db,['chunks','sessions']);const done=complete(tx);
    tx.objectStore('chunks').add({sessionId:record.id,index,...media});tx.objectStore('sessions').put(session);await done;vaultSession.require(lease);return chunk;
  }
  async readChunk(id:string,index:number) {
    const lease=vaultSession.lease();const row=await this.read<Stored|undefined>('chunks',[id,index]);if(!row)throw Error(`Missing media chunk ${index}.`);
    const bytes=await decrypt(vaultSession.require(lease),row,`chunk:${id}:${index}`);vaultSession.require(lease);return new Blob([bytes]);
  }
  async media(record:EvidenceRecord) {
    const lease=vaultSession.lease();const parts:Blob[]=[];
    for(const chunk of record.chunks){parts.push(await this.readChunk(record.id,chunk.chunkIndex));vaultSession.require(lease);}
    if(!parts.length)throw Error('No durable media exists. Legacy temporary URLs cannot be restored.');
    return new Blob(parts,{type:record.mimeType||(record.mediaType==='video'?'video/webm':'audio/webm')});
  }
  async finalize(record:EvidenceRecord) {
    const lease=vaultSession.lease();
    return this.exclusive(async()=>{
      const check=await cryptoLedger.verifyRecordIntegrity(record,index=>this.readChunk(record.id,index));if(!check.isValid)throw Error(check.errors.join(' '));
      const existing=await this.getEvidenceById(record.id);if(existing && existing.sealHash===record.sealHash)return existing;
      const blocks=await this.getAllLedgerBlocks();const block=await cryptoLedger.createLedgerBlock(blocks.at(-1)||null,record);
      const clean={...record};delete clean.mediaUrl;delete clean.audioBlobUrl;
      const row={id:record.id,...await this.pack(clean,`evidence:${record.id}`,lease)};
      const ledger={index:block.index,...await this.pack(block,`ledger:${block.index}`,lease)};
      const db=await this.database();vaultSession.require(lease);const tx=write(db,['evidence','ledger','sessions']);const done=complete(tx);
      try{tx.objectStore('evidence').add(row);tx.objectStore('ledger').add(ledger);tx.objectStore('sessions').delete(record.id);}
      catch(e){try{tx.abort();}catch{}await done.catch(()=>{});throw e;}
      await done;vaultSession.require(lease);return record;
    });
  }
  async recover(id:string) {
    const lease=vaultSession.lease();
    const record=(await this.getPending()).find(r=>r.id===id);if(!record)throw Error('Pending capture not found.');
    if(!record.chunks.length)throw Error('No media chunks were committed. Original pending record retained.');
    record.recovered=true;record.captureStatus='sealed';record.isSealed=true;record.sealVersion=2;
    record.interruptionReason='Recovered committed partial capture. The original session ending may be missing.';
    Object.assign(record,await cryptoLedger.generateSeal(record));vaultSession.require(lease);return this.finalize(record);
  }
  async deleteEvidence(id:string) {
    const lease=vaultSession.lease();const db=await this.database();vaultSession.require(lease);const tx=write(db,['evidence','chunks']);const done=complete(tx);
    tx.objectStore('evidence').delete(id);tx.objectStore('chunks').delete(IDBKeyRange.bound([id,0],[id,Number.MAX_SAFE_INTEGER]));await done;
  }
}
export const dbService=new IndexedDbService();
