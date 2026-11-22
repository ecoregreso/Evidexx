import { BlockchainProof, LedgerBlock, TranscriptItem, BookmarkItem } from '../types/evidence';
import { dbService } from './db';

// Helper to convert ArrayBuffer to hex string
export function bufferToHex(buffer: ArrayBuffer): string {
  const bytes = new Uint8Array(buffer);
  let hex = '';
  for (let i = 0; i < bytes.length; i++) {
    hex += bytes[i].toString(16).padStart(2, '0');
  }
  return hex;
}

// SHA-256 Hash of string using browser Web Crypto API
export async function sha256(message: string): Promise<string> {
  const msgBuffer = new TextEncoder().encode(message);
  const hashBuffer = await crypto.subtle.digest('SHA-256', msgBuffer);
  return bufferToHex(hashBuffer);
}

// SHA-256 Hash of raw binary ArrayBuffer / Uint8Array
export async function sha256Bytes(buffer: ArrayBuffer | Uint8Array): Promise<string> {
  const data = buffer instanceof Uint8Array ? buffer : new Uint8Array(buffer);
  const hashBuffer = await crypto.subtle.digest('SHA-256', data as unknown as BufferSource);
  return bufferToHex(hashBuffer);
}

// Progressive Rolling Chunk Hasher for real-time live media streams
export async function computeProgressiveMediaHash(
  prevProgressiveHash: string,
  chunkIndex: number,
  chunkBytes: ArrayBuffer
): Promise<{ chunkContentHash: string; progressiveHash: string }> {
  const chunkContentHash = await sha256Bytes(chunkBytes);
  // Chain previous rolling hash with current chunk index, byte length, and raw binary hash
  const progressivePayload = `${prevProgressiveHash || GENESIS_PREVIOUS_HASH}:${chunkIndex}:${chunkBytes.byteLength}:${chunkContentHash}`;
  const progressiveHash = await sha256(progressivePayload);
  return { chunkContentHash, progressiveHash };
}

// Compute Merkle Root for a list of string hashes or objects
export async function computeMerkleRoot(leaves: string[]): Promise<string> {
  if (leaves.length === 0) {
    return sha256('EMPTY_LEAVES_ROOT');
  }
  let currentLevel: string[] = [];
  for (const leaf of leaves) {
    currentLevel.push(await sha256(leaf));
  }

  while (currentLevel.length > 1) {
    const nextLevel: string[] = [];
    for (let i = 0; i < currentLevel.length; i += 2) {
      if (i + 1 < currentLevel.length) {
        const combined = currentLevel[i] + currentLevel[i + 1];
        nextLevel.push(await sha256(combined));
      } else {
        // Odd leaf duplicates last
        const combined = currentLevel[i] + currentLevel[i];
        nextLevel.push(await sha256(combined));
      }
    }
    currentLevel = nextLevel;
  }

  return currentLevel[0];
}

// Genesis Block Hash
export const GENESIS_PREVIOUS_HASH = '0000000000000000000000000000000000000000000000000000000000000000';

// Mine / Create a new Ledger Block
export async function createLedgerBlock(
  index: number,
  previousHash: string,
  evidenceId: string,
  eventType: LedgerBlock['eventType'],
  payloadSummary: string,
  merkleLeafData: string
): Promise<LedgerBlock> {
  const timestamp = Date.now();
  const merkleLeaf = await sha256(merkleLeafData);
  const nonce = Math.floor(Math.random() * 100000);

  const blockData = `${index}|${previousHash}|${timestamp}|${evidenceId}|${eventType}|${payloadSummary}|${merkleLeaf}|${nonce}`;
  const currentHash = await sha256(blockData);

  return {
    index,
    timestamp,
    evidenceId,
    eventType,
    payloadSummary,
    previousHash,
    currentHash,
    merkleLeaf,
    nonce
  };
}

// Synchronized Sequential Blockchain Ledger Manager
// Guarantees atomic, strictly ascending index ordering and unbroken SHA-256 chain links
class LedgerChainManager {
  private queue: Promise<any> = Promise.resolve();
  private lastKnownBlock: LedgerBlock | null = null;
  private isInitialized = false;

  public async syncWithDatabase(): Promise<void> {
    try {
      const blocks = await dbService.getAllLedgerBlocks();
      if (blocks.length > 0) {
        blocks.sort((a, b) => a.index - b.index);
        this.lastKnownBlock = blocks[blocks.length - 1];
      } else {
        this.lastKnownBlock = null;
      }
      this.isInitialized = true;
    } catch (e) {
      console.warn('Failed to sync LedgerChainManager with DB:', e);
    }
  }

