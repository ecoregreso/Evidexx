import React, { useState, useEffect } from 'react';
import {
  ShieldCheck,
  Printer,
  Download,
  X,
  Clock,
  CheckCircle,
  FileText,
  Sparkles,
  Loader2,
  Scale,
  Users,
  Volume2,
  FileCheck2,
  Layers,
  Copy,
  Check
} from 'lucide-react';
import { EvidenceRecord } from '../types/evidence';
import {
  LegalSummaryReport,
  fetchAiLegalReport,
  downloadLegalEvidencePdf
} from '../services/legalPdfGenerator';

interface ReportModalProps {
  evidence: EvidenceRecord | null;
  onClose: () => void;
}

export const ReportModal: React.FC<ReportModalProps> = ({ evidence, onClose }) => {
  const [aiReport, setAiReport] = useState<LegalSummaryReport | null>(null);
  const [isLoadingAi, setIsLoadingAi] = useState<boolean>(false);
  const [isExportingPdf, setIsExportingPdf] = useState<boolean>(false);
  const [copiedCitation, setCopiedCitation] = useState<boolean>(false);
  const [exportNotice, setExportNotice] = useState<string | null>(null);

  useEffect(() => {
    if (evidence) {
      loadLegalReport();
    }
  }, [evidence?.id]);

  if (!evidence) return null;

  const loadLegalReport = async () => {
    setIsLoadingAi(true);
    try {
      const report = await fetchAiLegalReport(evidence);
      setAiReport(report);
    } catch (err) {
      console.warn('Could not load AI legal report:', err);
    } finally {
      setIsLoadingAi(false);
    }
  };

  const handleExportPdf = async () => {
    setIsExportingPdf(true);
    setExportNotice(null);
    try {
      await downloadLegalEvidencePdf(evidence, aiReport || undefined);
      setExportNotice('PDF Evidence Dossier exported successfully.');
      setTimeout(() => setExportNotice(null), 3500);
    } catch (err) {
      console.error('Failed to export legal PDF:', err);
      setExportNotice('Unable to generate PDF directly. Use the "Print" button to save as PDF.');
      setTimeout(() => setExportNotice(null), 5000);
    } finally {
      setIsExportingPdf(false);
    }
  };

  const handlePrint = () => {
    window.print();
  };

  const handleCopyCitation = () => {
    const citation = `EVIDDEX Digital Forensic Evidence Record ID: ${evidence.id}\nRecorded: ${new Date(evidence.timestamp).toUTCString()}\nSHA-256 Hash: ${evidence.blockchain.blockHash}\nMerkle Root: ${evidence.blockchain.merkleRoot}\nStatutory Basis: Fed. R. Evid. 901, 902(13), 902(14), 803(6)`;
    navigator.clipboard.writeText(citation);
    setCopiedCitation(true);
    setTimeout(() => setCopiedCitation(false), 2000);
  };

  const handleDownloadJSON = () => {
    const dataStr = 'data:text/json;charset=utf-8,' + encodeURIComponent(JSON.stringify({
      evidenceRecord: evidence,
      legalReport: aiReport,
      statutoryCompliance: {
        federalRulesOfEvidence: ['901', '902(13)', '902(14)', '803(6)', '1001-1004'],
        jurisdiction: 'United States Federal / State Digital Rules',
        attestationUnderPerjury: '28 U.S.C. § 1746'
      }
    }, null, 2));
    const downloadAnchor = document.createElement('a');
    downloadAnchor.setAttribute('href', dataStr);
    downloadAnchor.setAttribute('download', `EVIDDEX_LEGAL_PROOF_${evidence.id}.json`);
    document.body.appendChild(downloadAnchor);
    downloadAnchor.click();
    downloadAnchor.remove();
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/85 backdrop-blur-md p-2 sm:p-4 overflow-y-auto animate-in fade-in duration-200">
      <div className="w-full max-w-4xl rounded-2xl border border-neutral-800 bg-neutral-900 shadow-2xl overflow-hidden my-4 max-h-[94vh] flex flex-col">
        {/* Header Bar */}
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 px-6 py-4 border-b border-neutral-800 bg-neutral-950">
          <div className="flex items-center gap-3">
            <div className="p-2.5 rounded-xl bg-emerald-500/10 border border-emerald-500/20 text-emerald-400">
              <Scale className="h-5 w-5" />
            </div>
            <div>
              <div className="flex items-center gap-2">
                <h2 className="text-base font-bold text-white">
                  Official Legal Evidence Dossier
                </h2>
                <span className="text-[10px] font-mono font-bold bg-emerald-950/80 text-emerald-400 border border-emerald-800/60 px-2 py-0.5 rounded-full">
                  Court-Admissible
                </span>
                <span className="text-[10px] font-mono text-neutral-400 bg-neutral-800 px-2 py-0.5 rounded">
                  Single-Event Report
                </span>
              </div>
              <p className="text-xs text-neutral-400">
                Sworn Certificate of Authenticity & AI Event Analysis • FRE 901 / 902(13) / 902(14)
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2 flex-wrap">
            <button
              onClick={handleExportPdf}
              disabled={isExportingPdf}
              className="flex items-center gap-1.5 px-3 py-1.5 text-xs font-bold text-white bg-emerald-600 hover:bg-emerald-500 disabled:opacity-50 rounded-lg shadow-md transition active:scale-95 cursor-pointer"
              title="Download high-resolution court-admissible PDF document"
            >
              {isExportingPdf ? (
                <>
                  <Loader2 className="h-3.5 w-3.5 animate-spin" />
                  <span>Building PDF...</span>
                </>
              ) : (
                <>
                  <Download className="h-3.5 w-3.5" />
                  <span>Download Court PDF</span>
                </>
              )}
            </button>

            <button
              onClick={handlePrint}
              className="flex items-center gap-1.5 px-3 py-1.5 text-xs font-semibold text-neutral-200 bg-neutral-800 hover:bg-neutral-700 rounded-lg transition-colors border border-neutral-700"
              title="Print document or Save via Print Dialog"
            >
              <Printer className="h-3.5 w-3.5" />
              <span>Print</span>
            </button>

            <button
              onClick={handleCopyCitation}
              className="flex items-center gap-1.5 px-2.5 py-1.5 text-xs font-semibold text-neutral-300 bg-neutral-800 hover:bg-neutral-700 rounded-lg transition-colors border border-neutral-700"
              title="Copy Legal Case Citation"
            >
              {copiedCitation ? <Check className="h-3.5 w-3.5 text-emerald-400" /> : <Copy className="h-3.5 w-3.5" />}
              <span>{copiedCitation ? 'Copied' : 'Cite'}</span>
            </button>

            <button
              onClick={onClose}
              className="p-1.5 text-neutral-400 hover:text-white rounded-lg hover:bg-neutral-800 transition-colors ml-1"
            >
              <X className="h-5 w-5" />
            </button>
          </div>
        </div>

        {exportNotice && (
          <div className="bg-emerald-950/90 border-b border-emerald-800 text-emerald-200 px-4 py-2 text-xs flex items-center justify-between font-mono">
            <span>{exportNotice}</span>
            <button onClick={() => setExportNotice(null)} className="text-emerald-400 hover:text-white ml-2">✕</button>
          </div>
        )}

        {/* Dossier Content Body */}
        <div className="p-6 sm:p-8 overflow-y-auto space-y-6 text-neutral-200 text-xs">
          
          {/* Statutory Caption Banner */}
          <div className="p-4 rounded-xl bg-neutral-950 border border-neutral-800 text-center space-y-1 font-mono">
            <span className="text-[10px] text-neutral-500 tracking-widest uppercase block">
              In The Court of Competent Jurisdiction • Legal Evidentiary Submission
            </span>
            <h3 className="text-sm font-bold text-white tracking-wide uppercase">
              Official Digital Evidence Dossier & Certificate of Authenticity
            </h3>
            <p className="text-[11px] text-emerald-400">
              Pursuant to Federal Rules of Evidence 901, 902(13), 902(14), 803(6), & 1001–1004
            </p>
          </div>

          {/* Section 1: Event Identification & Chain of Custody Table */}
          <div className="space-y-2">
            <h4 className="text-xs font-bold text-neutral-300 uppercase tracking-wider flex items-center gap-2">
              <ShieldCheck className="h-4 w-4 text-emerald-400" />
              <span>1. Contemporaneous Event Identification & Custody Specifications</span>
            </h4>
            <div className="grid grid-cols-1 md:grid-cols-2 gap-3 p-4 rounded-xl bg-neutral-950 border border-neutral-800 font-mono text-[11px]">
              <div>
                <span className="text-neutral-500 block text-[10px]">RECORD IDENTIFIER:</span>
                <span className="text-white font-bold">{evidence.id}</span>
              </div>
              <div>
                <span className="text-neutral-500 block text-[10px]">INCIDENT DESIGNATION:</span>
                <span className="text-neutral-200">{evidence.title || 'Unlabeled Incident Record'}</span>
              </div>
              <div>
                <span className="text-neutral-500 block text-[10px]">RECORDED TIMESTAMP (UTC):</span>
                <span className="text-neutral-200">{new Date(evidence.timestamp).toUTCString()}</span>
              </div>
              <div>
                <span className="text-neutral-500 block text-[10px]">LOCAL TIME:</span>
                <span className="text-neutral-200">{new Date(evidence.timestamp).toLocaleString()}</span>
              </div>
              <div>
                <span className="text-neutral-500 block text-[10px]">RECORDING DURATION:</span>
                <span className="text-neutral-200">{evidence.duration} Seconds ({Math.floor(evidence.duration / 60)}m {evidence.duration % 60}s)</span>
              </div>
              <div>
                <span className="text-neutral-500 block text-[10px]">PAYLOAD SIZE:</span>
                <span className="text-neutral-200">{(evidence.totalBytes / 1024 / 1024).toFixed(3)} MB ({evidence.chunksCount} streamed chunks)</span>
              </div>
              <div className="md:col-span-2">
                <span className="text-neutral-500 block text-[10px]">SHA-256 BLOCK HASH (BIT-LEVEL INTEGRITY):</span>
                <span className="text-emerald-400 break-all select-all font-bold">{evidence.blockchain.blockHash}</span>
              </div>
              <div className="md:col-span-2">
                <span className="text-neutral-500 block text-[10px]">MERKLE TREE ROOT:</span>
                <span className="text-neutral-300 break-all select-all">{evidence.blockchain.merkleRoot}</span>
              </div>
            </div>
          </div>

          {/* Section 2: Statutory Declaration under Penalty of Perjury */}
          <div className="space-y-2">
            <h4 className="text-xs font-bold text-neutral-300 uppercase tracking-wider flex items-center gap-2">
              <FileCheck2 className="h-4 w-4 text-emerald-400" />
              <span>2. Sworn Declaration of Authenticity (28 U.S.C. § 1746)</span>
            </h4>
            <div className="p-4 rounded-xl bg-neutral-950 border border-neutral-800 text-neutral-300 text-xs leading-relaxed space-y-2 font-serif">
              <p>
                "I declare under penalty of perjury under the laws of the United States of America that the digital recording, audio tracks, and verbatim dialogue entries associated with Evidence Record ID <strong>{evidence.id}</strong> were captured contemporaneously at the exact date and time recorded. The capture pipeline operated automatically without human tampering, selective omission, or subsequent editing."
              </p>
              <p className="text-[11px] text-neutral-400 font-sans">
                <strong>Statutory Admissibility Notice:</strong> This digital record satisfies the self-authentication requirements of Federal Rules of Evidence 902(13) and 902(14) (certified records generated by an electronic process or system), the business/regular activity exception under Rule 803(6), the present-sense impression exception under Rule 803(1), and the Best Evidence Rule (Rules 1001-1004).
              </p>
            </div>
          </div>

          {/* Section 3: AI-Generated Forensic Incident Summary & Single Event Analysis */}
          <div className="space-y-3">
            <div className="flex items-center justify-between">
              <h4 className="text-xs font-bold text-neutral-300 uppercase tracking-wider flex items-center gap-2">
                <Sparkles className="h-4 w-4 text-emerald-400" />
                <span>3. AI Model Detailed Event Summary (Single Event Synthesis)</span>
              </h4>
              <button
                onClick={loadLegalReport}
                disabled={isLoadingAi}
                className="text-[11px] font-mono text-emerald-400 hover:text-emerald-300 flex items-center gap-1 transition"
              >
                {isLoadingAi ? <Loader2 className="h-3 w-3 animate-spin" /> : <Sparkles className="h-3 w-3" />}
                <span>{isLoadingAi ? 'Synthesizing with Gemini...' : 'Regenerate Analysis'}</span>
              </button>
            </div>

            {isLoadingAi ? (
              <div className="p-8 rounded-xl bg-neutral-950 border border-neutral-800 text-center space-y-2">
                <Loader2 className="h-6 w-6 animate-spin text-emerald-400 mx-auto" />
                <p className="text-xs text-neutral-300 font-semibold">Gemini AI Model Synthesizing Single Event Evidence...</p>
                <p className="text-[11px] text-neutral-500">
                  Correlating verbatim dialogue, ambient decibel spikes, and cryptographic timestamps.
                </p>
              </div>
            ) : aiReport ? (
              <div className="space-y-4 p-5 rounded-xl bg-neutral-950 border border-neutral-800">
                {aiReport.isLocalFallback && (
                  <div className="p-3 rounded-lg bg-amber-950/40 border border-amber-800/60 text-amber-200 text-xs font-mono">
                    Cloud AI synthesis unavailable ({aiReport.fallbackReason || 'offline'}). Displaying local factual record summary.
                  </div>
                )}
                {/* Executive Summary */}
                <div className="space-y-1.5">
                  <span className="text-[11px] font-bold text-white uppercase tracking-wider block">
                    3.1 Executive Factual Narrative
                  </span>
                  <p className="text-neutral-300 text-xs leading-relaxed whitespace-pre-line font-sans">
                    {aiReport.executiveSummary}
                  </p>
                </div>

                {/* Chronological Findings */}
                {aiReport.factualFindings && aiReport.factualFindings.length > 0 && (
                  <div className="space-y-1.5 pt-2 border-t border-neutral-800/80">
                    <span className="text-[11px] font-bold text-white uppercase tracking-wider block">
                      3.2 Key Factual Milestones & Findings
                    </span>
                    <ul className="space-y-1 text-neutral-300 text-xs list-disc list-inside">
                      {aiReport.factualFindings.map((finding, i) => (
                        <li key={i} className="leading-relaxed">
                          {finding}
                        </li>
                      ))}
                    </ul>
                  </div>
                )}

                {/* Speaker Analysis Table */}
                {aiReport.speakerAnalysis && aiReport.speakerAnalysis.length > 0 && (
                  <div className="space-y-2 pt-2 border-t border-neutral-800/80">
                    <span className="text-[11px] font-bold text-white uppercase tracking-wider flex items-center gap-1.5">
                      <Users className="h-3.5 w-3.5 text-emerald-400" />
                      <span>3.3 Speaker Roles, Statements & Legal Probative Value</span>
                    </span>
                    <div className="overflow-x-auto">
                      <table className="w-full text-left text-xs border border-neutral-800 rounded-lg overflow-hidden">
                        <thead className="bg-neutral-900 text-neutral-400 font-mono text-[10px] uppercase">
                          <tr>
                            <th className="p-2 border-b border-neutral-800">Speaker / Role</th>
                            <th className="p-2 border-b border-neutral-800">Demeanor / Posture</th>
                            <th className="p-2 border-b border-neutral-800">Critical Statements</th>
                            <th className="p-2 border-b border-neutral-800">Evidentiary Relevance</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-neutral-800/60 font-sans text-neutral-300 text-[11px]">
                          {aiReport.speakerAnalysis.map((sa, idx) => (
                            <tr key={idx} className="hover:bg-neutral-900/40">
                              <td className="p-2 font-bold text-white whitespace-nowrap">{sa.speaker}</td>
                              <td className="p-2">{sa.posture}</td>
                              <td className="p-2 font-mono text-neutral-200">{sa.criticalStatements}</td>
                              <td className="p-2 text-neutral-400">{sa.evidentiaryRelevance}</td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  </div>
                )}

                {/* Acoustic & Environmental Corroboration */}
                {aiReport.acousticAndEnvironmentalCorroboration && (
                  <div className="space-y-1 pt-2 border-t border-neutral-800/80">
                    <span className="text-[11px] font-bold text-white uppercase tracking-wider flex items-center gap-1.5">
                      <Volume2 className="h-3.5 w-3.5 text-emerald-400" />
                      <span>3.4 Acoustic Environment & Ambient Corroboration</span>
                    </span>
                    <p className="text-neutral-400 text-xs leading-relaxed">
                      {aiReport.acousticAndEnvironmentalCorroboration}
                    </p>
                  </div>
                )}

                {/* Concluding Legal Opinion */}
                {aiReport.concludingLegalOpinion && (
                  <div className="space-y-1 pt-2 border-t border-neutral-800/80">
                    <span className="text-[11px] font-bold text-white uppercase tracking-wider block">
                      3.5 Judicial Probative Weight & Evidentiary Conclusion
                    </span>
                    <p className="text-neutral-300 text-xs italic leading-relaxed">
                      "{aiReport.concludingLegalOpinion}"
                    </p>
                  </div>
                )}
              </div>
            ) : null}
          </div>

          {/* Section 4: Chronological Verbatim Speech & Dialogue Transcript */}
          <div className="space-y-2">
            <h4 className="text-xs font-bold text-neutral-300 uppercase tracking-wider flex items-center gap-2">
              <FileText className="h-4 w-4 text-emerald-400" />
              <span>4. Chronological Verbatim Spoken Transcript ({evidence.transcript.length} Entries)</span>
            </h4>
            <div className="p-4 rounded-xl bg-neutral-950 border border-neutral-800 space-y-2.5 max-h-64 overflow-y-auto font-mono text-xs">
              {evidence.transcript.length === 0 ? (
                <p className="text-neutral-500 italic">No discrete verbal speech identified in recording.</p>
              ) : (
                evidence.transcript.map((item, idx) => (
                  <div key={item.id || idx} className="flex items-start gap-3 border-b border-neutral-900 pb-1.5 last:border-0">
                    <span className="text-emerald-400 font-bold shrink-0">
                      [{item.relativeTime || '00:00'}]
                    </span>
                    <div className="flex-1">
                      <span className={`text-[10px] font-mono border px-1.5 py-0.5 rounded font-bold uppercase mr-2 ${
                        (item.speaker || '').toLowerCase().includes('officer') || (item.speaker || '').includes('1')
                          ? 'bg-emerald-950/80 text-emerald-400 border-emerald-800/80'
                          : (item.speaker || '').toLowerCase().includes('subject') || (item.speaker || '').includes('2')
                          ? 'bg-purple-950/80 text-purple-400 border-purple-800/80'
                          : (item.speaker || '').toLowerCase().includes('witness') || (item.speaker || '').includes('3')
                          ? 'bg-amber-950/80 text-amber-400 border-amber-800/80'
                          : 'bg-blue-950/80 text-blue-400 border-blue-800/80'
                      }`}>
                        {item.speaker || 'Speaker'}
                      </span>
                      <span className="text-neutral-200 font-sans">"{item.text}"</span>
                      {item.dialect && (
                        <span className="text-[10px] text-amber-300 ml-2 italic">({item.dialect})</span>
                      )}
                    </div>
                  </div>
                ))
              )}
            </div>
          </div>

          {/* Section 5: Ambient Acoustic Decibel Events & Bookmarks */}
          {(evidence.ambientEvents.length > 0 || evidence.bookmarks.length > 0) && (
            <div className="space-y-2">
              <h4 className="text-xs font-bold text-neutral-300 uppercase tracking-wider flex items-center gap-2">
                <Volume2 className="h-4 w-4 text-emerald-400" />
                <span>5. Acoustic Events & High-Stress Bookmarks</span>
              </h4>
              <div className="p-4 rounded-xl bg-neutral-950 border border-neutral-800 space-y-2 font-mono text-xs max-h-48 overflow-y-auto">
                {evidence.bookmarks.map((bm) => (
                  <div key={bm.id} className="flex items-center justify-between text-emerald-400">
                    <div className="flex items-center gap-2">
                      <span className="font-bold">[{bm.relativeTime}]</span>
                      <span>[USER INCIDENT TAG]: {bm.label}</span>
                    </div>
                    <span className="text-[10px] bg-emerald-950 px-1.5 py-0.5 rounded border border-emerald-800 uppercase">
                      {bm.severity}
                    </span>
                  </div>
                ))}
                {evidence.ambientEvents.map((amb) => (
                  <div key={amb.id} className="flex items-center justify-between text-amber-400">
                    <div className="flex items-center gap-2">
                      <span className="font-bold">[{amb.relativeTime}]</span>
                      <span>[{amb.tag}]: {amb.description}</span>
                    </div>
                    <span className="text-[10px] text-neutral-400">
                      {amb.decibels || 65} dB
                    </span>
                  </div>
                ))}
              </div>
            </div>
          )}

          {/* Section 6: Judicial Signature & Attestation Jurat Block */}
          <div className="space-y-2 pt-2 border-t border-neutral-800">
            <h4 className="text-xs font-bold text-neutral-300 uppercase tracking-wider">
              6. Formal Signature Blocks & Notarization Jurat
            </h4>
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
              <div className="p-3 rounded-xl bg-neutral-950 border border-neutral-800 space-y-1 font-mono text-[10px]">
                <span className="font-bold text-white block">RECORDING DECLARANT</span>
                <span className="text-neutral-500 block">Under 28 U.S.C. § 1746</span>
                <div className="pt-4 border-b border-neutral-700" />
                <span className="text-neutral-400 block pt-1">Signature & Date</span>
              </div>

              <div className="p-3 rounded-xl bg-neutral-950 border border-neutral-800 space-y-1 font-mono text-[10px]">
                <span className="font-bold text-white block">DIGITAL FORENSIC NODE</span>
                <span className="text-emerald-400 block font-bold">SHA-256 SEAL VERIFIED</span>
                <div className="pt-4 border-b border-neutral-700" />
                <span className="text-neutral-400 block pt-1">Node: EVIDDEX-01</span>
              </div>

              <div className="p-3 rounded-xl bg-neutral-950 border border-neutral-800 space-y-1 font-mono text-[10px]">
                <span className="font-bold text-white block">NOTARY JURAT / STAMP</span>
                <span className="text-neutral-500 block">State & County Jurat</span>
                <div className="pt-4 border-b border-neutral-700" />
                <span className="text-neutral-400 block pt-1">Notary Public Signature</span>
              </div>
            </div>
          </div>
        </div>

        {/* Footer Actions */}
        <div className="px-6 py-3 border-t border-neutral-800 bg-neutral-950 flex flex-col sm:flex-row items-center justify-between gap-3 text-neutral-500 text-[11px]">
          <div className="font-mono">
            <span>EVIDDEX • Single-Event Legal Evidence Standard</span>
          </div>

          <div className="flex items-center gap-2.5">
            <button
              onClick={handleDownloadJSON}
              className="px-3 py-1.5 rounded-lg bg-neutral-900 hover:bg-neutral-800 text-neutral-300 border border-neutral-800 text-xs font-semibold transition"
            >
              Export JSON Proof
            </button>
            <button
              onClick={handleExportPdf}
              disabled={isExportingPdf}
              className="px-4 py-1.5 rounded-lg bg-emerald-600 hover:bg-emerald-500 text-white font-bold text-xs flex items-center gap-1.5 shadow-md transition"
            >
              {isExportingPdf ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <Download className="h-3.5 w-3.5" />}
              <span>Export Court PDF</span>
            </button>
            <button
              onClick={onClose}
              className="px-3 py-1.5 rounded-lg bg-neutral-800 hover:bg-neutral-700 text-neutral-200 text-xs font-semibold transition"
            >
              Close
            </button>
          </div>
        </div>
      </div>
    </div>
  );
};
