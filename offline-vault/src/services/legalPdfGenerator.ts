import { jsPDF } from 'jspdf';
import autoTable from 'jspdf-autotable';
import { EvidenceRecord } from '../types/evidence';
import { vaultSession } from './vaultSession';
import { cryptoLedger } from './cryptoLedger';

export class LegalPdfGenerator {
  static async generateReport(record: EvidenceRecord): Promise<void> {
    const lease=vaultSession.lease();
    const verification=await cryptoLedger.verifyRecordIntegrity(record);vaultSession.require(lease);
    const doc = new jsPDF();
    const pageWidth = doc.internal.pageSize.getWidth();

    // Header styling
    doc.setFillColor(15, 23, 42); // slate-900
    doc.rect(0, 0, pageWidth, 40, 'F');

    doc.setTextColor(255, 255, 255);
    doc.setFontSize(20);
    doc.setFont('helvetica', 'bold');
    doc.text('EVIDDEX FORENSIC INCIDENT REPORT', 14, 20);

    doc.setFontSize(10);
    doc.setFont('helvetica', 'normal');
    doc.setTextColor(148, 163, 184); // slate-400
    doc.text(`LOCAL EVIDENCE REPORT - NOT INDEPENDENT CERTIFICATION`, 14, 28);
    doc.text(`ISSUED: ${new Date().toUTCString()}`, 14, 34);

    let y = 50;

    // Case Information Table
    doc.setTextColor(15, 23, 42);
    doc.setFontSize(13);
    doc.setFont('helvetica', 'bold');
    doc.text('1. INCIDENT SPECIFICATION', 14, y);
    y += 6;

    const caseData = [
      ['Case Identifier', record.caseNumber || 'N/A'],
      ['Incident Title', record.title],
      ['Recorded Date / Time', new Date(record.createdAt).toLocaleString()],
      ['Capture Duration', `${record.durationSeconds} seconds`],
      ['Capture Continuity', record.recovered ? `RECOVERED PARTIAL CAPTURE: ${record.interruptionReason || 'Original ending may be missing.'}` : 'Normal Stop-and-Seal; independent completeness is not attested.'],
      ['Primary Format', record.mediaType.toUpperCase()],
      ['Cryptographic Seal Status', verification.isValid ? 'MEDIA AND CONTENT HASHES MATCH' : 'UNVERIFIED / LEGACY / TAMPERED'],
      ['Location Reference', record.locationDescription || (record.telemetry.length ? 'See recorded GPS telemetry' : 'No GPS telemetry recorded')],
      ['Merkle Root', record.merkleRoot || 'N/A']
    ];

    if (record.callerNumber) {
      caseData.push(['User-labeled Contact Number', record.callerNumber]);
    }

    autoTable(doc, {
      startY: y,
      head: [['Metadata Attribute', 'Forensic Value']],
      body: caseData,
      theme: 'striped',
      headStyles: { fillColor: [15, 23, 42], textColor: 255 },
      styles: { fontSize: 9 }
    });

    y = (doc as any).lastAutoTable.finalY + 12;

    // Cryptographic Seal Verification
    doc.setFontSize(13);
    doc.setFont('helvetica', 'bold');
    doc.text('2. CRYPTOGRAPHIC INTEGRITY PROOF', 14, y);
    y += 6;

    const cryptoData = [
      ['Merkle Root Hash', record.merkleRoot || 'N/A'],
      ['Incident Master Seal', record.sealHash || 'N/A'],
      ['Segment Chunk Count', `${record.chunks.length} hashed blocks`],
      ['Telemetry Data Points', `${record.telemetry.length} GPS telemetry records`],
      ['Storage / Provenance', 'Local browser vault. No independent custody or cloud-backup attestation.']
    ];

    autoTable(doc, {
      startY: y,
      head: [['Cryptographic Item', 'Verification Value']],
      body: cryptoData,
      theme: 'grid',
      headStyles: { fillColor: [16, 185, 129], textColor: 255 },
      styles: { fontSize: 8, font: 'courier' }
    });

    y = (doc as any).lastAutoTable.finalY + 12;

    // Bookmarks & Flags
    if (record.bookmarks && record.bookmarks.length > 0) {
      if (y > 230) {
        doc.addPage();
        y = 20;
      }
      doc.setFont('helvetica', 'bold');
      doc.setFontSize(13);
      doc.text('3. INCIDENT TIMELINE BOOKMARKS & OBSERVATIONS', 14, y);
      y += 6;

      const bookmarkRows = record.bookmarks.map(b => [
        `+${b.timestamp}s`,
        b.tag || 'FLAG',
        b.label,
        b.note
      ]);

      autoTable(doc, {
        startY: y,
        head: [['Time', 'Classification', 'Event Label', 'Notes']],
        body: bookmarkRows,
        theme: 'striped',
        headStyles: { fillColor: [79, 70, 229], textColor: 255 },
        styles: { fontSize: 8 }
      });

      y = (doc as any).lastAutoTable.finalY + 12;
    }

    // Transcripts
    if (record.transcripts && record.transcripts.length > 0) {
      if (y > 220) {
        doc.addPage();
        y = 20;
      }
      doc.setFont('helvetica', 'bold');
      doc.setFontSize(13);
      doc.text('4. VERBATIM SPEECH TRANSCRIPTION LOG', 14, y);
      y += 6;

      const transcriptRows = record.transcripts.map(t => [
        t.speaker,
        `+${Math.floor(t.timestamp / 1000)}s`,
        t.text,
        `${Math.round(t.confidence * 100)}%`
      ]);

      autoTable(doc, {
        startY: y,
        head: [['Speaker', 'Offset', 'Verbatim Statement', 'Confidence']],
        body: transcriptRows,
        theme: 'striped',
        headStyles: { fillColor: [15, 23, 42], textColor: 255 },
        styles: { fontSize: 8 }
      });
    }

    // Save PDF
    vaultSession.require(lease);
    doc.save(`EVIDDEX_REPORT_${record.caseNumber || record.id}.pdf`);
  }
}