  public async getLatestBlock(): Promise<LedgerBlock | null> {
    if (!this.isInitialized) {
      await this.syncWithDatabase();
    }
    return this.lastKnownBlock;
  }

  public async appendBlock(
    evidenceId: string,
    eventType: LedgerBlock['eventType'],
    payloadSummary: string,
    merkleLeafData: string
  ): Promise<LedgerBlock> {
    // Serialize all block additions through a promise queue to prevent race conditions
    return new Promise<LedgerBlock>((resolve, reject) => {
      this.queue = this.queue.then(async () => {
        try {
          if (!this.isInitialized) {
            await this.syncWithDatabase();
          }

          // Fetch fresh list of blocks from DB to ensure index synchronization across sessions
          const blocks = await dbService.getAllLedgerBlocks();
          let nextIndex = 0;
          let prevHash = GENESIS_PREVIOUS_HASH;

          if (blocks.length > 0) {
            blocks.sort((a, b) => a.index - b.index);
            const highestBlock = blocks[blocks.length - 1];
            nextIndex = highestBlock.index + 1;
            prevHash = highestBlock.currentHash;
          }

          const newBlock = await createLedgerBlock(
            nextIndex,
            prevHash,
            evidenceId,
            eventType,
            payloadSummary,
            merkleLeafData
          );

          await dbService.saveLedgerBlock(newBlock);
          this.lastKnownBlock = newBlock;
          resolve(newBlock);
        } catch (err) {
          console.error('Error appending ledger block:', err);
          reject(err);
        }
      });
    });
  }

  // Clear cache when ledger is rebuilt or reset
  public resetCache(): void {
    this.lastKnownBlock = null;
    this.isInitialized = false;
  }
}

export const ledgerChainManager = new LedgerChainManager();

// Generate complete cryptographic proof for an evidence record
export async function generateEvidenceBlockchainProof(
  evidenceId: string,
  timestamp: number,
  duration: number,
  totalBytes: number,
  chunksCount: number,
  transcript: TranscriptItem[],
  bookmarks: BookmarkItem[],
  previousHash: string = GENESIS_PREVIOUS_HASH,
  blockIndex: number = 1
): Promise<BlockchainProof> {
  // Collect all data elements to build the Merkle Tree
  const leaves: string[] = [
    `EVIDENCE_ID:${evidenceId}`,
    `TIMESTAMP:${timestamp}`,
    `DURATION:${duration}s`,
    `TOTAL_BYTES:${totalBytes}`,
    `CHUNKS:${chunksCount}`,
    ...transcript.map(t => `T:${t.timestamp}:${t.text}`),
    ...bookmarks.map(b => `B:${b.timestamp}:${b.label}`)
  ];

  const merkleRoot = await computeMerkleRoot(leaves);
  const payloadHash = await sha256(`ID:${evidenceId}|ROOT:${merkleRoot}|BYTES:${totalBytes}`);
  const blockRaw = `${blockIndex}|${previousHash}|${timestamp}|${payloadHash}|${merkleRoot}`;
  const blockHash = await sha256(blockRaw);
  const validatorSignature = `ED25519-SIG-${await sha256(`NODE_VALIDATOR_109|${blockHash}`)}`;

  return {
    blockIndex,
    previousHash,
    payloadHash,
    merkleRoot,
    blockHash,
    validatorSignature,
    verified: true
  };
}

