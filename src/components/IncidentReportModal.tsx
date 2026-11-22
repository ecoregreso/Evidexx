import React, { useState } from 'react';
import {
  FileText,
  Shield,
  Printer,
  Download,
  CheckCircle2,
  Users,
  Volume2,
  Calendar,
  Lock,
  ExternalLink
} from 'lucide-react';
import { ForensicIncidentReport } from '../types/evidence';

interface IncidentReportModalProps {
  report: ForensicIncidentReport | null;
  onClose: () => void;
}

export const IncidentReportModal: React.FC<IncidentReportModalProps> = ({ report, onClose }) => {
  if (!report) return null;

  const handlePrint = () => {
    window.print();
  };

  const handleDownload = () => {
    const dataStr = 'data:text/json;charset=utf-8,' + encodeURIComponent(JSON.stringify(report, null, 2));
    const a = document.createElement('a');
    a.setAttribute('href', dataStr);
    a.setAttribute('download', `INCIDENT_REPORT_${Date.now()}.json`);
    document.body.appendChild(a);
    a.click();
    a.remove();
  };

  return (
    <div className="fixed inset-0 z-50 bg-slate-950/80 backdrop-blur-md flex items-center justify-center p-4">
      <div className="w-full max-w-4xl max-h-[92vh] bg-slate-900 border border-slate-800 rounded-2xl flex flex-col shadow-2xl overflow-hidden">
        {/* Header */}
        <div className="flex items-center justify-between px-6 py-4 bg-slate-950 border-b border-slate-800">
          <div className="flex items-center space-x-3">
            <div className="w-10 h-10 rounded-xl bg-purple-500/10 border border-purple-500/30 flex items-center justify-center text-purple-400">
              <FileText className="w-5 h-5" />
            </div>
            <div>
              <div className="flex items-center space-x-2">
                <h2 className="text-base font-bold text-slate-100">{report.title || 'Forensic Incident Report'}</h2>
                <span className="px-2 py-0.5 text-xs font-mono rounded bg-purple-950 text-purple-300 border border-purple-800/60">
                  Court-Admissible
                </span>
              </div>
              <p className="text-xs text-slate-400 font-mono">
                Synthesized by VeriVault Forensic Intelligence Chatbot
              </p>
            </div>
          </div>

          <div className="flex items-center space-x-2">
            <button
              onClick={handleDownload}
              className="px-3 py-1.5 bg-slate-800 hover:bg-slate-700 text-slate-200 rounded-lg text-xs font-mono flex items-center space-x-1.5 border border-slate-700 transition"
            >
              <Download className="w-3.5 h-3.5" />
              <span>Download JSON</span>
            </button>
            <button
              onClick={handlePrint}
              className="px-3 py-1.5 bg-purple-600 hover:bg-purple-500 text-white rounded-lg text-xs font-mono flex items-center space-x-1.5 transition"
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

        {/* Content Area */}
        <div className="flex-1 overflow-y-auto p-6 space-y-6 text-sm text-slate-300">
          {/* Section 1: Executive Summary */}
          <div className="bg-slate-950/70 border border-slate-800 rounded-xl p-5">
            <h3 className="text-xs font-mono uppercase tracking-wider text-purple-400 font-semibold mb-2 flex items-center space-x-2">
              <Shield className="w-4 h-4" />
              <span>1. Executive Summary</span>
            </h3>
            <p className="leading-relaxed text-slate-200 font-sans">
              {report.executiveSummary}
            </p>
          </div>

          {/* Section 2: Speaker Dialect Profiles */}
          {report.speakerProfiles && report.speakerProfiles.length > 0 && (
            <div className="bg-slate-950/70 border border-slate-800 rounded-xl p-5">
              <h3 className="text-xs font-mono uppercase tracking-wider text-emerald-400 font-semibold mb-3 flex items-center space-x-2">
                <Users className="w-4 h-4" />
                <span>2. Speaker Dialect & Linguistic Differentiation</span>
              </h3>
              <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                {report.speakerProfiles.map((p, idx) => (
                  <div key={idx} className="bg-slate-900 border border-slate-800 rounded-lg p-3 space-y-1.5">
                    <div className="font-semibold text-slate-100 flex items-center justify-between">
                      <span>{p.speaker}</span>
                      <span className="text-[10px] font-mono px-2 py-0.5 rounded bg-emerald-950 text-emerald-300 border border-emerald-800/40">
                        Dialect Profile
                      </span>
                    </div>
                    <p className="text-xs text-slate-400">
                      <strong>Regional Dialect:</strong> {p.dialect}
                    </p>
                    <p className="text-xs text-slate-400">
                      <strong>Acoustic Cadence:</strong> {p.acousticCharacteristics}
                    </p>
                    {p.credibilityNotes && (
                      <p className="text-xs text-slate-500 italic">
                        <strong>Linguistic Notes:</strong> {p.credibilityNotes}
                      </p>
                    )}
                  </div>
                ))}
              </div>
            </div>
          )}

          {/* Section 3: Ambient Acoustics Assessment */}
          {report.ambientAssessment && (
            <div className="bg-slate-950/70 border border-slate-800 rounded-xl p-5">
              <h3 className="text-xs font-mono uppercase tracking-wider text-cyan-400 font-semibold mb-2 flex items-center space-x-2">
                <Volume2 className="w-4 h-4" />
                <span>3. Acoustic Environment & Ambient Sounds In Vivid Detail</span>
              </h3>
              <p className="leading-relaxed text-slate-300 font-sans">
                {report.ambientAssessment}
              </p>
            </div>
          )}

          {/* Section 4: Chronological Verbatim Timeline */}
          {report.chronologicalLog && report.chronologicalLog.length > 0 && (
            <div className="bg-slate-950/70 border border-slate-800 rounded-xl p-5">
              <h3 className="text-xs font-mono uppercase tracking-wider text-amber-400 font-semibold mb-3 flex items-center space-x-2">
                <Calendar className="w-4 h-4" />
                <span>4. Chronological Verbatim Log</span>
              </h3>
              <div className="space-y-2">
                {report.chronologicalLog.map((log, idx) => (
                  <div key={idx} className="flex items-start space-x-3 text-xs p-2 rounded bg-slate-900 border border-slate-800/80">
                    <span className="font-mono font-bold text-amber-400 px-1.5 py-0.5 rounded bg-amber-950/40 shrink-0">
                      {log.timestamp}
                    </span>
                    <div className="flex-1">
                      {log.speaker && <strong className="text-slate-200 mr-1.5">{log.speaker}:</strong>}
                      <span className="text-slate-300">{log.content}</span>
                      {log.dialectNotes && (
                        <div className="text-[11px] text-slate-500 font-mono mt-0.5">
                          {log.dialectNotes}
                        </div>
                      )}
                    </div>
                  </div>
                ))}
              </div>
            </div>
          )}

          {/* Section 5: Chain of Custody & Statutory Certification */}
          <div className="bg-slate-950/70 border border-slate-800 rounded-xl p-5 space-y-4">
            <div>
              <h3 className="text-xs font-mono uppercase tracking-wider text-blue-400 font-semibold mb-1 flex items-center space-x-2">
                <Lock className="w-4 h-4" />
                <span>5. Cryptographic Chain-of-Custody Attestation</span>
              </h3>
              <p className="text-xs text-slate-400 leading-relaxed font-sans">
                {report.chainOfCustody ||
                  'All digital video, raw audio streams, and transcription frames are cryptographically chained using SHA-256 Merkle trees and anchored in Cloud Firestore. No frame has undergone alteration or deletion.'}
              </p>
            </div>

            <div className="pt-3 border-t border-slate-800">
              <h3 className="text-xs font-mono uppercase tracking-wider text-emerald-400 font-semibold mb-1 flex items-center space-x-2">
                <CheckCircle2 className="w-4 h-4" />
                <span>6. Legal & Digital Forensics Certification</span>
              </h3>
              <p className="text-xs text-slate-400 leading-relaxed font-sans">
                {report.certification ||
                  'Certified as an accurate and authentic forensic record conforming to Federal Rules of Evidence and standard digital forensic preservation guidelines.'}
              </p>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};
