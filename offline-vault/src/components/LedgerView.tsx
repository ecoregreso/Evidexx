import React, { useState } from 'react';
import { Database, ShieldCheck, ShieldAlert, CheckCircle2, RefreshCw, Hash, Link2 } from 'lucide-react';
import { LedgerBlock } from '../types/evidence';
import { cryptoLedger } from '../services/cryptoLedger';

interface LedgerViewProps {
  blocks: LedgerBlock[];
  onRefresh: () => void;
}

export const LedgerView: React.FC<LedgerViewProps> = ({ blocks, onRefresh }) => {
  const [isAuditing, setIsAuditing] = useState(false);
  const [auditPassed, setAuditPassed] = useState<boolean | null>(null);

  const handleAuditChain = async () => {
    setIsAuditing(true);
    let valid = true;

    for (let i = 0; i < blocks.length; i++) {
      const block = blocks[i];
      if (i > 0) {
        const prevBlock = blocks[i - 1];
        if (block.previousHash !== prevBlock.blockHash) {
          valid = false;
          break;
        }
      }
      const header = JSON.stringify({
        index: block.index,
        timestamp: block.timestamp,
        evidenceId: block.evidenceId,
        caseNumber: block.caseNumber,
        merkleRoot: block.merkleRoot,
        previousHash: block.previousHash
      });
      const expectedHash = await cryptoLedger.sha256(header);
      if (expectedHash !== block.blockHash) {
        valid = false;
        break;
      }
    }

    setAuditPassed(valid);
    setIsAuditing(false);
  };

  return (
    <div className="max-w-4xl mx-auto p-4 space-y-4">
      <div className="bg-neutral-900 border border-neutral-800 rounded-3xl p-5 shadow-xl flex flex-col sm:flex-row justify-between items-start sm:items-center gap-4">
        <div>
          <h2 className="text-xl font-bold font-mono tracking-wide text-white flex items-center space-x-2">
            <Database className="w-5 h-5 text-emerald-400" />
            <span>CRYPTOGRAPHIC LEDGER</span>
          </h2>
          <p className="text-xs text-neutral-400">Encrypted local hash-chain history; not an independently anchored or immutable custody service</p>
        </div>

        <button
          onClick={handleAuditChain}
          disabled={isAuditing || blocks.length === 0}
          className="px-4 py-2 bg-emerald-600 hover:bg-emerald-500 text-white rounded-xl text-xs font-mono font-bold flex items-center space-x-2 transition shadow-md disabled:opacity-50"
        >
          {isAuditing ? <RefreshCw className="w-4 h-4 animate-spin" /> : <ShieldCheck className="w-4 h-4" />}
          <span>{isAuditing ? 'AUDITING CHAIN...' : 'AUDIT HASH CHAIN'}</span>
        </button>
      </div>

      {auditPassed !== null && (
        <div
          className={`p-4 rounded-2xl border text-xs font-mono flex items-center space-x-3 ${
            auditPassed
              ? 'bg-emerald-950/40 border-emerald-500/30 text-emerald-300'
              : 'bg-rose-950/40 border-rose-500/30 text-rose-300'
          }`}
        >
          {auditPassed ? (
            <>
              <CheckCircle2 className="w-5 h-5 text-emerald-400 flex-shrink-0" />
              <div>
                <div className="font-bold">LOCAL BLOCK HEADER HASHES MATCH</div>
                <div>All {blocks.length} blocks sequentially linked with zero hash discrepancy.</div>
              </div>
            </>
          ) : (
            <>
              <ShieldAlert className="w-5 h-5 text-rose-400 flex-shrink-0" />
              <div>
                <div className="font-bold">CHAIN ANOMALY DETECTED</div>
                <div>Block header or previous hash linkage does not compute.</div>
              </div>
            </>
          )}
        </div>
      )}

      {blocks.length === 0 ? (
        <div className="text-center py-16 bg-neutral-900/40 border border-dashed border-neutral-800 rounded-3xl p-8">
          <Database className="w-12 h-12 text-neutral-600 mx-auto mb-3" />
          <p className="text-sm font-mono text-neutral-400">Ledger is currently empty</p>
          <p className="text-xs text-neutral-500 mt-1">Every sealed recording will automatically append a cryptographic block</p>
        </div>
      ) : (
        <div className="space-y-3">
          {blocks.map((block) => (
            <div
              key={block.index}
              className="bg-neutral-900/90 border border-neutral-800 rounded-3xl p-5 shadow-md space-y-3 font-mono text-xs"
            >
              <div className="flex justify-between items-center border-b border-neutral-800/80 pb-2">
                <div className="flex items-center space-x-2">
                  <span className="px-2.5 py-0.5 rounded-lg bg-emerald-500/10 text-emerald-400 border border-emerald-500/20 font-bold">
                    BLOCK #{block.index}
                  </span>
                  <span className="text-neutral-300 font-bold">{block.caseNumber}</span>
                </div>
                <span className="text-[10px] text-neutral-500">
                  {new Date(block.timestamp).toLocaleString()}
                </span>
              </div>

              <div className="space-y-1.5 text-[11px]">
                <div className="flex items-center space-x-2">
                  <Hash className="w-3.5 h-3.5 text-neutral-500 flex-shrink-0" />
                  <span className="text-neutral-400">Block Hash:</span>
                  <span className="text-white break-all">{block.blockHash}</span>
                </div>

                <div className="flex items-center space-x-2">
                  <Link2 className="w-3.5 h-3.5 text-neutral-500 flex-shrink-0" />
                  <span className="text-neutral-400">Previous Hash:</span>
                  <span className="text-neutral-500 break-all">{block.previousHash}</span>
                </div>

                <div className="flex items-center space-x-2">
                  <ShieldCheck className="w-3.5 h-3.5 text-emerald-500 flex-shrink-0" />
                  <span className="text-neutral-400">Merkle Root:</span>
                  <span className="text-emerald-400 break-all">{block.merkleRoot}</span>
                </div>
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
};
