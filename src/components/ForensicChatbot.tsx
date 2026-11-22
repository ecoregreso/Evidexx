import { vaultSession } from '../services/vaultSession';
import React, { useState, useEffect, useRef } from 'react';
import {
  Send,
  Sparkles,
  FileText,
  Layers,
  CloudUpload,
  Terminal,
  RefreshCw,
  ChevronDown,
  ChevronUp,
  Copy,
  Check
} from 'lucide-react';
import { audioTranscriptionService } from '../services/speechTranscription';
import { firebaseDb } from '../services/firebaseDb';
import {
  TranscriberDataPackage,
  TranscriptItem,
  AmbientEventItem,
  EvidenceRecord,
  ForensicIncidentReport
} from '../types/evidence';

interface ChatMessage {
  id: string;
  sender: 'user' | 'gemini';
  role: 'user' | 'model';
  content: string;
  timestamp: number;
  detectedCommand?: { action: string; payload?: any } | null;
}

interface ForensicChatbotProps {
  activeEvidenceRecord: EvidenceRecord | null;
  evidenceList?: EvidenceRecord[];
  onSelectEvidenceRecord?: (record: EvidenceRecord) => void;
  onExecuteCommand: (action: string, payload?: any) => void;
  onOpenTimeline: () => void;
  onOpenReport: (report: ForensicIncidentReport) => void;
  conversationId?: string;
  onUpdateEvidenceRecord?: (updatedRecord: EvidenceRecord) => void;
  incomingTranscriberPackage?: TranscriberDataPackage | null;
}

