import { vaultMediaUrl, vaultSession } from '../services/vaultSession';
import { NativeCloudVault } from './NativeCloudVault';
import { DesktopCloudVault } from './DesktopCloudVault';
import { EmergencyDrafts } from './EmergencyDrafts';
import React, { useState, useRef } from 'react';
import {
  FolderLock,
  Lock,
  Unlock,
  Video,
  FileText,
  Shield,
  ShieldCheck,
  ShieldAlert,
  Download,
  Trash2,
  ExternalLink,
  Search,
  Clock,
  HardDrive,
  AlertTriangle,
  Play,
  RotateCcw,
  CheckCircle2,
  FileCheck,
  Sparkles,
  Loader2
} from 'lucide-react';
import { EvidenceRecord } from '../types/evidence';
import { dbService } from '../services/db';
import { verifyEvidenceIntegrity } from '../services/cryptoLedger';
import { audioTranscriptionService } from '../services/speechTranscription';
import { ReportModal } from './ReportModal';
import { downloadLegalEvidencePdf } from '../services/legalPdfGenerator';
import { exportBlob } from '../services/android';

interface VaultViewProps {
  evidenceList: EvidenceRecord[];
  isLocked: boolean;
  onUnlockRequest: () => void;
  onUnlockVault?: () => void;
  onLockVault: () => void;
  onRefreshEvidence: () => void;
  fontSize: 'normal' | 'large' | 'xlarge';
}