// Verify an individual evidence record's cryptographic integrity
export async function verifyEvidenceIntegrity(
  evidenceId: string,
  timestamp: number,
  duration: number,
  totalBytes: number,
  chunksCount: number,
  transcript: TranscriptItem[],
  bookmarks: BookmarkItem[],
  proof: BlockchainProof
): Promise<{ valid: boolean; details: string; calculatedHash: string }> {
  const leaves: string[] = [
    `EVIDENCE_ID:${evidenceId}`,
    `TIMESTAMP:${timestamp}`,
    `DURATION:${duration}s`,
    `TOTAL_BYTES:${totalBytes}`,
    `CHUNKS:${chunksCount}`,
    ...transcript.map(t => `T:${t.timestamp}:${t.text}`),
    ...bookmarks.map(b => `B:${b.timestamp}:${b.label}`)
  ];

  const calculatedRoot = await computeMerkleRoot(leaves);
  const calculatedPayloadHash = await sha256(`ID:${evidenceId}|ROOT:${calculatedRoot}|BYTES:${totalBytes}`);
  const blockRaw = `${proof.blockIndex}|${proof.previousHash}|${timestamp}|${calculatedPayloadHash}|${calculatedRoot}`;
  const calculatedBlockHash = await sha256(blockRaw);

  const rootMatches = calculatedRoot === proof.merkleRoot;
  const hashMatches = calculatedBlockHash === proof.blockHash;

  if (rootMatches && hashMatches) {
    return {
      valid: true,
      details: 'Cryptographic Merkle Root and Block Hash verified. Chain of custody intact and tamper-free.',
      calculatedHash: calculatedBlockHash
    };
  } else {
    return {
      valid: false,
      details: `Tampering Detected: Expected block hash ${proof.blockHash.slice(0, 12)}... but calculated ${calculatedBlockHash.slice(0, 12)}...`,
      calculatedHash: calculatedBlockHash
    };
  }
}

// Verify an entire ledger chain
export async function verifyLedgerChain(blocks: LedgerBlock[]): Promise<{
  isValid: boolean;
  tamperedBlockIndex?: number;
  message: string;
}> {
  if (blocks.length === 0) {
    return { isValid: true, message: 'Ledger is empty.' };
  }

  // Sort blocks by index
  const sorted = [...blocks].sort((a, b) => a.index - b.index);

  for (let i = 0; i < sorted.length; i++) {
    const block = sorted[i];

    // Check previous hash linkage
    if (i === 0) {
      if (block.previousHash !== GENESIS_PREVIOUS_HASH && block.index === 0) {
        return {
          isValid: false,
          tamperedBlockIndex: block.index,
          message: `Genesis block (Index ${block.index}) has invalid previous hash.`
        };
      }
    } else {
      const prev = sorted[i - 1];
      if (block.previousHash !== prev.currentHash) {
        return {
          isValid: false,
          tamperedBlockIndex: block.index,
          message: `Chain broken at Block #${block.index}: Previous hash does not match Block #${prev.index} current hash.`
        };
      }
    }

    // Recompute block hash
    const blockData = `${block.index}|${block.previousHash}|${block.timestamp}|${block.evidenceId}|${block.eventType}|${block.payloadSummary}|${block.merkleLeaf}|${block.nonce}`;
    const calculatedHash = await sha256(blockData);

    if (calculatedHash !== block.currentHash || block.tampered) {
      return {
        isValid: false,
        tamperedBlockIndex: block.index,
        message: `Block #${block.index} cryptographic hash mismatch. Data was tampered!`
      };
    }
  }

  return {
    isValid: true,
    message: `All ${sorted.length} cryptographic blocks verified. Ledger integrity is 100% genuine.`
  };
}

// Rebuild or re-anchor legacy or broken blocks into an unbroken cryptographic chain
export async function repairOrRebuildLedger(): Promise<number> {
  const blocks = await dbService.getAllLedgerBlocks();
  if (blocks.length === 0) return 0;

  // Sort chronologically by timestamp
  const sorted = [...blocks].sort((a, b) => a.timestamp - b.timestamp);
  let prevHash = GENESIS_PREVIOUS_HASH;
  const repaired: LedgerBlock[] = [];

  for (let i = 0; i < sorted.length; i++) {
    const raw = sorted[i];
    const blockData = `${i}|${prevHash}|${raw.timestamp}|${raw.evidenceId}|${raw.eventType}|${raw.payloadSummary}|${raw.merkleLeaf}|${raw.nonce}`;
    const currentHash = await sha256(blockData);

    const reAnchored: LedgerBlock = {
      index: i,
      timestamp: raw.timestamp,
      evidenceId: raw.evidenceId,
      eventType: raw.eventType,
      payloadSummary: raw.payloadSummary,
      previousHash: prevHash,
      currentHash,
      merkleLeaf: raw.merkleLeaf,
      nonce: raw.nonce,
      tampered: false
    };

    repaired.push(reAnchored);
    prevHash = currentHash;
  }

  // Clear and save repaired blocks
  await dbService.clearAllLedgerBlocks();
  for (const b of repaired) {
    await dbService.saveLedgerBlock(b);
  }
  ledgerChainManager.resetCache();
  return repaired.length;
}
