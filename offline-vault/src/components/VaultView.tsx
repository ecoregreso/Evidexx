import React, { useState, useEffect, useRef } from 'react';
import { FolderLock, Search, ShieldCheck, ShieldAlert, FileText, Download, Trash2, Bot, PhoneCall, ArrowLeft } from 'lucide-react';
import { EvidenceRecord } from '../types/evidence';
import { cryptoLedger } from '../services/cryptoLedger';
import { LegalPdfGenerator } from '../services/legalPdfGenerator';
import { dbService } from '../services/db';
import { vaultSession } from '../services/vaultSession';

interface VaultViewProps {
  evidenceList: EvidenceRecord[];
  onSelectChatbotEvidence: (id: string) => void;
  onRefresh: () => void;
}

export const VaultView: React.FC<VaultViewProps> = ({
  evidenceList,
  onSelectChatbotEvidence,
  onRefresh
}) => {
  const [searchQuery, setSearchQuery] = useState('');
  const [filterType, setFilterType] = useState<'all' | 'video' | 'audio' | 'call' | 'sealed'>('all');
  const [selectedIncident, setSelectedIncident] = useState<EvidenceRecord | null>(null);
  const [verificationResult, setVerificationResult] = useState<{ isValid: boolean; checked: boolean } | null>(null);
  const [isVerifying, setIsVerifying] = useState(false);
  const [mediaUrl,setMediaUrl]=useState('');const [error,setError]=useState('');
  const player=useRef<HTMLMediaElement|null>(null);
  useEffect(()=>{
    setMediaUrl('');setError('');setVerificationResult(null);if(!selectedIncident)return;
    let cancelled=false;let url='';const lease=vaultSession.lease();
    void dbService.media(selectedIncident).then(blob=>{vaultSession.require(lease);if(cancelled)return;url=vaultSession.mediaUrl(blob,lease);setMediaUrl(url);})
      .catch(e=>{if(!cancelled&&vaultSession.snapshot()==='master')setError(String(e));});
    return()=>{cancelled=true;const media=player.current;if(media){media.pause();media.removeAttribute('src');media.load();}if(url)vaultSession.revoke(url);};
  },[selectedIncident?.id]);

  const download=(blob:Blob,name:string,lease:number)=>{
    vaultSession.require(lease);const url=vaultSession.mediaUrl(blob,lease);const anchor=document.createElement('a');anchor.href=url;anchor.download=name;anchor.click();
    setTimeout(()=>vaultSession.revoke(url),10000);
  };
  const exportMedia=async(record:EvidenceRecord)=>{
    const lease=vaultSession.lease();try{const check=await cryptoLedger.verifyRecordIntegrity(record);vaultSession.require(lease);if(!check.isValid)throw Error(check.errors.join(' '));
      const blob=await dbService.media(record);download(blob,`EVIDDEX_${record.caseNumber}.webm`,lease);
    }catch(e){if(vaultSession.snapshot()==='master')setError(String(e));}
  };

  const filtered = evidenceList.filter((item) => {
    if (filterType === 'video' && item.mediaType !== 'video') return false;
    if (filterType === 'audio' && item.mediaType !== 'audio') return false;
    if (filterType === 'call' && item.mediaType !== 'call') return false;
    if (filterType === 'sealed' && !item.isSealed) return false;

    if (!searchQuery.trim()) return true;
    const q = searchQuery.toLowerCase();
    const titleMatch = item.title.toLowerCase().includes(q);
    const caseMatch = item.caseNumber.toLowerCase().includes(q);
    const callerMatch = (item.callerNumber || '').toLowerCase().includes(q) || (item.callerName || '').toLowerCase().includes(q);
    const transcriptMatch = item.transcripts.some((t) => t.text.toLowerCase().includes(q));
    const bookmarkMatch = item.bookmarks.some((b) => b.label.toLowerCase().includes(q) || b.note.toLowerCase().includes(q));
    return titleMatch || caseMatch || callerMatch || transcriptMatch || bookmarkMatch;
  });

  const handleVerify = async (record: EvidenceRecord) => {
    const lease=vaultSession.lease();
    setIsVerifying(true);
    try {
    const result = await cryptoLedger.verifyRecordIntegrity(record);
    vaultSession.require(lease);
    setVerificationResult({ isValid: result.isValid, checked: true });
    }catch(e){if(vaultSession.snapshot()==='master')setError(String(e));}
    setIsVerifying(false);
  };

  const handleDelete = async (id: string) => {
    vaultSession.require();
    if (confirm('Are you sure you want to permanently delete this evidence record? Cryptographic chain will retain historical block.')) {
      await dbService.deleteEvidence(id);
      setSelectedIncident(null);
      onRefresh();
    }
  };

  const handleExportJson = (record: EvidenceRecord) => {
    const lease=vaultSession.lease();const clean={...record};delete clean.mediaUrl;delete clean.audioBlobUrl;
    download(new Blob([JSON.stringify(clean,null,2)],{type:'application/json'}),`EVIDDEX_${record.caseNumber}_METADATA.json`,lease);
  };

  return (
    <div className="max-w-5xl mx-auto p-4 space-y-4">
      <p className="text-xs text-neutral-400">Local encrypted browser storage is not a backup. Clearing site data, storage eviction, device loss, or losing your master PIN can destroy access. Export important recordings to a safe location.</p>
      {error&&<p role="alert" className="text-xs text-rose-300">{error}</p>}
      {selectedIncident ? (
        <div className="space-y-4">
          <button
            onClick={() => {
              setSelectedIncident(null);
              setVerificationResult(null);
            }}
            className="flex items-center space-x-1.5 text-xs font-mono text-neutral-400 hover:text-white transition px-3 py-1.5 bg-neutral-900 border border-neutral-800 rounded-xl"
          >
            <ArrowLeft className="w-3.5 h-3.5" />
            <span>BACK TO EVIDENCE VAULT</span>
          </button>

          <div className="bg-neutral-900 border border-neutral-800 rounded-3xl p-6 shadow-xl space-y-6">
            <div className="flex flex-col sm:flex-row justify-between items-start sm:items-center gap-4">
              <div>
                <div className="flex items-center space-x-2 mb-1">
                  <span className="text-xs font-mono font-bold text-emerald-400 px-2 py-0.5 rounded bg-emerald-500/10 border border-emerald-500/20">
                    {selectedIncident.caseNumber}
                  </span>
                  <span className="text-xs font-mono text-neutral-500">
                    {new Date(selectedIncident.createdAt).toLocaleString()}
                  </span>
                </div>
                <h2 className="text-xl font-bold text-white font-sans">{selectedIncident.title}</h2>
              </div>

              <div className="flex flex-wrap gap-2">
                <button
                  onClick={() => handleVerify(selectedIncident)}
                  disabled={isVerifying}
                  className="px-3.5 py-2 bg-emerald-600/20 hover:bg-emerald-600/30 border border-emerald-500/40 text-emerald-400 rounded-xl text-xs font-mono font-bold flex items-center space-x-1.5 transition"
                >
                  <ShieldCheck className="w-3.5 h-3.5" />
                  <span>{isVerifying ? 'VERIFYING...' : 'VERIFY INTEGRITY'}</span>
                </button>

                <button
                  onClick={() => {void LegalPdfGenerator.generateReport(selectedIncident).catch(e=>{if(vaultSession.snapshot()==='master')setError(String(e));});}}
                  className="px-3.5 py-2 bg-neutral-800 hover:bg-neutral-700 text-white rounded-xl text-xs font-mono font-semibold flex items-center space-x-1.5 transition"
                >
                  <FileText className="w-3.5 h-3.5" />
                  <span>PDF REPORT</span>
                </button>

                <button
                  onClick={() => handleExportJson(selectedIncident)}
                  className="px-3.5 py-2 bg-neutral-800 hover:bg-neutral-700 text-white rounded-xl text-xs font-mono font-semibold flex items-center space-x-1.5 transition"
                >
                  <Download className="w-3.5 h-3.5" />
                  <span>EXPORT METADATA</span>
                </button>

                <button
                  onClick={() => onSelectChatbotEvidence(selectedIncident.id)}
                  className="px-3.5 py-2 bg-teal-600/20 hover:bg-teal-600/30 border border-teal-500/40 text-teal-300 rounded-xl text-xs font-mono font-bold flex items-center space-x-1.5 transition"
                >
                  <Bot className="w-3.5 h-3.5" />
                  <span>ANALYZE AI</span>
                </button>

                <button
                  onClick={() => handleDelete(selectedIncident.id)}
                  className="p-2 text-rose-400 hover:bg-rose-500/10 rounded-xl transition"
                >
                  <Trash2 className="w-4 h-4" />
                </button>
              </div>
            </div>

            <button onClick={()=>{void exportMedia(selectedIncident);}} className="px-4 py-2 rounded-xl bg-emerald-700 text-xs">SAVE RECORDING</button>
            {selectedIncident.recovered&&<p className="text-amber-300 text-xs">RECOVERED PARTIAL CAPTURE: {selectedIncident.interruptionReason}</p>}

            {verificationResult && (
              <div
                className={`p-4 rounded-2xl border text-xs font-mono flex items-center space-x-3 ${
                  verificationResult.isValid
                    ? 'bg-emerald-950/40 border-emerald-500/30 text-emerald-300'
                    : 'bg-rose-950/40 border-rose-500/30 text-rose-300'
                }`}
              >
                {verificationResult.isValid ? (
                  <>
                    <ShieldCheck className="w-5 h-5 text-emerald-400 flex-shrink-0" />
                    <div>
                      <div className="font-bold">CRYPTOGRAPHIC INTEGRITY CONFIRMED</div>
                      <div>All {selectedIncident.chunks.length} segment hashes match the sealed Merkle root. No tampering detected.</div>
                    </div>
                  </>
                ) : (
                  <>
                    <ShieldAlert className="w-5 h-5 text-rose-400 flex-shrink-0" />
                    <div>
                      <div className="font-bold">VERIFICATION WARNING</div>
                      <div>Hash variance detected between segments and stored digital seal.</div>
                    </div>
                  </>
                )}
              </div>
            )}

            {mediaUrl && (
              <div className="rounded-2xl overflow-hidden bg-black border border-neutral-800">
                {selectedIncident.mediaType === 'video' ? (
                  <video ref={element=>{if(element)player.current=element;}} src={mediaUrl} controls className="w-full max-h-96 object-contain" />
                ) : (
                  <div className="p-6 flex flex-col items-center justify-center space-y-4">
                    <audio ref={element=>{if(element)player.current=element;}} src={mediaUrl} controls className="w-full max-w-md" />
                  </div>
                )}
              </div>
            )}

            <div className="grid grid-cols-1 md:grid-cols-2 gap-4 text-xs font-mono">
              <div className="p-4 rounded-2xl bg-neutral-950 border border-neutral-800/80 space-y-2">
                <div className="text-neutral-500 font-bold uppercase">Digital Seal Architecture</div>
                <div><span className="text-neutral-400">Merkle Root:</span> <span className="text-emerald-400 break-all">{selectedIncident.merkleRoot || 'N/A'}</span></div>
                <div><span className="text-neutral-400">Master Seal:</span> <span className="text-neutral-300 break-all">{selectedIncident.sealHash || 'N/A'}</span></div>
                <div><span className="text-neutral-400">Total Chunks:</span> <span className="text-white">{selectedIncident.chunks.length} hashed blocks</span></div>
              </div>

              <div className="p-4 rounded-2xl bg-neutral-950 border border-neutral-800/80 space-y-2">
                <div className="text-neutral-500 font-bold uppercase">Forensic Metadata</div>
                <div><span className="text-neutral-400">Duration:</span> <span className="text-white">{selectedIncident.durationSeconds}s</span></div>
                <div><span className="text-neutral-400">Format:</span> <span className="text-white uppercase">{selectedIncident.mediaType}</span></div>
                <div><span className="text-neutral-400">Custody:</span> <span className="text-emerald-400">{'Local media — cloud backup not verified'}</span></div>
                {selectedIncident.callerNumber && (
                  <div><span className="text-neutral-400">Line:</span> <span className="text-teal-400">{selectedIncident.callerNumber} ({selectedIncident.callerName || 'Subject'})</span></div>
                )}
              </div>
            </div>

            {selectedIncident.bookmarks.length > 0 && (
              <div>
                <h4 className="text-xs font-mono font-bold text-amber-400 mb-2">INCIDENT TIMELINE BOOKMARKS</h4>
                <div className="space-y-2">
                  {selectedIncident.bookmarks.map((b) => (
                    <div key={b.id} className="p-3 rounded-xl bg-neutral-950 border border-neutral-800 text-xs font-mono flex items-start space-x-3">
                      <span className="px-2 py-0.5 rounded bg-amber-500/10 text-amber-400 font-bold">+{b.timestamp}s</span>
                      <div>
                        <div className="font-bold text-white">{b.label}</div>
                        <div className="text-neutral-400">{b.note}</div>
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            )}

            {selectedIncident.transcripts.length > 0 && (
              <div>
                <h4 className="text-xs font-mono font-bold text-emerald-400 mb-2">VERBATIM SPEECH TRANSCRIPTS</h4>
                <div className="space-y-2 max-h-60 overflow-y-auto pr-2">
                  {selectedIncident.transcripts.map((t) => (
                    <div key={t.id} className="p-3 rounded-xl bg-neutral-950 border border-neutral-800 text-xs font-mono flex justify-between items-start">
                      <div>
                        <span className="text-teal-400 font-bold mr-2">{t.speaker}:</span>
                        <span className="text-neutral-200">"{t.text}"</span>
                      </div>
                      <span className="text-[10px] text-neutral-500 ml-4 whitespace-nowrap">
                        {Math.round(t.confidence * 100)}%
                      </span>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </div>
        </div>
      ) : (
        <div className="space-y-4">
          <div className="bg-neutral-900 border border-neutral-800 rounded-3xl p-5 shadow-xl flex flex-col md:flex-row justify-between items-start md:items-center gap-4">
            <div>
              <h2 className="text-xl font-bold font-mono tracking-wide text-white flex items-center space-x-2">
                <FolderLock className="w-5 h-5 text-emerald-400" />
                <span>EVIDENCE VAULT</span>
              </h2>
              <p className="text-xs text-neutral-400">Cryptographically sealed and tamper-evident incident repository</p>
            </div>

            <div className="flex bg-neutral-950 p-1 rounded-2xl border border-neutral-800 text-xs font-mono">
              {(['all', 'video', 'audio', 'call', 'sealed'] as const).map((t) => (
                <button
                  key={t}
                  onClick={() => setFilterType(t)}
                  className={`px-3 py-1.5 rounded-xl uppercase transition ${
                    filterType === t ? 'bg-neutral-800 text-white font-bold' : 'text-neutral-400 hover:text-white'
                  }`}
                >
                  {t}
                </button>
              ))}
            </div>
          </div>

          <div className="relative">
            <Search className="w-4 h-4 text-neutral-500 absolute left-4 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              placeholder="Search by case identifier, title, line number, notes, or spoken words..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              className="w-full bg-neutral-900 border border-neutral-800 rounded-2xl pl-11 pr-4 py-3 text-xs text-white placeholder-neutral-500 focus:outline-none focus:border-emerald-500 font-mono"
            />
          </div>

          {filtered.length === 0 ? (
            <div className="text-center py-16 bg-neutral-900/40 border border-dashed border-neutral-800 rounded-3xl p-8">
              <FolderLock className="w-12 h-12 text-neutral-600 mx-auto mb-3" />
              <p className="text-sm font-mono text-neutral-400">No incident evidence records found</p>
              <p className="text-xs text-neutral-500 mt-1">Record video, audio, or phone call evidence in the console to populate the vault</p>
            </div>
          ) : (
            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
              {filtered.map((item) => (
                <div
                  key={item.id}
                  onClick={() => setSelectedIncident(item)}
                  className="bg-neutral-900/90 hover:bg-neutral-900 border border-neutral-800/80 hover:border-emerald-500/40 rounded-3xl p-5 cursor-pointer transition shadow-lg space-y-3 group"
                >
                  <div className="flex justify-between items-start">
                    <span className="text-[11px] font-mono font-bold text-emerald-400 px-2 py-0.5 rounded bg-emerald-500/10 border border-emerald-500/20">
                      {item.caseNumber}
                    </span>
                    <span className="text-[10px] font-mono text-neutral-500">
                      {new Date(item.createdAt).toLocaleDateString()}
                    </span>
                  </div>

                  <div>
                    <h3 className="text-base font-bold text-white group-hover:text-emerald-400 transition flex items-center space-x-1.5">
                      {item.mediaType === 'call' && <PhoneCall className="w-4 h-4 text-emerald-400 flex-shrink-0" />}
                      <span>{item.title}</span>
                    </h3>
                    <p className="text-xs text-neutral-400 font-mono mt-1">
                      {item.durationSeconds}s duration · {item.mediaType.toUpperCase()}
                      {item.callerNumber ? ` · Line: ${item.callerNumber}` : ''}
                      {` · ${item.chunks.length} hashed blocks`}
                    </p>
                  </div>

                  <div className="pt-2 border-t border-neutral-800/60 flex justify-between items-center text-[10px] font-mono">
                    <span className="text-neutral-500 flex items-center space-x-1">
                      <ShieldCheck className="w-3.5 h-3.5 text-emerald-400" />
                      <span>SEALED SHA-256</span>
                    </span>
                    <span className="text-emerald-400 font-bold group-hover:translate-x-1 transition">
                      VIEW RECORD →
                    </span>
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
};
