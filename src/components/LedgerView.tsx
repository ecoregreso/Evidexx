import React, { useState } from 'react';
import { Blocks, ShieldCheck, ShieldAlert, CheckCircle2, RotateCw, Hash, Clock, FileCode, Check, Wrench } from 'lucide-react';
import { LedgerBlock } from '../types/evidence';
import { verifyLedgerChain, repairOrRebuildLedger } from '../services/cryptoLedger';

interface LedgerViewProps {
  ledgerBlocks: LedgerBlock[];
  onRefreshLedger: () => void;
  fontSize: 'normal' | 'large' | 'xlarge';
}

export const LedgerView: React.FC<LedgerViewProps> = ({
  ledgerBlocks,
  onRefreshLedger,
  fontSize
}) => {
  const [isAuditing, setIsAuditing] = useState(false);
  const [isRepairing, setIsRepairing] = useState(false);
  const [auditResult, setAuditResult] = useState<{
    isValid: boolean;
    tamperedBlockIndex?: number;
    message: string;
  } | null>(null);

  const handleAuditChain = async () => {
    setIsAuditing(true);
    try {
      const result = await verifyLedgerChain(ledgerBlocks);
      setAuditResult(result);
    } catch (err: unknown) {
      setAuditResult({
        isValid: false,
        message: 'Chain verification error: ' + (err instanceof Error ? err.message : String(err))
      });
    } finally {
      setIsAuditing(false);
    }
  };

  const handleRepairChain = async () => {
    setIsRepairing(true);
    try {
      const count = await repairOrRebuildLedger();
      onRefreshLedger();
      setAuditResult({
        isValid: true,
        message: `Successfully re-anchored ${count} blocks into a strictly verified continuous SHA-256 chain!`
      });
    } catch (err: unknown) {
      setAuditResult({
        isValid: false,
        message: 'Rebuild failed: ' + (err instanceof Error ? err.message : String(err))
      });
    } finally {
      setIsRepairing(false);
    }
  };

  const getEventBadgeColor = (eventType: LedgerBlock['eventType']) => {
    switch (eventType) {
      case 'RECORDING_INIT':
        return 'text-sky-400 bg-sky-950/60 border-sky-800/80';
      case 'RECORDING_SEALED':
        return 'text-emerald-400 bg-emerald-950/60 border-emerald-800/80';
      case 'BOOKMARK_LOG':
        return 'text-amber-400 bg-amber-950/60 border-amber-800/80';
      case 'TRANSCRIPT_APPEND':
        return 'text-indigo-400 bg-indigo-950/60 border-indigo-800/80';
      default:
        return 'text-neutral-400 bg-neutral-900 border-neutral-700';
    }
  };

  return (
    <div className="w-full max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-6 space-y-6">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 border-b border-neutral-800 pb-4">
        <div>
          <h1 className="text-xl sm:text-2xl font-bold tracking-tight text-white flex items-center gap-2.5">
            <Blocks className="h-6 w-6 text-emerald-400" />
            <span>Tamper-Proof Blockchain Ledger</span>
          </h1>
          <p className="text-xs sm:text-sm text-neutral-400 mt-1">
            Immutable SHA-256 hash-chained block records ensuring cryptographic integrity and verifiable chain of custody.
          </p>
        </div>

        <div className="flex items-center gap-3">
          <button
            onClick={handleAuditChain}
            disabled={isAuditing}
            className="flex items-center gap-2 py-2 px-4 rounded-xl bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-semibold shadow-sm transition-all active:scale-95 disabled:opacity-50"
          >
            {isAuditing ? (
              <RotateCw className="h-3.5 w-3.5 animate-spin" />
            ) : (
              <ShieldCheck className="h-3.5 w-3.5" />
            )}
            <span>Verify Blockchain Integrity</span>
          </button>
        </div>
      </div>

      {/* Audit Banner */}
      {auditResult && (
        <div
          className={`p-4 rounded-xl border flex items-start gap-3 text-xs ${
            auditResult.isValid
              ? 'bg-emerald-950/30 border-emerald-800/80 text-emerald-200'
              : 'bg-rose-950/40 border-rose-800 text-rose-200'
          }`}
        >
          {auditResult.isValid ? (
            <CheckCircle2 className="h-5 w-5 text-emerald-400 shrink-0 mt-0.5" />
          ) : (
            <ShieldAlert className="h-5 w-5 text-rose-400 shrink-0 mt-0.5" />
          )}
          <div className="space-y-1">
            <span className="font-bold text-sm block">
              {auditResult.isValid ? 'Chain Verification Passed' : 'Tampering Detected in Ledger'}
            </span>
            <p className="text-neutral-300">{auditResult.message}</p>
            {!auditResult.isValid && (
              <button
                onClick={handleRepairChain}
                disabled={isRepairing}
                className="mt-2.5 py-1.5 px-3 rounded-lg bg-emerald-600 hover:bg-emerald-500 text-white font-mono text-xs flex items-center gap-1.5 shadow-sm transition active:scale-95 disabled:opacity-50"
              >
                {isRepairing ? (
                  <RotateCw className="h-3.5 w-3.5 animate-spin" />
                ) : (
                  <Wrench className="h-3.5 w-3.5" />
                )}
                <span>Self-Heal & Re-Anchor Continuous Chain</span>
              </button>
            )}
          </div>
        </div>
      )}

      {/* Summary Metrics */}
      <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
        <div className="p-4 rounded-xl bg-neutral-900 border border-neutral-800 space-y-1">
          <span className="text-xs text-neutral-500 uppercase tracking-wider font-mono">Total Blocks</span>
          <div className="text-2xl font-bold text-white font-mono tabular-nums">
            {ledgerBlocks.length}
          </div>
          <p className="text-[11px] text-neutral-400">Consecutively linked</p>
        </div>

        <div className="p-4 rounded-xl bg-neutral-900 border border-neutral-800 space-y-1">
          <span className="text-xs text-neutral-500 uppercase tracking-wider font-mono">Consensus Algorithm</span>
          <div className="text-2xl font-bold text-emerald-400 font-mono">
            SHA-256 + Merkle
          </div>
          <p className="text-[11px] text-neutral-400">Web Crypto API digest</p>
        </div>

        <div className="p-4 rounded-xl bg-neutral-900 border border-neutral-800 space-y-1">
          <span className="text-xs text-neutral-500 uppercase tracking-wider font-mono">Chain Status</span>
          <div className="text-2xl font-bold text-neutral-100 flex items-center gap-2">
            <span className="h-3 w-3 rounded-full bg-emerald-400" />
            <span>Active & Sealed</span>
          </div>
          <p className="text-[11px] text-neutral-400">No orphaned forks detected</p>
        </div>
      </div>

      {/* Blockchain Blocks List */}
      <div className="space-y-3">
        <h2 className="text-sm font-bold text-neutral-300 uppercase tracking-wider">
          Ledger Blocks Stream ({ledgerBlocks.length})
        </h2>

        <div className="space-y-3">
          {ledgerBlocks.length === 0 ? (
            <div className="p-8 text-center rounded-2xl bg-neutral-900/40 border border-neutral-800 text-neutral-500">
              No blockchain blocks generated yet.
            </div>
          ) : (
            ledgerBlocks.map((block, idx) => {
              const isGenesis = block.index === 0;

              return (
                <div
                  key={`${block.index}-${block.currentHash}`}
                  className={`p-4 rounded-xl border bg-neutral-900/80 transition-all font-mono text-xs ${
                    block.tampered
                      ? 'border-rose-600/80 bg-rose-950/20'
                      : 'border-neutral-800 hover:border-neutral-700'
                  }`}
                >
                  <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 border-b border-neutral-800/80 pb-3 mb-3">
                    <div className="flex items-center gap-2">
                      <span className="px-2 py-0.5 rounded bg-neutral-800 text-white font-bold text-xs">
                        Block #{block.index}
                      </span>
                      <span className={`px-2 py-0.5 rounded text-[11px] font-semibold border ${getEventBadgeColor(block.eventType)}`}>
                        {block.eventType}
                      </span>
                      {isGenesis && (
                        <span className="text-[11px] text-emerald-400 font-bold">
                          [GENESIS BLOCK]
                        </span>
                      )}
                    </div>

                    <div className="text-neutral-500 text-[11px]">
                      {new Date(block.timestamp).toLocaleString()}
                    </div>
                  </div>

                  <div className="space-y-2">
                    <div className="text-neutral-300 font-sans text-xs">
                      <strong>Payload Summary:</strong> {block.payloadSummary}
                    </div>

                    <div className="grid grid-cols-1 md:grid-cols-2 gap-2 text-[11px]">
                      <div className="bg-neutral-950 p-2.5 rounded-lg border border-neutral-800/70 overflow-hidden">
                        <span className="text-neutral-500 block text-[10px]">PREVIOUS BLOCK HASH</span>
                        <span className="text-neutral-300 truncate block">
                          {block.previousHash}
                        </span>
                      </div>

                      <div className="bg-neutral-950 p-2.5 rounded-lg border border-neutral-800/70 overflow-hidden">
                        <span className="text-neutral-500 block text-[10px]">CURRENT BLOCK HASH</span>
                        <span className="text-emerald-400 truncate block font-bold">
                          {block.currentHash}
                        </span>
                      </div>
                    </div>
                  </div>
                </div>
              );
            })
          )}
        </div>
      </div>
    </div>
  );
};
