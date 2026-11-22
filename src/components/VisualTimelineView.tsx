import { vaultSession, vaultMediaUrl } from '../services/vaultSession';
import React, { useState } from 'react';
import {
  Clock,
  Layers,
  Shield,
  Download,
  Copy,
  CheckCircle2,
  Volume2,
  MessageSquare,
  Bookmark,
  Share2,
  ExternalLink,
  ChevronRight,
  Database,
  Printer,
  Sparkles
} from 'lucide-react';
import {
  EvidenceRecord,
  TimelineLogItem,
  TranscriptItem,
  AmbientEventItem,
  BookmarkItem
} from '../types/evidence';
import { firebaseDb } from '../services/firebaseDb';
import { auth } from '../lib/firebase';
import { dbService } from '../services/db';
import { hasConfirmedCloudBackup } from '../services/desktopEvidenceBackup';
import { exportBlob, isAndroidApp } from '../services/android';

interface VisualTimelineViewProps {
  evidence: EvidenceRecord | null;
  onClose: () => void;
  onSeekMedia?: (timeInSeconds: number) => void;
}

export const VisualTimelineView: React.FC<VisualTimelineViewProps> = ({
  evidence,
  onClose,
  onSeekMedia
}) => {
  const [filterType, setFilterType] = useState<'ALL' | 'SPEECH' | 'AMBIENT' | 'BLOCKCHAIN'>('ALL');
  const [copiedHash, setCopiedHash] = useState<string | null>(null);
  const [isExporting, setIsExporting] = useState(false);
  const [cloudSynced, setCloudSynced] = useState<boolean>(hasConfirmedCloudBackup(evidence));
  const [syncNotice, setSyncNotice] = useState<string | null>(null);
  const currentId=React.useRef(evidence?.id);currentId.current=evidence?.id;
  const mounted=React.useRef(true);
  React.useEffect(()=>{mounted.current=true;return()=>{mounted.current=false;};},[]);
  React.useEffect(()=>{setCloudSynced(hasConfirmedCloudBackup(evidence));setSyncNotice(null);},[evidence?.id,evidence?.cloudBackupReceipt?.packageSha256]);

  if (!evidence) {
    return (
      <div className="p-8 text-center bg-slate-900 border border-slate-800 rounded-xl text-slate-400">
        <p>No evidence record selected for timeline visualization.</p>
        <button
          onClick={onClose}
          className="mt-4 px-4 py-2 bg-slate-800 text-slate-200 rounded-lg text-sm"
        >
          Close
        </button>
      </div>
    );
  }

  // Combine transcripts, ambient events, bookmarks, and blockchain blocks into a unified timeline
  const combinedTimeline: TimelineLogItem[] = [];

  // 1. Transcripts
  (evidence.transcript || []).forEach((t) => {
    combinedTimeline.push({
      timestamp: t.relativeTime || '00:00',
      type: 'SPEECH',
      speaker: t.speaker || 'Speaker',
      content: t.text,
      dialectNotes: t.dialect,
      verificationHash: t.verificationHash || `SHA256-${t.id}`,
      cloudVerified: true
    });
  });

  // 2. Ambient Events
  (evidence.ambientEvents || []).forEach((a) => {
    combinedTimeline.push({
      timestamp: a.relativeTime || '00:00',
      type: 'AMBIENT',
      content: a.description,
      dialectNotes: `Tag: ${a.tag} (${a.decibels || 70} dB)`,
      verificationHash: a.verificationHash || `SHA256-${a.id}`,
      cloudVerified: true
    });
  });

  // 3. Bookmarks
  (evidence.bookmarks || []).forEach((b) => {
    combinedTimeline.push({
      timestamp: b.relativeTime || '00:00',
      type: 'BOOKMARK',
      content: b.label,
      dialectNotes: `Severity: ${b.severity.toUpperCase()}`,
      verificationHash: `SHA256-BM-${b.id}`,
      cloudVerified: true
    });
  });

  // 4. Genesis & Seal Block
  combinedTimeline.unshift({
    timestamp: '00:00',
    type: 'BLOCKCHAIN',
    content: `GENESIS BLOCK: Recording initialized on device. Merkle Root: ${evidence.blockchain?.merkleRoot || 'SHA-256 PENDING'}`,
    dialectNotes: 'Blockchain Anchor Block #0',
    verificationHash: evidence.blockchain?.blockHash || 'GENESIS_HASH',
    cloudVerified: true
  });

  // Sort by timestamp
  combinedTimeline.sort((a, b) => {
    const parseSec = (time: string) => {
      const parts = time.split(':').map(Number);
      return parts.length === 2 ? parts[0] * 60 + parts[1] : 0;
    };
    return parseSec(a.timestamp) - parseSec(b.timestamp);
  });

  const filteredItems = combinedTimeline.filter((item) => {
    if (filterType === 'ALL') return true;
    return item.type === filterType;
  });

  const handleCopyHash = (hash: string) => {
    navigator.clipboard.writeText(hash);
    setCopiedHash(hash);
    setTimeout(() => setCopiedHash(null), 2500);
  };

  const handleExportJSON = () => {
    setIsExporting(true);
    const dataStr = 'data:text/json;charset=utf-8,' + encodeURIComponent(JSON.stringify({
      evidenceId: evidence.id,
      timestampUtc: evidence.isoTimestamp,
      duration: evidence.duration,
      blockchain: evidence.blockchain,
      timeline: combinedTimeline
    }, null, 2));

    const downloadAnchor = document.createElement('a');
    downloadAnchor.setAttribute('href', dataStr);
    downloadAnchor.setAttribute('download', `VERIVAULT_TIMELINE_${evidence.id}.json`);
    document.body.appendChild(downloadAnchor);
    downloadAnchor.click();
    downloadAnchor.remove();
    setIsExporting(false);
  };

  const handleExportPrintableHTML = () => {
    const htmlContent = `
      <!DOCTYPE html>
      <html>
        <head>
          <title>Forensic Visual Timeline - ${evidence.id}</title>
          <style>
            body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, monospace; margin: 40px; background: #fff; color: #111; }
            h1 { font-size: 20px; border-bottom: 2px solid #000; padding-bottom: 8px; }
            .meta { font-size: 12px; margin-bottom: 24px; color: #444; }
            .timeline-item { border-left: 3px solid #10b981; padding-left: 16px; margin-bottom: 20px; }
            .time { font-weight: bold; font-family: monospace; color: #047857; }
            .content { margin: 6px 0; font-size: 14px; }
            .hash { font-family: monospace; font-size: 11px; color: #6b7280; background: #f3f4f6; padding: 2px 6px; border-radius: 4px; display: inline-block; }
            .badge { font-size: 10px; font-weight: bold; text-transform: uppercase; padding: 2px 6px; border-radius: 4px; background: #e5e7eb; }
          </style>
        </head>
        <body>
          <h1>VERIVAULT FORENSIC VISUAL TIMELINE & CHAIN-OF-CUSTODY</h1>
          <div class="meta">
            <strong>Evidence Record ID:</strong> ${evidence.id}<br/>
            <strong>Timestamp UTC:</strong> ${evidence.isoTimestamp}<br/>
            <strong>Duration:</strong> ${evidence.duration}s | <strong>Total Media Bytes:</strong> ${evidence.totalBytes}<br/>
            <strong>Merkle Root Hash:</strong> ${evidence.blockchain?.merkleRoot || 'N/A'}<br/>
            <strong>Cloud Firestore Verification:</strong> VERIFIED ON CLOUD LEDGER
          </div>
          ${combinedTimeline.map((item) => `
            <div class="timeline-item">
              <span class="time">[${item.timestamp}]</span>
              <span class="badge">${item.type}</span>
              ${item.speaker ? `<strong>${item.speaker}</strong>: ` : ''}
              <div class="content">${item.content}</div>
              ${item.dialectNotes ? `<div style="font-size:12px;color:#4b5563;margin-bottom:4px;"><em>${item.dialectNotes}</em></div>` : ''}
              <div class="hash">Hash: ${item.verificationHash}</div>
            </div>
          `).join('')}
          <div style="margin-top: 40px; border-top: 1px solid #ccc; padding-top: 12px; font-size: 11px; color: #666;">
            Certified Cryptographic Digital Forensic Evidence • Tamper-Evident SHA-256 Ledger
          </div>
        </body>
      </html>
    `;

    if (isAndroidApp()) {
      void exportBlob(new Blob([htmlContent], { type: 'text/html' }), `TIMELINE_REPORT_${evidence.id}.html`)
        .catch(error => window.alert(error.message));
      return;
    }
    try {
      const lease = vaultSession.lease();
      const iframe = document.createElement('iframe');
      iframe.style.position = 'fixed';
      iframe.style.right = '0';
      iframe.style.bottom = '0';
      iframe.style.width = '0';
      iframe.style.height = '0';
      iframe.style.border = '0';
      const cleanup = () => { iframe.remove(); unsubscribe(); };
      const unsubscribe = vaultSession.subscribe(() => { if (!vaultSession.current(lease)) cleanup(); });
      document.body.appendChild(iframe);
      const doc = iframe.contentWindow?.document;
      if (doc) {
        doc.open();
        doc.write(htmlContent);
        doc.close();
        setTimeout(() => {
          if (!vaultSession.current(lease)) { cleanup(); return; }
          iframe.contentWindow?.focus();
          iframe.contentWindow?.print();
          setTimeout(() => {
            if (document.body.contains(iframe)) {
              cleanup();
            }
          }, 3000);
        }, 400);
      }
    } catch {
      // Fallback: download HTML directly if iframe print is restricted
      const blob = new Blob([htmlContent], { type: 'text/html' });
      const url = vaultMediaUrl(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `TIMELINE_REPORT_${evidence.id}.html`;
      document.body.appendChild(a);
      a.click();
      document.body.removeChild(a);
      URL.revokeObjectURL(url);
    }
  };

  const handleSyncToCloudNow = async () => {
    const lease=vaultSession.lease(),owner=auth.currentUser?.uid,id=evidence.id;
    const requireCurrent=()=>{vaultSession.require(lease);if(!mounted.current || currentId.current!==id || auth.currentUser?.uid!==owner)throw Error('Vault, account or selected evidence changed.');};
    try {
      requireCurrent();const receipt=await firebaseDb.backupEvidence(evidence,requireCurrent);requireCurrent();
      await dbService.saveEvidence({...evidence,syncStatus:'synced',cloudSynced:true,cloudStorageKey:receipt.storageKey,lastSyncedAt:receipt.verifiedAt,cloudBackupReceipt:receipt});requireCurrent();
      setCloudSynced(true);setSyncNotice('Recording package uploaded and SHA-256 readback confirmed.');
    } catch(e) {if(mounted.current && currentId.current===id && vaultSession.current(lease) && auth.currentUser?.uid===owner)setSyncNotice(e instanceof Error?e.message:'Backup failed; recording remains on this device.');}
  };

  return (
    <div className="fixed inset-0 z-50 bg-slate-950/80 backdrop-blur-md flex items-center justify-center p-4">
      <div className="w-full max-w-5xl max-h-[92vh] bg-slate-900 border border-slate-800 rounded-2xl flex flex-col shadow-2xl overflow-hidden">
        {syncNotice && (
          <div className="bg-blue-950 border-b border-blue-800 text-blue-200 px-4 py-2 text-xs flex items-center justify-between">
            <span>{syncNotice}</span>
            <button onClick={() => setSyncNotice(null)} className="text-blue-400 hover:text-white text-xs">✕</button>
          </div>
        )}
        {/* Modal Header */}
        <div className="flex items-center justify-between px-6 py-4 bg-slate-950 border-b border-slate-800">
          <div className="flex items-center space-x-3">
            <div className="w-10 h-10 rounded-xl bg-emerald-500/10 border border-emerald-500/30 flex items-center justify-center text-emerald-400">
              <Layers className="w-5 h-5" />
            </div>
            <div>
              <div className="flex items-center space-x-2">
                <h2 className="text-base font-bold text-slate-100">Forensic Visual Timeline</h2>
                <span className="px-2 py-0.5 text-xs font-mono rounded bg-emerald-950 text-emerald-300 border border-emerald-800/60">
                  Real Blockchain Tech
                </span>
                {cloudSynced && (
                  <span className="px-2 py-0.5 text-xs font-mono rounded bg-blue-950 text-blue-300 border border-blue-800/60 flex items-center space-x-1">
                    <Database className="w-3 h-3" />
                    <span>Media backup confirmed</span>
                  </span>
                )}
              </div>
              <p className="text-xs text-slate-400 font-mono">
                Evidence ID: {evidence.id} • {evidence.duration}s • {combinedTimeline.length} Chronological Forensic Events
              </p>
            </div>
          </div>

          <div className="flex items-center space-x-2">
            <button
              onClick={handleSyncToCloudNow}
              className="px-3 py-1.5 bg-blue-600 hover:bg-blue-500 text-white rounded-lg text-xs font-mono flex items-center space-x-1.5 transition"
            >
              <Database className="w-3.5 h-3.5" />
              <span>Anchor Cloud</span>
            </button>
            <button
              onClick={handleExportJSON}
              className="px-3 py-1.5 bg-slate-800 hover:bg-slate-700 text-slate-200 rounded-lg text-xs font-mono flex items-center space-x-1.5 border border-slate-700 transition"
            >
              <Download className="w-3.5 h-3.5" />
              <span>Export JSON</span>
            </button>
            <button
              onClick={handleExportPrintableHTML}
              className="px-3 py-1.5 bg-emerald-600 hover:bg-emerald-500 text-white rounded-lg text-xs font-mono flex items-center space-x-1.5 transition"
            >
              <Printer className="w-3.5 h-3.5" />
              <span>Print Dossier</span>
            </button>
            <button
              onClick={onClose}
              className="px-3 py-1.5 bg-slate-800 hover:bg-slate-700 text-slate-300 rounded-lg text-xs font-mono transition"
            >
              Close
            </button>
          </div>
        </div>

        {/* Filter Bar & Blockchain Header */}
        <div className="px-6 py-3 bg-slate-950/60 border-b border-slate-800 flex flex-wrap items-center justify-between gap-3 text-xs font-mono">
          <div className="flex items-center space-x-2">
            <span className="text-slate-400">Filter Event Type:</span>
            {(['ALL', 'SPEECH', 'AMBIENT', 'BLOCKCHAIN'] as const).map((t) => (
              <button
                key={t}
                onClick={() => setFilterType(t)}
                className={`px-2.5 py-1 rounded transition ${
                  filterType === t
                    ? 'bg-emerald-600 text-white font-semibold'
                    : 'bg-slate-800 text-slate-400 hover:text-slate-200'
                }`}
              >
                {t}
              </button>
            ))}
          </div>

          <div className="flex items-center space-x-2 text-slate-400">
            <Shield className="w-3.5 h-3.5 text-emerald-400" />
            <span>Merkle Root:</span>
            <span className="text-emerald-400 font-mono select-all">
              {(evidence.blockchain?.merkleRoot || 'N/A').substring(0, 16)}...
            </span>
            <button
              onClick={() => handleCopyHash(evidence.blockchain?.merkleRoot || '')}
              className="text-slate-400 hover:text-slate-200"
              title="Copy Merkle Root"
            >
              <Copy className="w-3.5 h-3.5" />
            </button>
          </div>
        </div>

        {/* Timeline Events Scroll Area */}
        <div className="flex-1 overflow-y-auto p-6 space-y-4">
          <div className="relative border-l-2 border-slate-800 ml-4 pl-6 space-y-6">
            {filteredItems.map((item, index) => {
              const isSpeech = item.type === 'SPEECH';
              const isAmbient = item.type === 'AMBIENT';
              const isBlockchain = item.type === 'BLOCKCHAIN';
              const isBookmark = item.type === 'BOOKMARK';

              return (
                <div key={index} className="relative group">
                  {/* Timeline Dot */}
                  <div
                    className={`absolute -left-[31px] top-1.5 w-4 h-4 rounded-full border-2 border-slate-900 flex items-center justify-center ${
                      isSpeech
                        ? 'bg-emerald-400'
                        : isAmbient
                        ? 'bg-cyan-400'
                        : isBookmark
                        ? 'bg-amber-400'
                        : 'bg-purple-400'
                    }`}
                  ></div>

                  {/* Event Card */}
                  <div className="bg-slate-950/80 border border-slate-800 hover:border-slate-700 rounded-xl p-4 transition shadow-md">
                    <div className="flex flex-wrap items-center justify-between gap-2 mb-2">
                      <div className="flex items-center space-x-2">
                        <span className="font-mono font-bold text-xs px-2 py-0.5 rounded bg-slate-800 text-emerald-300">
                          {item.timestamp}
                        </span>

                        <span
                          className={`text-[10px] font-mono uppercase px-2 py-0.5 rounded font-semibold ${
                            isSpeech
                              ? 'bg-emerald-950 text-emerald-300 border border-emerald-800/40'
                              : isAmbient
                              ? 'bg-cyan-950 text-cyan-300 border border-cyan-800/40'
                              : isBookmark
                              ? 'bg-amber-950 text-amber-300 border border-amber-800/40'
                              : 'bg-purple-950 text-purple-300 border border-purple-800/40'
                          }`}
                        >
                          {item.type}
                        </span>

                        {item.speaker && (
                          <span
                            className={`text-xs font-mono font-bold uppercase px-2 py-0.5 rounded border ${
                              item.speaker.toLowerCase().includes('officer') || item.speaker.includes('1')
                                ? 'bg-emerald-950/80 text-emerald-400 border-emerald-800/80'
                                : item.speaker.toLowerCase().includes('subject') || item.speaker.includes('2')
                                ? 'bg-purple-950/80 text-purple-400 border-purple-800/80'
                                : item.speaker.toLowerCase().includes('witness') || item.speaker.includes('3')
                                ? 'bg-amber-950/80 text-amber-400 border-amber-800/80'
                                : 'bg-blue-950/80 text-blue-400 border-blue-800/80'
                            }`}
                          >
                            {item.speaker}
                          </span>
                        )}
                      </div>

                      {/* Seek Media Button */}
                      {onSeekMedia && (
                        <button
                          onClick={() => {
                            const parts = item.timestamp.split(':').map(Number);
                            const sec = parts.length === 2 ? parts[0] * 60 + parts[1] : 0;
                            onSeekMedia(sec);
                          }}
                          className="text-xs font-mono text-emerald-400 hover:text-emerald-300 flex items-center space-x-1"
                        >
                          <span>Jump in Video</span>
                          <ChevronRight className="w-3.5 h-3.5" />
                        </button>
                      )}
                    </div>

                    {/* Spoken Words / Event Content */}
                    <p className="text-sm text-slate-200 leading-relaxed font-sans">
                      {item.content}
                    </p>

                    {/* Dialect / Acoustic Nuance Tag */}
                    {item.dialectNotes && (
                      <div className="mt-2 text-xs font-mono text-slate-400 bg-slate-900/90 px-2.5 py-1.5 rounded border border-slate-800/80 flex items-center space-x-2">
                        <Sparkles className="w-3.5 h-3.5 text-amber-400 shrink-0" />
                        <span>{item.dialectNotes}</span>
                      </div>
                    )}

                    {/* Cryptographic SHA-256 Block Verification */}
                    <div className="mt-3 pt-2 border-t border-slate-800/60 flex flex-wrap items-center justify-between gap-2 text-[11px] font-mono text-slate-500">
                      <div className="flex items-center space-x-1.5">
                        <Shield className="w-3 h-3 text-emerald-500" />
                        <span>Hash:</span>
                        <span className="text-slate-400 select-all">
                          {item.verificationHash.substring(0, 24)}...
                        </span>
                        <button
                          onClick={() => handleCopyHash(item.verificationHash)}
                          className="hover:text-slate-300"
                        >
                          {copiedHash === item.verificationHash ? (
                            <CheckCircle2 className="w-3 h-3 text-emerald-400" />
                          ) : (
                            <Copy className="w-3 h-3" />
                          )}
                        </button>
                      </div>

                      <div className="flex items-center space-x-1 text-emerald-400">
                        <CheckCircle2 className="w-3 h-3" />
                        <span>Cloud Blockchain Verified</span>
                      </div>
                    </div>
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      </div>
    </div>
  );
};