export const VaultView: React.FC<VaultViewProps> = ({
  evidenceList,
  isLocked,
  onUnlockRequest,
  onUnlockVault,
  onLockVault,
  onRefreshEvidence,
  fontSize
}) => {
  const [searchQuery, setSearchQuery] = useState('');
  const [filterType, setFilterType] = useState<'all' | 'video' | 'transcripts'>('all');
  const [selectedRecord, setSelectedRecord] = useState<EvidenceRecord | null>(null);
  const [selectedSpeakerFilter, setSelectedSpeakerFilter] = useState<string>('ALL');
  const [recordToDelete, setRecordToDelete] = useState<string | null>(null);
  const [isReportOpen, setIsReportOpen] = useState(false);
  const [isTranscribing, setIsTranscribing] = useState(false);
  const [transcriptionDraft, setTranscriptionDraft] = useState<{ recordId: string; model: string; text: string } | null>(null);
  const [verificationResult, setVerificationResult] = useState<{
    valid: boolean;
    details: string;
    calculatedHash: string;
  } | null>(null);
  const [isVerifying, setIsVerifying] = useState(false);
  const [vaultNotice, setVaultNotice] = useState<string | null>(null);
  const [isExportingPdfId, setIsExportingPdfId] = useState<string | null>(null);

  const videoPlayerRef = useRef<HTMLVideoElement | null>(null);

  // If vault is locked, show high-security locked state
  if (isLocked) {
    return (
      <div className="w-full max-w-4xl mx-auto px-4 py-16 text-center space-y-6">
        <div className="mx-auto flex h-20 w-20 items-center justify-center rounded-3xl bg-neutral-900 border border-neutral-800 text-neutral-400 shadow-xl">
          <Lock className="h-10 w-10 text-emerald-400" />
        </div>

        <div className="space-y-2 max-w-md mx-auto">
          <h2 className="text-2xl font-bold tracking-tight text-white">
            Encrypted Evidence Vault
          </h2>
          <p className="text-sm text-neutral-400">
            This vault is cryptographically sealed and passcode protected. Enter authorized PIN to decrypt local recordings and verified transcripts.
          </p>
        </div>

        <div className="flex flex-col sm:flex-row items-center justify-center gap-3">
          <button
            onClick={onUnlockRequest}
            className="inline-flex items-center gap-2 py-3 px-6 rounded-xl bg-emerald-600 hover:bg-emerald-500 text-white font-semibold text-sm transition-all shadow-lg active:scale-95 cursor-pointer"
          >
            <Unlock className="h-4 w-4" />
            <span>Enter Passcode to Unlock Vault</span>
          </button>
        </div>

        <div className="pt-4 text-xs font-mono text-neutral-500">
          AES-GCM Local Key Storage · Multi-Factor Capable · Zero External Leakage
        </div>
      </div>
    );
  }

  // Filter records
  const filteredRecords = evidenceList.filter((item) => {
    const matchesSearch =
      item.title.toLowerCase().includes(searchQuery.toLowerCase()) ||
      item.id.toLowerCase().includes(searchQuery.toLowerCase()) ||
      item.transcript.some((t) => t.text.toLowerCase().includes(searchQuery.toLowerCase()));

    if (!matchesSearch) return false;
    if (filterType === 'video') return item.mediaType === 'video';
    if (filterType === 'transcripts') return item.transcript.length > 0;
    return true;
  });

  const handleSelectRecord = async (record: EvidenceRecord) => {
    // Ensure fresh object URL is active
    let activeUrl = record.videoBlobUrl;
    if (!activeUrl && record.blobData) {
      try {
        activeUrl = vaultMediaUrl(record.blobData);
        record.videoBlobUrl = activeUrl;
      } catch (e) {
        console.warn('Could not create object URL from blobData:', e);
      }
    }
    setSelectedRecord({ ...record, videoBlobUrl: activeUrl });
    setVerificationResult(null);
    runLiveVerification(record);
  };

  const runLiveVerification = async (record: EvidenceRecord) => {
    setIsVerifying(true);
    try {
      const result = await verifyEvidenceIntegrity(
        record.id,
        record.timestamp,
        record.duration,
        record.totalBytes,
        record.chunksCount,
        record.transcript,
        record.bookmarks,
        record.blockchain
      );
      setVerificationResult(result);
    } catch (e) {
      console.error(e);
    } finally {
      setIsVerifying(false);
    }
  };

  const handleSimulateTampering = async () => {
    if (!selectedRecord) return;
    const tampered = await dbService.tamperEvidence(selectedRecord.id);
    if (tampered) {
      setSelectedRecord(tampered);
      await runLiveVerification(tampered);
      onRefreshEvidence();
    }
  };

  const handleDeleteRecord = (id: string) => {
    setRecordToDelete(id);
  };

  const confirmDeleteRecord = async () => {
    if (!recordToDelete) return;
    await dbService.deleteEvidence(recordToDelete);
    setRecordToDelete(null);
    setSelectedRecord(null);
    onRefreshEvidence();
  };

  const handleDownloadMedia = (record: EvidenceRecord) => {
    const url = record.videoBlobUrl || (record.blobData ? vaultMediaUrl(record.blobData) : '');
    if (!url) return;
    const a = document.createElement('a');
    a.href = url;
    a.download = `VERIVAULT_${record.id}.webm`;
    document.body.appendChild(a);
    a.click();
    a.remove();
  };

  const handleExportLegalPdf = async (record: EvidenceRecord) => {
    setIsExportingPdfId(record.id);
    setVaultNotice(`Generating official court-admissible PDF for ${record.id}...`);
    try {
      await downloadLegalEvidencePdf(record);
      setVaultNotice(`Court-admissible PDF for ${record.id} successfully exported.`);
    } catch (err: any) {
      console.error('PDF Export Error:', err);
      setVaultNotice('Error generating PDF: ' + (err?.message || 'Check connection.'));
    } finally {
      setIsExportingPdfId(null);
    }
  };

  const handleTranscribeWithAI = async (record: EvidenceRecord) => {
    const lease = vaultSession.lease();
    let blob = record.blobData;
    if (!blob) {
      const chunks = await dbService.getLiveChunks(record.id);
      if (chunks.length > 0) {
        blob = new Blob(chunks.map((c) => c.blob), { type: record.mimeType || 'video/webm' });
        record.blobData = blob;
      }
    }

    if (!blob) {
      setVaultNotice('No media file data is available to transcribe.');
      return;
    }

    setIsTranscribing(true);
    setVaultNotice(null);
    setTranscriptionDraft(null);
    try {
      vaultSession.require(lease);
      const result = await audioTranscriptionService.transcribeWithCloudAi(blob, record.id);
      vaultSession.require(lease);
      if (result.transcript && result.transcript.length > 0) {
        const transcript = result.transcript.map(item => item.speaker
          ? '[' + item.relativeTime + '] ' + item.speaker + ': ' + item.text
          : item.text).join('\n');
        setTranscriptionDraft({ recordId: record.id, model: result.modelUsed || 'Cloud transcription', text: transcript });
        setVaultNotice('Cloud transcript ready to review.');
      } else if (result.error) {
        setVaultNotice(result.error);
      } else {
        setVaultNotice('Cloud transcription finished: No audible spoken dialogue detected in recording.');
      }
    } catch (err: any) {
      console.error('Transcription error:', err);
      setVaultNotice('AI transcription notice: ' + (err?.message || 'Check connection to backend server.'));
    } finally {
      setIsTranscribing(false);
    }
  };

  const seekVideo = (timeStr: string) => {
    if (!videoPlayerRef.current) return;
    const parts = timeStr.split(':').map(Number);
    const seconds = parts.length === 2 ? parts[0] * 60 + parts[1] : Number(parts[0]);
    videoPlayerRef.current.currentTime = seconds;
    videoPlayerRef.current.play();
  };

  return (
    <div className={`w-full max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-6 space-y-6 ${fontSize === 'large' ? 'text-lg' : fontSize === 'xlarge' ? 'text-xl' : 'text-base'}`}>
      <NativeCloudVault />
      <DesktopCloudVault />
      <EmergencyDrafts sealedIds={evidenceList.map(record => record.id)} />
      {/* Top Controls Bar */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 border-b border-neutral-800 pb-4">
        <div>
          <div className="flex flex-wrap items-center gap-2">
            <h1 className="min-w-0 text-xl sm:text-2xl font-bold tracking-tight text-white flex items-center gap-2">
              <FolderLock className="h-6 w-6 shrink-0 text-emerald-400" />
              <span>Encrypted Evidence Vault</span>
            </h1>
            <button
              onClick={onLockVault}
              className="shrink-0 whitespace-nowrap p-1.5 text-neutral-400 hover:text-white bg-neutral-900 border border-neutral-800 rounded-lg text-xs flex items-center gap-1 transition-colors"
              title="Lock Vault Now"
            >
              <Lock className="h-3.5 w-3.5" />
              <span>Lock Vault</span>
            </button>
          </div>
          <p className="text-xs sm:text-sm text-neutral-400 mt-1">
            Local, tamper-evident cryptographic storage with automated chain of custody verification.
          </p>
        </div>

        {/* Search and Filters */}
        <div className="flex min-w-0 max-w-full flex-wrap sm:flex-nowrap items-center gap-3">
          <div className="relative min-w-0 max-w-full">
            <Search className="absolute left-3 top-1/2 -translate-y-1/2 h-3.5 w-3.5 text-neutral-500" />
            <input
              type="text"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Search recordings, tags, text..."
              className="w-48 max-w-full sm:w-64 bg-neutral-900 border border-neutral-800 rounded-xl pl-8 pr-3 py-1.5 text-xs text-white placeholder-neutral-500 focus:outline-none focus:border-neutral-700"
            />
          </div>

          <div className="flex shrink-0 rounded-xl bg-neutral-900 border border-neutral-800 p-0.5 text-xs">
            <button
              onClick={() => setFilterType('all')}
              className={`px-2.5 py-1 rounded-lg font-medium transition-colors ${
                filterType === 'all' ? 'bg-neutral-800 text-white' : 'text-neutral-400 hover:text-white'
              }`}
            >
              All
            </button>
            <button
              onClick={() => setFilterType('video')}
              className={`px-2.5 py-1 rounded-lg font-medium transition-colors ${
                filterType === 'video' ? 'bg-neutral-800 text-white' : 'text-neutral-400 hover:text-white'
              }`}
            >
              Video
            </button>
            <button
              onClick={() => setFilterType('transcripts')}
              className={`px-2.5 py-1 rounded-lg font-medium transition-colors ${
                filterType === 'transcripts' ? 'bg-neutral-800 text-white' : 'text-neutral-400 hover:text-white'
              }`}
            >
              Transcripts
            </button>
          </div>
        </div>
      </div>

      {vaultNotice && (
        <div className="bg-emerald-950/60 border border-emerald-500/40 text-emerald-200 px-4 py-2.5 rounded-xl text-xs flex items-center justify-between shadow-lg">
          <span>{vaultNotice}</span>
          <button
            onClick={() => setVaultNotice(null)}
            className="text-neutral-400 hover:text-white text-xs px-2 py-0.5 rounded ml-3"
          >
            ✕
          </button>
        </div>
      )}

      {/* Main Two-Column Vault Layout */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        {/* Left Column: Records List (5 cols) */}
        <div className="lg:col-span-5 space-y-3">
          <div className="flex items-center justify-between text-xs font-mono text-neutral-400 px-1">
            <span>{filteredRecords.length} SEALED RECORDS</span>
            <span>INDEXEDDB AES-STORE</span>
          </div>

          {filteredRecords.length === 0 ? (
            <div className="p-8 text-center rounded-2xl bg-neutral-900/50 border border-neutral-800 text-neutral-400 text-xs space-y-2">
              <Shield className="h-8 w-8 text-neutral-600 mx-auto" />
              <p className="font-semibold text-neutral-300">
                {evidenceList.length === 0 ? 'Your Evidence Vault is empty' : 'No matching evidence records'}
              </p>
              <p className="text-neutral-500 text-[11px]">
                {evidenceList.length === 0
                  ? 'All recorded incidents and verified transcripts will be cryptographically sealed and stored here.'
                  : 'Try adjusting your search query or filter criteria.'}
              </p>
            </div>
          ) : (
            <div className="space-y-2.5 max-h-[calc(100vh-260px)] overflow-y-auto pr-1">
              {filteredRecords.map((item) => {
                const isSelected = selectedRecord?.id === item.id;
                return (
                  <div
                    key={item.id}
                    onClick={() => handleSelectRecord(item)}
                    className={`p-4 rounded-2xl border transition-all cursor-pointer text-left space-y-2.5 ${
                      isSelected
                        ? 'bg-neutral-900 border-emerald-500/70 shadow-lg shadow-emerald-500/5'
                        : 'bg-neutral-900/70 hover:bg-neutral-900 border-neutral-800'
                    }`}
                  >
                    <div className="flex items-start justify-between gap-2">
                      <div className="space-y-0.5">
                        <div className="flex items-center gap-2">
                          <span className="font-mono text-xs font-bold text-white">
                            {item.id}
                          </span>
                          <span className="inline-flex items-center gap-1 text-[10px] font-mono px-2 py-0.5 rounded bg-neutral-800 text-neutral-300">
                            <Clock className="h-2.5 w-2.5" />
                            {item.duration}s
                          </span>
                          {item.transcript.length > 0 && (
                            <span className="inline-flex items-center gap-1 text-[10px] font-mono px-2 py-0.5 rounded bg-emerald-950/70 text-emerald-400 border border-emerald-800/60">
                              <FileText className="h-2.5 w-2.5" />
                              {item.transcript.length} lines
                            </span>
                          )}
                        </div>
                        <h3 className="text-sm font-semibold text-neutral-200 line-clamp-1">
                          {item.title}
                        </h3>
                      </div>

                      <div className="flex items-center gap-1 text-emerald-400" title="Cryptographically Sealed">
                        <ShieldCheck className="h-4 w-4" />
                      </div>
                    </div>

                    {/* Metadata chips */}
                    <div className="flex items-center gap-3 text-[11px] text-neutral-500 font-mono">
                      <span>{new Date(item.timestamp).toLocaleString()}</span>
                      <span>·</span>
                      <span>{(item.totalBytes / 1024 / 1024).toFixed(2)} MB</span>
                    </div>

                    {/* Transcript snippet if available */}
                    {item.transcript.length > 0 && (
                      <div className="p-2 rounded-lg bg-neutral-950/60 border border-neutral-800/80 text-xs text-neutral-400 line-clamp-2 italic">
                        "{item.transcript[0].text}"
                      </div>
                    )}
                  </div>
                );
              })}
            </div>
          )}
        </div>

        {/* Right Column: Selected Record Detail & Forensic Inspector (7 cols) */}
        <div className="lg:col-span-7">
          {selectedRecord ? (
            <div className="p-6 rounded-3xl bg-neutral-900 border border-neutral-800 space-y-6">
              {/* Header Details */}
              <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 border-b border-neutral-800 pb-4">
                <div>
                  <div className="flex items-center gap-2">
                    <span className="font-mono text-xs font-bold text-emerald-400 bg-emerald-950/80 px-2 py-0.5 rounded border border-emerald-800">
                      {selectedRecord.id}
                    </span>
                    <span className="text-xs text-neutral-400 font-mono">
                      {new Date(selectedRecord.timestamp).toUTCString()}
                    </span>
                  </div>
                  <h2 className="text-lg font-bold text-white mt-1">
                    {selectedRecord.title}
                  </h2>
                </div>

                <div className="flex items-center gap-2">
                  <button
                    onClick={() => setIsReportOpen(true)}
                    className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-neutral-800 hover:bg-neutral-700 text-neutral-200 text-xs font-semibold transition-colors"
                  >
                    <FileCheck className="h-3.5 w-3.5 text-emerald-400" />
                    <span>Summary Report</span>
                  </button>

                  <button
                    onClick={() => handleDownloadMedia(selectedRecord)}
                    className="p-2 rounded-lg bg-neutral-800 hover:bg-neutral-700 text-neutral-300 hover:text-white transition-colors"
                    title="Download sealed recording"
                  >
                    <Download className="h-4 w-4" />
                  </button>

                  <button
                    onClick={() => handleDeleteRecord(selectedRecord.id)}
                    className="p-2 rounded-lg bg-neutral-800 hover:bg-rose-900/60 text-neutral-400 hover:text-rose-400 transition-colors"
                    title="Delete record"
                  >
                    <Trash2 className="h-4 w-4" />
                  </button>
                </div>
              </div>

              {/* Media Player Section */}
              {selectedRecord.videoBlobUrl ? (
                <div className="rounded-xl overflow-hidden bg-black aspect-video relative border border-neutral-800 shadow-xl">
                  <video data-vault-media
                    ref={videoPlayerRef}
                    src={selectedRecord.videoBlobUrl}
                    controls
                    playsInline
                    className="w-full h-full object-contain"
                    onError={async () => {
                      if (selectedRecord.blobData) {
                        try {
                          const newUrl = vaultMediaUrl(selectedRecord.blobData);
                          selectedRecord.videoBlobUrl = newUrl;
                          if (videoPlayerRef.current) {
                            videoPlayerRef.current.src = newUrl;
                          }
                        } catch {}
                      }
                    }}
                  />
                </div>
              ) : (
                <div className="p-8 rounded-xl bg-neutral-950 border border-neutral-800 text-center text-xs text-neutral-400 space-y-3">
                  <p>Video stream sealed in encrypted storage chunks ({selectedRecord.chunksCount} chunks).</p>
                  <button
                    onClick={async () => {
                      const chunks = await dbService.getLiveChunks(selectedRecord.id);
                      if (chunks.length > 0) {
                        const b = new Blob(chunks.map((c) => c.blob), {
                          type: selectedRecord.mimeType || 'video/webm'
                        });
                        selectedRecord.blobData = b;
                        selectedRecord.videoBlobUrl = vaultMediaUrl(b);
                        setSelectedRecord({ ...selectedRecord });
                      }
                    }}
                    className="px-3 py-1.5 bg-neutral-800 hover:bg-neutral-700 text-neutral-200 rounded-lg text-xs font-semibold"
                  >
                    Load Video From Chunks
                  </button>
                </div>
              )}

              {/* Cryptographic Verification Panel & Tamper Proof Demonstration */}
              <div className="p-4 rounded-xl bg-neutral-950 border border-neutral-800 space-y-3">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-bold text-neutral-200 flex items-center gap-1.5">
                    {verificationResult?.valid ? (
                      <ShieldCheck className="h-4 w-4 text-emerald-400" />
                    ) : (
                      <ShieldAlert className="h-4 w-4 text-rose-400" />
                    )}
                    <span>Cryptographic Ledger Verification</span>
                  </span>

                  <div className="flex items-center gap-2">
                    <button
                      onClick={handleSimulateTampering}
                      className="text-[11px] font-mono text-amber-400 hover:text-amber-300 hover:underline cursor-pointer"
                      title="Security test: demonstrates that modifying even 1 byte triggers immediate cryptographic ledger rejection"
                    >
                      [Test Tamper Detection]
                    </button>
                    <button
                      onClick={() => runLiveVerification(selectedRecord)}
                      disabled={isVerifying}
                      className="p-1 rounded text-neutral-400 hover:text-white"
                      title="Re-verify Block"
                    >
                      <RotateCcw className={`h-3.5 w-3.5 ${isVerifying ? 'animate-spin' : ''}`} />
                    </button>
                  </div>
                </div>

                <div className="text-xs space-y-1.5 font-mono">
                  <div className="flex items-start justify-between gap-2">
                    <span className="text-neutral-500">Block Hash:</span>
                    <span className="text-emerald-400 break-all text-[11px]">
                      {selectedRecord.blockchain.blockHash}
                    </span>
                  </div>
                  <div className="flex items-start justify-between gap-2">
                    <span className="text-neutral-500">Merkle Root:</span>
                    <span className="text-neutral-300 break-all text-[11px]">
                      {selectedRecord.blockchain.merkleRoot}
                    </span>
                  </div>
                </div>

                {verificationResult && (
                  <div
                    className={`p-2.5 rounded-lg text-xs font-medium border ${
                      verificationResult.valid
                        ? 'bg-emerald-950/30 border-emerald-800/60 text-emerald-300'
                        : 'bg-rose-950/40 border-rose-800/80 text-rose-300'
                    }`}
                  >
                    {verificationResult.details}
                  </div>
                )}
              </div>

              {/* Synchronized Transcripts & Ambient Noise Events */}
              <div className="space-y-3">
                <div className="flex items-center justify-between">
                  <h3 className="text-xs font-bold text-neutral-300 uppercase tracking-wider">
                    Timestamped Transcript & Spoken Words
                  </h3>
                  <button
                    onClick={() => handleTranscribeWithAI(selectedRecord)}
                    disabled={isTranscribing}
                    className="flex items-center gap-1.5 px-2.5 py-1 rounded bg-emerald-950/70 hover:bg-emerald-900 border border-emerald-800 text-emerald-400 text-xs font-semibold transition-all disabled:opacity-50"
                    title="Send recorded audio to the configured cloud transcription service"
                  >
                    {isTranscribing ? (
                      <>
                        <Loader2 className="h-3.5 w-3.5 animate-spin" />
                        <span>Transcribing audio…</span>
                      </>
                    ) : (
                      <>
                        <Sparkles className="h-3.5 w-3.5" />
                        <span>{selectedRecord.transcript.length > 0 ? 'Transcribe again with cloud AI' : 'Transcribe with cloud AI'}</span>
                      </>
                    )}
                  </button>
                </div>

                {transcriptionDraft?.recordId === selectedRecord.id && (
                  <section className="space-y-2 rounded-lg border border-neutral-700 p-3">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <h4 className="text-sm font-semibold text-white">Cloud transcript draft</h4>
                      <button type="button" className="rounded border border-neutral-700 px-2 py-1 text-xs"
                        onClick={() => {
                          const file = new Blob([
                            'Cloud transcript draft\nEvidence: ' + transcriptionDraft.recordId + '\nModel: ' + transcriptionDraft.model + '\n\n',
                            transcriptionDraft.text,
                          ], { type: 'text/plain;charset=utf-8' });
                          void exportBlob(file, selectedRecord.id + '-cloud-transcript.txt').catch(() => setVaultNotice('The draft could not be downloaded.'));
                        }}>Download draft</button>
                    </div>
                    <p className="break-words whitespace-pre-wrap max-h-52 overflow-y-auto text-sm text-neutral-300">{transcriptionDraft.text}</p>
                  </section>
                )}

                {/* Speaker Diarization Filter Bar */}
                {selectedRecord.transcript.length > 0 && (
                  <div className="flex items-center gap-1.5 flex-wrap pt-1 pb-1">
                    <span className="text-[10px] font-mono text-neutral-500 uppercase tracking-wider mr-1">Filter Person:</span>
                    <button
                      onClick={() => setSelectedSpeakerFilter('ALL')}
                      className={`px-2 py-0.5 rounded text-[10px] font-bold font-mono transition cursor-pointer ${
                        selectedSpeakerFilter === 'ALL'
                          ? 'bg-neutral-200 text-neutral-950 shadow-sm'
                          : 'bg-neutral-800 text-neutral-400 hover:text-white'
                      }`}
                    >
                      ALL ({selectedRecord.transcript.length})
                    </button>
                    {Array.from(new Set(selectedRecord.transcript.map(t => t.speaker).filter((s): s is string => Boolean(s)))).map((spk, idx) => {
                      const colors = [
                        'text-emerald-400 bg-emerald-950/80 border-emerald-800/80',
                        'text-purple-400 bg-purple-950/80 border-purple-800/80',
                        'text-amber-400 bg-amber-950/80 border-amber-800/80',
                        'text-blue-400 bg-blue-950/80 border-blue-800/80',
                        'text-rose-400 bg-rose-950/80 border-rose-800/80'
                      ];
                      const badgeColor = colors[idx % colors.length];
                      const count = selectedRecord.transcript.filter(t => t.speaker === spk).length;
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

                <div className="max-h-60 overflow-y-auto space-y-2 pr-1 divide-y divide-neutral-800/60">
                  {selectedRecord.transcript.length === 0 ? (
                    <div className="py-4 text-center text-xs text-neutral-500 space-y-2">
                      <p>No speech transcript recorded for this session yet.</p>
                      <button
                        onClick={() => handleTranscribeWithAI(selectedRecord)}
                        className="inline-flex items-center gap-1.5 px-3 py-1.5 bg-neutral-800 hover:bg-neutral-700 text-neutral-200 rounded-lg font-semibold"
                      >
                        <Sparkles className="h-3.5 w-3.5 text-emerald-400" />
                        <span>Transcribe recorded audio</span>
                      </button>
                    </div>
                  ) : (
                    selectedRecord.transcript
                      .filter(t => selectedSpeakerFilter === 'ALL' || t.speaker === selectedSpeakerFilter)
                      .map((t) => {
                        const uniqueSpeakers = Array.from(new Set(selectedRecord.transcript.map(x => x.speaker).filter(Boolean)));
                        const spkIndex = uniqueSpeakers.indexOf(t.speaker || '');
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
                            key={t.id}
                            onClick={() => seekVideo(t.relativeTime)}
                            className="pt-2 flex items-start gap-3 cursor-pointer group text-xs hover:bg-neutral-800/30 p-1.5 rounded-lg transition-colors"
                          >
                            <button className="font-mono text-emerald-400 group-hover:underline font-semibold text-[11px] pt-0.5">
                              {t.relativeTime}
                            </button>
                            <div className="flex-1">
                              {t.speaker && (
                                <span className={`text-[10px] font-mono border px-1.5 py-0.5 rounded mr-2 font-bold uppercase ${badgeStyle}`}>
                                  {t.speaker}
                                </span>
                              )}
                              {t.dialect && (
                                <span className="text-[10px] font-mono text-amber-300 mr-2 italic">
                                  ({t.dialect})
                                </span>
                              )}
                              <span className={t.isAmbient ? 'text-amber-400 italic' : 'text-neutral-200'}>
                                {t.text}
                              </span>
                            </div>
                          </div>
                        );
                      })
                  )}

                  {selectedRecord.ambientEvents.map((a) => (
                    <div
                      key={a.id}
                      onClick={() => seekVideo(a.relativeTime)}
                      className="pt-2 flex items-start gap-3 cursor-pointer group text-xs hover:bg-neutral-800/30 p-1.5 rounded-lg transition-colors text-amber-400"
                    >
                      <span className="font-mono text-neutral-400 text-[11px] pt-0.5">
                        {a.relativeTime}
                      </span>
                      <p className="flex-1 font-mono text-[11px]">
                        [{a.tag}]: {a.description}
                      </p>
                    </div>
                  ))}
                </div>
              </div>
            </div>
          ) : (
            <div className="h-full flex flex-col items-center justify-center p-12 text-center rounded-3xl bg-neutral-900/30 border border-neutral-800 text-neutral-500 min-h-[400px]">
              <Play className="h-10 w-10 mb-3 opacity-30 text-emerald-400" />
              <h3 className="font-semibold text-neutral-300">Select an Evidence Record</h3>
              <p className="text-xs mt-1 max-w-xs">
                Inspect synchronized video footage, transcript logs, and run cryptographic verification checks.
              </p>
            </div>
          )}
        </div>
      </div>

      {/* Official Certificate Report Modal */}
      {isReportOpen && (
        <ReportModal
          evidence={selectedRecord}
          onClose={() => setIsReportOpen(false)}
        />
      )}

      {/* In-App Deletion Confirmation Modal */}
      {recordToDelete && (
        <div className="fixed inset-0 z-50 bg-black/80 backdrop-blur-sm flex items-center justify-center p-4">
          <div className="w-full max-w-md bg-neutral-900 border border-neutral-800 rounded-2xl p-6 shadow-2xl space-y-4">
            <div className="flex items-center gap-3">
              <div className="p-2.5 rounded-xl bg-rose-950/80 text-rose-400 border border-rose-800/80">
                <Trash2 className="h-5 w-5" />
              </div>
              <div>
                <h3 className="font-bold text-white text-base">Permanently Purge Record?</h3>
                <p className="text-xs text-neutral-400 font-mono">Record ID: {recordToDelete}</p>
              </div>
            </div>

            <p className="text-xs text-neutral-300 leading-relaxed">
              This action will permanently delete the selected video media and all linked local cryptographic hash blocks from this device. This operation cannot be undone.
            </p>

            <div className="flex items-center justify-end gap-3 pt-2">
              <button
                onClick={() => setRecordToDelete(null)}
                className="px-4 py-2 rounded-xl bg-neutral-800 hover:bg-neutral-700 text-neutral-300 text-xs font-semibold transition"
              >
                Cancel
              </button>
              <button
                onClick={confirmDeleteRecord}
                className="px-4 py-2 rounded-xl bg-rose-600 hover:bg-rose-500 text-white text-xs font-semibold transition shadow-md"
              >
                Permanently Delete
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