export const ForensicChatbot: React.FC<ForensicChatbotProps> = ({
  activeEvidenceRecord,
  evidenceList = [],
  onSelectEvidenceRecord,
  onExecuteCommand,
  onOpenTimeline,
  onOpenReport,
  conversationId = 'default-forensic-session',
  incomingTranscriberPackage
}) => {
  const [messages, setMessages] = useState<ChatMessage[]>([
    {
      id: 'init-msg-1',
      sender: 'gemini',
      role: 'model',
      content:
        'Select an evidence record below or ask a question to summarize transcripts, review chronology, or compile an incident report.',
      timestamp: Date.now()
    }
  ]);
  const [inputText, setInputText] = useState('');
  const [isLoading, setIsLoading] = useState(false);
  const [latestTranscriberData, setLatestTranscriberData] = useState<TranscriberDataPackage | null>(null);
  const [showTranscriptDrawer, setShowTranscriptDrawer] = useState(false);
  const [copiedTranscript, setCopiedTranscript] = useState(false);

  const scrollRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (scrollRef.current) {
      scrollRef.current.scrollTop = scrollRef.current.scrollHeight;
    }
  }, [messages, isLoading]);

  // Ingest incoming live transcriber packages from TranscriberStudio
  const lastProcessedPkgIdRef = useRef<string>('');
  useEffect(() => {
    if (incomingTranscriberPackage && incomingTranscriberPackage.sessionId !== lastProcessedPkgIdRef.current) {
      lastProcessedPkgIdRef.current = incomingTranscriberPackage.sessionId;
      setLatestTranscriberData(incomingTranscriberPackage);
      setMessages((prev) => [
        ...prev,
        {
          id: `pkg-${Date.now()}`,
          sender: 'gemini',
          role: 'model',
          content: `Loaded live audio transcript (${incomingTranscriberPackage.transcripts.length} utterances, ${incomingTranscriberPackage.ambientEvents.length} ambient cues).`,
          timestamp: Date.now()
        }
      ]);
    }
  }, [incomingTranscriberPackage]);

  // Load chat history from Cloud Firestore if available
  useEffect(() => {
    const loadHistory = async () => {
      const lease = vaultSession.lease();
      const cloudMsgs = await firebaseDb.loadChatMessages(conversationId);
      vaultSession.require(lease);
      if (cloudMsgs && cloudMsgs.length > 0) {
        setMessages(
          cloudMsgs.map((m) => ({
            id: m.id,
            sender: m.sender,
            role: m.role,
            content: m.content,
            timestamp: m.timestamp,
            detectedCommand: m.voiceCommand ? { action: m.voiceCommand } : null
          }))
        );
      }
    };
    void loadHistory();
  }, [conversationId]);

  // Subscribe to live transcriber stream
  useEffect(() => {
    const unsubscribe = audioTranscriptionService.subscribeChatbot((data: TranscriberDataPackage) => {
      setLatestTranscriberData(data);
      setMessages((prev) => [
        ...prev,
        {
          id: `pkg-${Date.now()}`,
          sender: 'gemini',
          role: 'model',
          content: `Received live transcript update (${data.transcripts.length} utterances, ${data.audioDurationSeconds}s).`,
          timestamp: Date.now()
        }
      ]);

      if (data.voiceCommandDetected) {
        handleExecuteVoiceCommandText(data.voiceCommandDetected);
      }
    });

    return () => {
      unsubscribe();
    };
  }, []);

  const currentTranscripts: TranscriptItem[] =
    activeEvidenceRecord?.transcript && activeEvidenceRecord.transcript.length > 0
      ? activeEvidenceRecord.transcript
      : latestTranscriberData?.transcripts || [];

  const currentAmbient: AmbientEventItem[] =
    activeEvidenceRecord?.ambientEvents && activeEvidenceRecord.ambientEvents.length > 0
      ? activeEvidenceRecord.ambientEvents
      : latestTranscriberData?.ambientEvents || [];

  const handleCopyTranscripts = () => {
    if (currentTranscripts.length === 0) return;
    const text = currentTranscripts
      .map((t) => `[${t.relativeTime || '00:00'}] ${t.speaker || 'Speaker'}: "${t.text}"`)
      .join('\n');
    void navigator.clipboard.writeText(text);
    setCopiedTranscript(true);
    setTimeout(() => setCopiedTranscript(false), 2000);
  };

  const handleSendMessage = async (textToSend?: string, taskType: 'command' | 'general' | 'complex' = 'general') => {
    const lease = vaultSession.lease();
    const text = (textToSend || inputText).trim();
    if (!text || isLoading) return;

    const userMessage: ChatMessage = {
      id: `msg-user-${Date.now()}`,
      sender: 'user',
      role: 'user',
      content: text,
      timestamp: Date.now()
    };

    setMessages((prev) => [...prev, userMessage]);
    if (!textToSend) setInputText('');
    setIsLoading(true);

    firebaseDb.saveChatMessage({
      id: userMessage.id,
      conversationId,
      sender: 'user',
      role: 'user',
      content: text,
      timestamp: userMessage.timestamp
    });

    try {
      const response = await fetch('/api/chat', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          messages: messages.concat(userMessage).map((m) => ({
            role: m.role,
            content: m.content
          })),
          taskType,
          transcriptionContext: latestTranscriberData,
          evidenceContext: activeEvidenceRecord
            ? {
                id: activeEvidenceRecord.id,
                duration: activeEvidenceRecord.duration,
                blockchain: activeEvidenceRecord.blockchain,
                bookmarks: activeEvidenceRecord.bookmarks
              }
            : null,
          customPrompt: text
        })
      });

      if (!response.ok) {
        const errBody = await response.json().catch(() => ({}));
        throw new Error(errBody.error || `Request failed (${response.status})`);
      }

      const data = await response.json();
      vaultSession.require(lease);

      const botMessage: ChatMessage = {
        id: `msg-bot-${Date.now()}`,
        sender: 'gemini',
        role: 'model',
        content: data.response || 'No response received.',
        timestamp: Date.now(),
        detectedCommand: data.detectedCommand
      };

      setMessages((prev) => [...prev, botMessage]);

      firebaseDb.saveChatMessage({
        id: botMessage.id,
        conversationId,
        sender: 'gemini',
        role: 'model',
        content: botMessage.content,
        timestamp: botMessage.timestamp,
        voiceCommand: data.detectedCommand?.action
      });

      if (data.detectedCommand) {
        onExecuteCommand(data.detectedCommand.action, data.detectedCommand.payload);
      }
    } catch (err: any) {
      setMessages((prev) => [
        ...prev,
        {
          id: `err-${Date.now()}`,
          sender: 'gemini',
          role: 'model',
          content: `Assistant unavailable: ${err?.message || 'Unable to reach Cloud AI server.'}`,
          timestamp: Date.now()
        }
      ]);
    } finally {
      setIsLoading(false);
    }
  };

  const handleExecuteVoiceCommandText = (cmdText: string) => {
    const lower = cmdText.toLowerCase();
    if (lower.includes('raw transcript') || lower.includes('show raw')) {
      setShowTranscriptDrawer(true);
    } else if (lower.includes('ai summary') || lower.includes('show summary') || lower.includes('summarize')) {
      void handleSendMessage('Provide a concise factual summary of this recording, key speaker statements, and notable acoustic events.', 'complex');
    } else if (lower.includes('start recording') || lower.includes('start evidence')) {
      onExecuteCommand('START_RECORDING');
    } else if (lower.includes('stop recording') || lower.includes('seal')) {
      onExecuteCommand('STOP_RECORDING');
    } else if (lower.includes('bookmark') || lower.includes('flag')) {
      onExecuteCommand('ADD_BOOKMARK', { note: 'Voice flagged event' });
    } else if (lower.includes('generate report') || lower.includes('incident report')) {
      void handleGenerateIncidentReport();
    } else if (lower.includes('timeline') || lower.includes('visual timeline')) {
      onOpenTimeline();
    } else if (lower.includes('anchor') || lower.includes('cloud')) {
      void handleAnchorToCloud();
    }
  };

  const handleGenerateIncidentReport = async () => {
    const lease = vaultSession.lease();
    if (!latestTranscriberData && (!activeEvidenceRecord || activeEvidenceRecord.transcript.length === 0)) {
      void handleSendMessage('Generate a structured forensic Incident Report based on current field evidence.', 'complex');
      return;
    }

    setIsLoading(true);
    try {
      const response = await fetch('/api/incident-report', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          evidenceRecord: activeEvidenceRecord || {
            id: latestTranscriberData?.sessionId || 'EVD-LIVE',
            isoTimestamp: new Date().toISOString(),
            duration: latestTranscriberData?.audioDurationSeconds || 15,
            totalBytes: 52400
          },
          transcripts: currentTranscripts,
          ambientEvents: currentAmbient
        })
      });

      if (!response.ok) {
        const errBody = await response.json().catch(() => ({}));
        throw new Error(errBody.error || `Incident report failed (HTTP ${response.status})`);
      }

      const data = await response.json();
      vaultSession.require(lease);
      if (data.report) {
        onOpenReport(data.report);
        setMessages((prev) => [
          ...prev,
          {
            id: `rep-${Date.now()}`,
            sender: 'gemini',
            role: 'model',
            content: `Incident Report ready: "${data.report.title}"\n\n${data.report.executiveSummary}`,
            timestamp: Date.now()
          }
        ]);
      }
    } catch (e: any) {
      setMessages((prev) => [
        ...prev,
        {
          id: `rep-err-${Date.now()}`,
          sender: 'gemini',
          role: 'model',
          content: `Incident report unavailable: ${e?.message || 'Unable to reach Cloud AI server.'}`,
          timestamp: Date.now()
        }
      ]);
    } finally {
      setIsLoading(false);
    }
  };

  const handleAnchorToCloud = async () => {
    if (!activeEvidenceRecord) {
      setMessages((prev) => [
        ...prev,
        {
          id: `cloud-${Date.now()}`,
          sender: 'gemini',
          role: 'model',
          content: 'No evidence record selected to sync.',
          timestamp: Date.now()
        }
      ]);
      return;
    }
    try {
      const success = await firebaseDb.saveEvidenceToCloud(activeEvidenceRecord);
      setMessages((prev) => [
        ...prev,
        {
          id: `cloud-${Date.now()}`,
          sender: 'gemini',
          role: 'model',
          content: success
            ? `Synced ${activeEvidenceRecord.id} to Cloud Firestore (Merkle Root: ${activeEvidenceRecord.blockchain.merkleRoot.slice(0, 16)}...).`
            : `Cloud sync queued for ${activeEvidenceRecord.id}.`,
          timestamp: Date.now()
        }
      ]);
    } catch {
      setMessages((prev) => [
        ...prev,
        {
          id: `cloud-err-${Date.now()}`,
          sender: 'gemini',
          role: 'model',
          content: 'Saved to local offline ledger. Sign in to sync with Cloud Firestore.',
          timestamp: Date.now()
        }
      ]);
    }
  };

  return (
    <div className="flex flex-col h-full bg-slate-900 overflow-hidden">
      {/* Compact Context Bar */}
      <div className="px-3.5 py-2.5 bg-slate-950/90 border-b border-slate-800 flex items-center justify-between gap-2 shrink-0">
        <div className="flex items-center gap-2 min-w-0 flex-1">
          <FileText className="w-3.5 h-3.5 text-emerald-400 shrink-0" />
          {evidenceList.length > 1 ? (
            <select
              value={activeEvidenceRecord?.id || ''}
              onChange={(e) => {
                const found = evidenceList.find((r) => r.id === e.target.value);
                if (found && onSelectEvidenceRecord) onSelectEvidenceRecord(found);
              }}
              className="bg-slate-900 border border-slate-700/80 rounded-lg px-2.5 py-1 text-xs font-mono text-slate-200 focus:outline-none focus:border-emerald-500 truncate max-w-full"
            >
              {evidenceList.map((rec) => (
                <option key={rec.id} value={rec.id}>
                  {rec.id} ({rec.duration}s • {rec.transcript?.length || 0} lines)
                </option>
              ))}
            </select>
          ) : (
            <span className="font-mono text-xs text-slate-300 truncate">
              {activeEvidenceRecord
                ? `${activeEvidenceRecord.id} (${activeEvidenceRecord.duration}s)`
                : latestTranscriberData
                ? 'Live Audio Session'
                : 'No recording selected'}
            </span>
          )}
        </div>

        <button
          type="button"
          onClick={() => setShowTranscriptDrawer((prev) => !prev)}
          className="px-2.5 py-1 rounded-lg bg-slate-900 hover:bg-slate-800 border border-slate-800 text-xs font-mono text-slate-300 flex items-center gap-1.5 transition shrink-0"
        >
          <span>Transcript ({currentTranscripts.length})</span>
          {showTranscriptDrawer ? <ChevronUp className="w-3.5 h-3.5" /> : <ChevronDown className="w-3.5 h-3.5" />}
        </button>
      </div>

      {/* Optional Collapsible Transcript Drawer (Closed by Default) */}
      {showTranscriptDrawer && (
        <div className="max-h-44 overflow-y-auto px-3.5 py-2.5 bg-slate-950 border-b border-slate-800 text-xs space-y-2 shrink-0">
          <div className="flex items-center justify-between text-[11px] font-mono text-slate-400">
            <span>Recorded Utterances</span>
            {currentTranscripts.length > 0 && (
              <button
                type="button"
                onClick={handleCopyTranscripts}
                className="flex items-center gap-1 text-slate-300 hover:text-white"
              >
                {copiedTranscript ? <Check className="w-3 h-3 text-emerald-400" /> : <Copy className="w-3 h-3" />}
                <span>{copiedTranscript ? 'Copied' : 'Copy'}</span>
              </button>
            )}
          </div>

          {currentTranscripts.length === 0 ? (
            <p className="text-slate-500 font-mono text-[11px] py-2">
              No spoken dialogue logged for this record yet.
            </p>
          ) : (
            <div className="space-y-1.5">
              {currentTranscripts.map((item, idx) => (
                <div
                  key={item.id || idx}
                  className="p-2 rounded-lg bg-slate-900/90 border border-slate-800/80 text-slate-200 leading-relaxed"
                >
                  <div className="flex items-center gap-2 text-[10px] font-mono text-slate-400 mb-0.5">
                    <span className="text-emerald-400">[{item.relativeTime || '00:00'}]</span>
                    <span className="font-semibold text-slate-300">{item.speaker || `Speaker ${idx + 1}`}</span>
                  </div>
                  <p className="text-xs text-slate-100">"{item.text}"</p>
                </div>
              ))}
            </div>
          )}
        </div>
      )}

      {/* Main Chat Conversation Thread */}
      <div ref={scrollRef} className="flex-1 overflow-y-auto p-3.5 space-y-3 text-xs">
        {messages.map((msg) => {
          const isUser = msg.sender === 'user';
          return (
            <div
              key={msg.id}
              className={`flex flex-col ${isUser ? 'items-end' : 'items-start'}`}
            >
              <div
                className={`max-w-[86%] rounded-2xl px-3.5 py-2.5 leading-relaxed ${
                  isUser
                    ? 'bg-emerald-600 text-white rounded-br-sm'
                    : 'bg-slate-800/90 border border-slate-700/70 text-slate-100 rounded-bl-sm'
                }`}
              >
                <div className="whitespace-pre-wrap">{msg.content}</div>

                {msg.detectedCommand && (
                  <div className="mt-2 pt-1.5 border-t border-slate-700/60 flex items-center gap-1.5 text-[11px] font-mono text-amber-300">
                    <Terminal className="w-3 h-3 shrink-0" />
                    <span>Executed: {msg.detectedCommand.action}</span>
                  </div>
                )}
              </div>
            </div>
          );
        })}

        {isLoading && (
          <div className="flex items-center gap-2 text-xs font-mono text-slate-400 px-2 py-1">
            <RefreshCw className="w-3.5 h-3.5 text-emerald-400 animate-spin" />
            <span>Analyzing evidence...</span>
          </div>
        )}
      </div>

      {/* Compact Quick-Action Bar */}
      <div className="px-3 py-2 bg-slate-950/70 border-t border-slate-800/80 flex items-center gap-1.5 overflow-x-auto shrink-0">
        <button
          type="button"
          onClick={() =>
            void handleSendMessage(
              'Provide a concise summary of this recording, key speaker statements, and notable events.',
              'complex'
            )
          }
          disabled={isLoading}
          className="flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg bg-slate-800/90 hover:bg-slate-800 text-slate-200 border border-slate-700/70 text-[11px] font-medium whitespace-nowrap transition disabled:opacity-50"
        >
          <Sparkles className="w-3 h-3 text-emerald-400" />
          <span>Summarize</span>
        </button>

        <button
          type="button"
          onClick={() => void handleGenerateIncidentReport()}
          disabled={isLoading}
          className="flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg bg-slate-800/90 hover:bg-slate-800 text-slate-200 border border-slate-700/70 text-[11px] font-medium whitespace-nowrap transition disabled:opacity-50"
        >
          <FileText className="w-3 h-3 text-emerald-400" />
          <span>Incident Report</span>
        </button>

        <button
          type="button"
          onClick={onOpenTimeline}
          className="flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg bg-slate-800/90 hover:bg-slate-800 text-slate-200 border border-slate-700/70 text-[11px] font-medium whitespace-nowrap transition"
        >
          <Layers className="w-3 h-3 text-emerald-400" />
          <span>Timeline</span>
        </button>

        {activeEvidenceRecord && (
          <button
            type="button"
            onClick={() => void handleAnchorToCloud()}
            className="flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg bg-slate-800/90 hover:bg-slate-800 text-slate-200 border border-slate-700/70 text-[11px] font-medium whitespace-nowrap transition"
          >
            <CloudUpload className="w-3 h-3 text-emerald-400" />
            <span>Sync Cloud</span>
          </button>
        )}
      </div>

      {/* Clean Input Row */}
      <form
        onSubmit={(e) => {
          e.preventDefault();
          void handleSendMessage();
        }}
        className="p-2.5 bg-slate-950 border-t border-slate-800 flex items-center gap-2 shrink-0"
      >
        <input
          type="text"
          value={inputText}
          onChange={(e) => setInputText(e.target.value)}
          placeholder="Ask about this recording or type a command..."
          className="flex-1 bg-slate-900 border border-slate-800 rounded-xl px-3.5 py-2 text-xs text-slate-100 placeholder-slate-500 focus:outline-none focus:border-emerald-500"
          disabled={isLoading}
        />
        <button
          type="submit"
          disabled={!inputText.trim() || isLoading}
          className="p-2 rounded-xl bg-emerald-600 hover:bg-emerald-500 disabled:opacity-40 text-white transition shrink-0"
          aria-label="Send message"
        >
          <Send className="w-4 h-4" />
        </button>
      </form>
    </div>
  );
};
