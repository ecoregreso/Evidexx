import { EvidenceChunk, EvidenceRecord, LedgerBlock } from '../types/evidence';

function canonical(value: any): any {
  if(Array.isArray(value))return value.map(canonical);
  if(value && typeof value==='object')return Object.fromEntries(Object.keys(value).sort().filter(k=>value[k]!==undefined).map(k=>[k,canonical(value[k])]));
  return value;
}

export class CryptoLedgerService {
  async sha256(data: string | ArrayBuffer): Promise<string> {
    const encoder = new TextEncoder();
    const buffer = typeof data === 'string' ? encoder.encode(data) : data;
    const hashBuffer = await crypto.subtle.digest('SHA-256', buffer);
    const hashArray = Array.from(new Uint8Array(hashBuffer));
    return hashArray.map(b => b.toString(16).padStart(2, '0')).join('');
  }

  async sha256Blob(blob: Blob): Promise<string> {
    const arrayBuffer = await blob.arrayBuffer();
    return this.sha256(arrayBuffer);
  }

  async computeMerkleRoot(hashes: string[]): Promise<string> {
    if (hashes.length === 0) {
      return this.sha256('EMPTY_LEAF_SET');
    }
    let currentLevel = [...hashes];

    while (currentLevel.length > 1) {
      const nextLevel: string[] = [];
      for (let i = 0; i < currentLevel.length; i += 2) {
        if (i + 1 < currentLevel.length) {
          const combined = currentLevel[i] + currentLevel[i + 1];
          nextLevel.push(await this.sha256(combined));
        } else {
          const combined = currentLevel[i] + currentLevel[i];
          nextLevel.push(await this.sha256(combined));
        }
      }
      currentLevel = nextLevel;
    }

    return currentLevel[0];
  }

  async generateSeal(record: EvidenceRecord): Promise<{ merkleRoot: string; sealHash: string }> {
    const chunkHashes = record.chunks.map(c => c.hash);
    const merkleRoot = await this.computeMerkleRoot(chunkHashes);

    if(record.sealVersion===2) {
      const {sealHash:_,merkleRoot:__,mediaUrl:___,audioBlobUrl:____,cloudSynced:_____,metadataSynced:______,cloudUrl:_______,...payload}=record;
      return {merkleRoot,sealHash:await this.sha256(JSON.stringify(canonical({version:2,payload,merkleRoot})))};
    }

    const sealPayload = JSON.stringify({
      id: record.id,
      caseNumber: record.caseNumber,
      createdAt: record.createdAt,
      duration: record.durationSeconds,
      mediaType: record.mediaType,
      merkleRoot,
      chunkCount: record.chunks.length,
      bookmarkCount: record.bookmarks.length,
      transcriptLines: record.transcripts.length,
      callerNumber: record.callerNumber || null
    });

    const sealHash = await this.sha256(sealPayload);
    return { merkleRoot, sealHash };
  }

  async verifyRecordIntegrity(record: EvidenceRecord, loadChunk?: (index:number)=>Promise<Blob>): Promise<{
    isValid: boolean;
    merkleMatches: boolean;
    sealMatches: boolean;
    errors: string[];
  }> {
    const errors: string[] = [];

    if(record.sealVersion!==2)return {isValid:false,merkleMatches:false,sealMatches:false,errors:['Legacy seal retained; full media/content verification is unavailable.']};
    if(!record.chunks.length)errors.push('Recording has no media chunks.');
    const read=loadChunk || (async(index:number)=>(await import('./db')).dbService.readChunk(record.id,index));
    for(let i=0;i<record.chunks.length;i++) {
      const chunk=record.chunks[i];
      if(chunk.chunkIndex!==i || chunk.size<=0)errors.push(`Invalid chunk order or size at ${i}.`);
      try {const bytes=await read(i);if(bytes.size!==chunk.size || await this.sha256Blob(bytes)!==chunk.hash)errors.push(`Media chunk ${i} failed verification.`);}catch{errors.push(`Media chunk ${i} is missing or unreadable.`);}
    }

    if (!record.isSealed || !record.merkleRoot || !record.sealHash) {
      return {
        isValid: false,
        merkleMatches: false,
        sealMatches: false,
        errors: ['Record has not been cryptographically sealed.']
      };
    }

    const chunkHashes = record.chunks.map(c => c.hash);
    const recomputedMerkle = await this.computeMerkleRoot(chunkHashes);
    const merkleMatches = recomputedMerkle === record.merkleRoot;

    if (!merkleMatches) {
      errors.push('Merkle tree verification failed: chunk hashes do not match root.');
    }

    const { sealHash: recomputedSeal } = await this.generateSeal(record);
    const sealMatches = recomputedSeal === record.sealHash;

    if (!sealMatches) {
      errors.push('Digital seal mismatch: metadata or count variance detected.');
    }

    return {
      isValid: merkleMatches && sealMatches && errors.length===0,
      merkleMatches,
      sealMatches,
      errors
    };
  }

  async createLedgerBlock(
    previousBlock: LedgerBlock | null,
    evidence: EvidenceRecord
  ): Promise<LedgerBlock> {
    const index = previousBlock ? previousBlock.index + 1 : 1;
    const previousHash = previousBlock ? previousBlock.blockHash : '0000000000000000000000000000000000000000000000000000000000000000';
    const timestamp = Date.now();
    const merkleRoot = evidence.merkleRoot || (await this.generateSeal(evidence)).merkleRoot;

    const blockHeader = JSON.stringify({
      index,
      timestamp,
      evidenceId: evidence.id,
      caseNumber: evidence.caseNumber,
      merkleRoot,
      previousHash
    });

    const blockHash = await this.sha256(blockHeader);

    return {
      index,
      timestamp,
      evidenceId: evidence.id,
      caseNumber: evidence.caseNumber,
      merkleRoot,
      previousHash,
      blockHash
    };
  }
}

export const cryptoLedger = new CryptoLedgerService();
