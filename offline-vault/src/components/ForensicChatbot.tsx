import React, { useState } from 'react';
import { Bot, Send, X, Sparkles } from 'lucide-react';
import { EvidenceRecord } from '../types/evidence';
import { vaultSession } from '../services/vaultSession';
import { cryptoLedger } from '../services/cryptoLedger';

interface ForensicChatbotProps {
  isOpen: boolean;
  onClose: () => void;
  evidenceList: EvidenceRecord[];
  selectedEvidenceId: string | null;
  onSelectEvidence: (id: string | null) => void;
}

interface ChatMessage {
  id: string;
  sender: 'user' | 'assistant';
  text: string;
  timestamp: number;
}

export const ForensicChatbot: React.FC<ForensicChatbotProps> = ({
  isOpen,
  onClose,
  evidenceList,
  selectedEvidenceId,
  onSelectEvidence
}) => {
  const [messages, setMessages] = useState<ChatMessage[]>([
    {
      id: 'm1',
      sender: 'assistant',
      text: 'Forensic Assistant initialized. Select an incident record to extract chronologies, cross-examine verbal transcripts, or audit procedural integrity.',
      timestamp: Date.now()
    }
  ]);
  const [inputText, setInputText] = useState('');
  const [isLoading, setIsLoading] = useState(false);

  if (!isOpen) return null;

  const currentRecord = evidenceList.find((e) => e.id === selectedEvidenceId);

  const handleSend = async (queryText?: string) => {
    const lease=vaultSession.lease();
    const textToSend = queryText || inputText;
    if (!textToSend.trim() || isLoading) return;

    const userMsg: ChatMessage = {
      id: 'usr-' + Date.now(),
      sender: 'user',
      text: textToSend.trim(),
      timestamp: Date.now()
    };
    setMessages((prev) => [...prev, userMsg]);
    setInputText('');
    setIsLoading(true);

    try {
      const verification = currentRecord ? await cryptoLedger.verifyRecordIntegrity(currentRecord) : null;
      vaultSession.require(lease);
      const integrity = verification?.isValid
        ? 'MEDIA AND CONTENT HASH MATCH (local verification)'
        : `UNVERIFIED: ${verification?.errors.join(' ') || 'No incident selected.'}`;
      const contextStr = currentRecord
        ? `Local integrity check: ${integrity}\nIncident Case: ${currentRecord.caseNumber}\nTitle: ${currentRecord.title}\nDuration: ${currentRecord.durationSeconds}s\nTranscripts:\n${currentRecord.transcripts.map(t => `${t.speaker}: "${t.text}"`).join('\n')}\nBookmarks:\n${currentRecord.bookmarks.map(b => `+${b.timestamp}s [${b.label}]: ${b.note}`).join('\n')}`
        : 'No specific incident selected. General forensic evidence consultation.';

      const prompt = `You are an evidence organization assistant, not an independent certifier or attorney. Never infer integrity from a seal flag or assert legal admissibility. Use the supplied local verification result, and distinguish user-provided statements from proven facts.\nContext:\n${contextStr}\n\nUser Question: ${textToSend}\nProvide an objective, structured forensic assessment.`;

      let cloudErrorReason: string | null = null;
      try {
        const response = await fetch('/api/chat', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            taskType: 'complex',
            customPrompt: prompt,
            messages: []
          })
        });
        if (!response.ok) {
          const errData = await response.json().catch(() => ({}));
          throw new Error(errData.error || `HTTP ${response.status}`);
        }
        const data = await response.json();
        vaultSession.require(lease);
        const replyText = data.response || 'Analysis completed with no findings.';
        setMessages((prev) => [
          ...prev,
          { id: 'bot-' + Date.now(), sender: 'assistant', text: replyText, timestamp: Date.now() }
        ]);
        return;
      } catch (cloudErr: any) {
        vaultSession.require(lease);
        cloudErrorReason = cloudErr?.message || 'Cloud AI server unreachable';
      }

      let replyText = '';
      if (currentRecord) {
        const prefix = `Cloud AI unavailable (${cloudErrorReason}). Displaying local record facts:\n\n`;
        if (textToSend.toLowerCase().includes('chronolog') || textToSend.toLowerCase().includes('timeline')) {
          replyText = prefix +
            `**Chronological Timeline (${currentRecord.caseNumber}):**\n\n` +
            `• **T+0s**: Recording initiated. Hardware sensors active.\n` +
            currentRecord.bookmarks.map(b => `• **T+${b.timestamp}s**: ${b.label} - ${b.note}`).join('\n') + '\n' +
            `• **T+${currentRecord.durationSeconds}s**: Capture terminated. ${integrity}.`;
        } else if (textToSend.toLowerCase().includes('transcript') || textToSend.toLowerCase().includes('statement')) {
          replyText = prefix +
            `**Verbatim Statement Extract:**\n\n` +
            (currentRecord.transcripts.length > 0
              ? currentRecord.transcripts.map(t => `• **${t.speaker}**: "${t.text}" (${Math.round(t.confidence * 100)}% confidence)`).join('\n')
              : 'No speech logs captured for this record.');
        } else {
          replyText = prefix +
            `**Forensic Assessment for ${currentRecord.caseNumber}:**\n\n` +
            `• **Integrity State**: ${integrity}\n` +
            `• **Segment Chunks**: ${currentRecord.chunks.length} recorded segments.\n` +
            `• **Telemetry Logged**: ${currentRecord.telemetry.length} spatial points recorded.\n` +
            `• **Transcript Lines**: ${currentRecord.transcripts.length} verbatim utterances cataloged.\n` +
            `• **Limits**: Local hashes do not establish independent custody, authenticity, consent, or court admissibility.`;
        }
      } else {
        replyText = `Cloud AI unavailable (${cloudErrorReason}). Please select an incident from your vault using the dropdown above to inspect local record facts.`;
      }

      setMessages((prev) => [
        ...prev,
        { id: 'bot-' + Date.now(), sender: 'assistant', text: replyText, timestamp: Date.now() }
      ]);
    } catch (err: any) {
      if(vaultSession.snapshot()!=='master')return;
      try{vaultSession.require(lease);}catch{return;}
      setMessages((prev) => [
        ...prev,
        { id: 'bot-' + Date.now(), sender: 'assistant', text: `Forensic engine error: ${err.message}`, timestamp: Date.now() }
      ]);
    } finally {
      setIsLoading(false);
    }
  };

  return (
    <div className="fixed bottom-4 right-4 z-50 w-full max-w-md bg-neutral-900 border border-neutral-800 rounded-3xl shadow-2xl overflow-hidden flex flex-col h-[560px]">
      <div className="bg-neutral-950 p-4 border-b border-neutral-800 flex items-center justify-between">
        <div className="flex items-center space-x-2">
          <div className="w-8 h-8 rounded-xl bg-teal-500/10 border border-teal-500/30 flex items-center justify-center text-teal-400">
            <Bot className="w-4 h-4" />
          </div>
          <div>
            <h3 className="text-xs font-mono font-bold text-white">FORENSIC ANALYST</h3>
            <p className="text-[10px] text-neutral-400">Legal Cross-Examination & Chronology Engine</p>
          </div>
        </div>
        <button onClick={onClose} className="text-neutral-500 hover:text-white p-1">
          <X className="w-4 h-4" />
        </button>
      </div>

      <div className="p-3 bg-neutral-900/60 border-b border-neutral-800/80">
        <select
          value={selectedEvidenceId || ''}
          onChange={(e) => onSelectEvidence(e.target.value || null)}
          className="w-full bg-neutral-950 border border-neutral-800 rounded-xl px-3 py-1.5 text-xs font-mono text-white focus:outline-none focus:border-teal-500"
        >
          <option value="">-- Select Incident for Analysis Context --</option>
          {evidenceList.map((e) => (
            <option key={e.id} value={e.id}>
              {e.caseNumber}: {e.title}
            </option>
          ))}
        </select>
      </div>

      <div className="flex-1 overflow-y-auto p-4 space-y-3 font-sans text-xs">
        {messages.map((m) => (
          <div
            key={m.id}
            className={`p-3.5 rounded-2xl max-w-[88%] leading-relaxed ${
              m.sender === 'user'
                ? 'ml-auto bg-teal-600 text-white font-medium rounded-br-sm'
                : 'mr-auto bg-neutral-950 border border-neutral-800 text-neutral-200 rounded-bl-sm whitespace-pre-wrap font-mono'
            }`}
          >
            {m.text}
          </div>
        ))}
        {isLoading && (
          <div className="bg-neutral-950 border border-neutral-800 text-teal-400 p-3 rounded-2xl text-xs font-mono inline-flex items-center space-x-2">
            <Sparkles className="w-3.5 h-3.5 animate-spin" />
            <span>Analyzing forensic records...</span>
          </div>
        )}
      </div>

      {currentRecord && (
        <div className="px-3 py-2 bg-neutral-950/60 border-t border-neutral-800/60 flex flex-wrap gap-1.5">
          <button
            onClick={() => handleSend('Generate structured chronological incident timeline')}
            className="px-2 py-1 bg-neutral-800 hover:bg-neutral-700 text-neutral-300 rounded-lg text-[10px] font-mono"
          >
            Chronology
          </button>
          <button
            onClick={() => handleSend('Extract verbatim statements and speaker quotes')}
            className="px-2 py-1 bg-neutral-800 hover:bg-neutral-700 text-neutral-300 rounded-lg text-[10px] font-mono"
          >
            Verbatim Statements
          </button>
          <button
            onClick={() => handleSend('Audit forensic integrity and legal admissibility standards')}
            className="px-2 py-1 bg-neutral-800 hover:bg-neutral-700 text-neutral-300 rounded-lg text-[10px] font-mono"
          >
            Court Admissibility
          </button>
        </div>
      )}

      <div className="p-3 bg-neutral-950 border-t border-neutral-800 flex items-center space-x-2">
        <input
          type="text"
          placeholder="Ask forensic or legal analysis question..."
          value={inputText}
          onChange={(e) => setInputText(e.target.value)}
          onKeyDown={(e) => e.key === 'Enter' && handleSend()}
          className="flex-1 bg-neutral-900 border border-neutral-800 rounded-2xl px-3.5 py-2 text-xs text-white placeholder-neutral-500 focus:outline-none focus:border-teal-500 font-sans"
        />
        <button
          onClick={() => handleSend()}
          disabled={!inputText.trim() || isLoading}
          className="p-2.5 rounded-2xl bg-teal-600 hover:bg-teal-500 text-white disabled:opacity-40 transition"
        >
          <Send className="w-4 h-4" />
        </button>
      </div>
    </div>
  );
};
