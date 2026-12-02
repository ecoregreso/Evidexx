import { vaultSession, vaultMediaUrl } from './vaultSession';
import { AppSettings, EvidenceRecord, LedgerBlock, TranscriptItem } from '../types/evidence';
import { GENESIS_PREVIOUS_HASH, createLedgerBlock } from './cryptoLedger';

const DB_NAME = 'VeriVaultDB';
const DB_VERSION = 3;

export interface EmergencyDraft {
  id: string;
  startedAt: number;
  mimeType: string;
  transcript: TranscriptItem[];
}

export interface LiveChunkEntry {
  sessionId: string;
  chunkIndex: number;
  blob: Blob;
  timestamp: number;
}

const DEFAULT_SETTINGS: AppSettings = {
  pinCode: '',
  pinConfigured: false,
  mfaEnabled: false,
  autoLockMinutes: 5,
  fontSize: 'normal',
  highContrast: false,
  voiceTriggerEnabled: true,
  voiceTriggerPhrase: 'start evidence',
  simulatedHardwareTrigger: 'power_triple',
  hardwareTriggerActive: true,
  autoSyncEnabled: true,
  hapticFeedback: true,
  liveClosedCaptions: true,
  ambientSoundDetection: true,
  lockScreenRecordingEnabled: true,
  stealthBlackoutEnabled: false,
  cloudSyncEndpoint: 'https://vault-relay.verivault-secure.io/api/v1/sync'
};

class IndexedDBStorage {
  private dbPromise: Promise<IDBDatabase> | null = null;

  private getDB(): Promise<IDBDatabase> {
    if (this.dbPromise) return this.dbPromise;

    this.dbPromise = new Promise((resolve, reject) => {
      const request = indexedDB.open(DB_NAME, DB_VERSION);

      request.onupgradeneeded = (event) => {
        const db = (event.target as IDBOpenDBRequest).result;

        if (!db.objectStoreNames.contains('evidence')) {
          const evidenceStore = db.createObjectStore('evidence', { keyPath: 'id' });
          evidenceStore.createIndex('timestamp', 'timestamp', { unique: false });
        }

        if (!db.objectStoreNames.contains('live_chunks')) {
          const chunksStore = db.createObjectStore('live_chunks', {
            keyPath: ['sessionId', 'chunkIndex']
          });
          chunksStore.createIndex('sessionId', 'sessionId', { unique: false });
        }

        if (!db.objectStoreNames.contains('ledger_blocks')) {
          const ledgerStore = db.createObjectStore('ledger_blocks', { keyPath: 'index' });
          ledgerStore.createIndex('evidenceId', 'evidenceId', { unique: false });
        }

        if (!db.objectStoreNames.contains('settings')) {
          db.createObjectStore('settings', { keyPath: 'key' });
        }
        if (!db.objectStoreNames.contains('emergency_drafts')) {
          db.createObjectStore('emergency_drafts', { keyPath: 'id' });
        }
      };

      request.onsuccess = () => {
        request.result.onversionchange = () => { request.result.close(); this.dbPromise = null; };
        resolve(request.result);
      };

      request.onerror = () => {
        reject(request.error);
      };
    });

    return this.dbPromise;
  }

  async saveEmergencyDraft(draft: EmergencyDraft): Promise<void> {
    const db = await this.getDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction('emergency_drafts', 'readwrite');
      tx.objectStore('emergency_drafts').put(draft);
      tx.oncomplete = () => resolve();
      tx.onabort = () => reject(tx.error || new Error('Emergency caption transaction aborted.'));
    });
  }

  async getEmergencyDrafts(): Promise<EmergencyDraft[]> {
    const db = await this.getDB();
    return new Promise((resolve, reject) => {
      const request = db.transaction('emergency_drafts').objectStore('emergency_drafts').getAll();
      request.onsuccess = () => resolve(request.result);
      request.onerror = () => reject(request.error);
    });
  }

  async removeEmergencyDraft(id: string): Promise<void> {
    const db = await this.getDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction('emergency_drafts', 'readwrite');
      tx.objectStore('emergency_drafts').delete(id);
      tx.oncomplete = () => resolve();
      tx.onabort = () => reject(tx.error || new Error('Emergency draft transaction aborted.'));
    });
  }

  // --- Live Chunk Streaming Storage (Crash Proof) ---
  async saveLiveChunk(sessionId: string, chunkIndex: number, blob: Blob, timestamp: number): Promise<void> {
    const db = await this.getDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction('live_chunks', 'readwrite');
      const store = tx.objectStore('live_chunks');
      const request = store.put({
        sessionId,
        chunkIndex,
        blob,
        timestamp
      });
      tx.oncomplete = () => resolve();
      tx.onabort = () => reject(tx.error || new Error('Chunk transaction aborted.'));
      request.onerror = () => reject(request.error);
    });
  }

  async getLiveChunks(sessionId: string): Promise<LiveChunkEntry[]> {
    const db = await this.getDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction('live_chunks', 'readonly');
      const store = tx.objectStore('live_chunks');
      const index = store.index('sessionId');
      const request = index.getAll(sessionId);

      request.onsuccess = () => {
        const items = request.result as LiveChunkEntry[];
        items.sort((a, b) => a.chunkIndex - b.chunkIndex);
        resolve(items);
      };
      request.onerror = () => reject(request.error);
    });
  }

  async clearLiveChunks(sessionId: string): Promise<void> {
    const db = await this.getDB();
    const chunks = await this.getLiveChunks(sessionId);
    return new Promise((resolve, reject) => {
      const tx = db.transaction('live_chunks', 'readwrite');
      const store = tx.objectStore('live_chunks');
      for (const chunk of chunks) {
        store.delete([chunk.sessionId, chunk.chunkIndex]);
      }
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
  }

  // --- Evidence Records ---
  async saveEvidence(record: EvidenceRecord): Promise<void> {
    const db = await this.getDB();
    // Clone and strip transient runtime Object URLs before saving to IndexedDB
    const recordToSave = { ...record };
    delete recordToSave.videoBlobUrl;
    delete recordToSave.audioBlobUrl;

    return new Promise((resolve, reject) => {
      const tx = db.transaction('evidence', 'readwrite');
      const store = tx.objectStore('evidence');
      const request = store.put(recordToSave);
      tx.oncomplete = () => resolve();
      tx.onabort = () => reject(tx.error || new Error('Evidence transaction aborted.'));
      request.onerror = () => reject(request.error);
    });
  }

  async getAllEvidence(): Promise<EvidenceRecord[]> {
    const db = await this.getDB();
    const records = await new Promise<EvidenceRecord[]>((resolve, reject) => {
      const tx = db.transaction('evidence', 'readonly');
      const store = tx.objectStore('evidence');
      const request = store.getAll();
      request.onsuccess = () => resolve(request.result as EvidenceRecord[]);
      request.onerror = () => reject(request.error);
    });

    records.sort((a, b) => b.timestamp - a.timestamp);

    // Media URLs exist only during an authorized vault session.
    if (!vaultSession.snapshot().unlocked) return records;
    const lease = vaultSession.lease();
    // Reconstruct live blob URLs for all records
    for (const r of records) {
      vaultSession.require(lease);
      if (r.blobData) {
        try {
          r.videoBlobUrl = vaultMediaUrl(r.blobData, lease);
        } catch (e) {
          console.warn('Error creating object URL for blobData:', e);
        }
      } else {
        // Fallback: Reconstruct from live_chunks if blobData was not directly stored
        try {
          const chunks = await this.getLiveChunks(r.id);
          if (chunks.length > 0) {
            const reconstructedBlob = new Blob(chunks.map(c => c.blob), { type: r.mimeType || 'video/webm' });
            r.blobData = reconstructedBlob;
            r.videoBlobUrl = vaultMediaUrl(reconstructedBlob, lease);
            // Reconstruction never rewrites an existing evidence record.
          }
        } catch {
          // ignore
        }
      }
    }

    return records;
  }

  async getEvidenceById(id: string): Promise<EvidenceRecord | null> {
    const db = await this.getDB();
    const record = await new Promise<EvidenceRecord | null>((resolve, reject) => {
      const tx = db.transaction('evidence', 'readonly');
      const store = tx.objectStore('evidence');
      const request = store.get(id);
      request.onsuccess = () => resolve((request.result as EvidenceRecord) || null);
      request.onerror = () => reject(request.error);
    });

    if (record && vaultSession.snapshot().unlocked) {
      const lease = vaultSession.lease();
      if (record.blobData) {
        try {
          record.videoBlobUrl = vaultMediaUrl(record.blobData, lease);
        } catch (e) {
          console.warn('Error creating object URL for blobData:', e);
        }
      } else {
        try {
          const chunks = await this.getLiveChunks(record.id);
          if (chunks.length > 0) {
            const reconstructedBlob = new Blob(chunks.map(c => c.blob), { type: record.mimeType || 'video/webm' });
            record.blobData = reconstructedBlob;
            record.videoBlobUrl = vaultMediaUrl(reconstructedBlob, lease);
          }
        } catch {
          // ignore
        }
      }
    }

    return record;
  }

  async deleteEvidence(id: string): Promise<void> {
    const db = await this.getDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(['evidence', 'ledger_blocks'], 'readwrite');
      tx.objectStore('evidence').delete(id);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
  }

  // --- Tamper Detection Verification Audit Test ---
  async tamperEvidence(id: string): Promise<EvidenceRecord | null> {
    const record = await this.getEvidenceById(id);
    if (!record) return null;

    // Modify a transcript or duration without updating hash
    if (record.transcript.length > 0) {
      record.transcript[0].text = `[UNAUTHORIZED MODIFICATION] ${record.transcript[0].text}`;
    } else {
      record.duration = record.duration + 99;
    }
    record.blockchain.tampered = true;
    record.blockchain.verified = false;

    await this.saveEvidence(record);
    return record;
  }

  // --- Ledger Blocks ---
  async saveLedgerBlock(block: LedgerBlock): Promise<void> {
    const db = await this.getDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction('ledger_blocks', 'readwrite');
      const store = tx.objectStore('ledger_blocks');
      const request = store.put(block);
      tx.oncomplete = () => resolve();
      tx.onabort = () => reject(tx.error || new Error('Ledger transaction aborted.'));
      request.onerror = () => reject(request.error);
    });
  }

  async getAllLedgerBlocks(): Promise<LedgerBlock[]> {
    const db = await this.getDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction('ledger_blocks', 'readonly');
      const store = tx.objectStore('ledger_blocks');
      const request = store.getAll();
      request.onsuccess = () => {
        const blocks = request.result as LedgerBlock[];
        blocks.sort((a, b) => a.index - b.index);
        resolve(blocks);
      };
      request.onerror = () => reject(request.error);
    });
  }

  async clearAllLedgerBlocks(): Promise<void> {
    const db = await this.getDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction('ledger_blocks', 'readwrite');
      const store = tx.objectStore('ledger_blocks');
      const request = store.clear();
      request.onsuccess = () => resolve();
      request.onerror = () => reject(request.error);
    });
  }

  // --- Settings ---
  async getSettings(): Promise<AppSettings> {
    const db = await this.getDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction('settings', 'readonly');
      const store = tx.objectStore('settings');
      const request = store.get('app_config');
      request.onsuccess = () => {
        if (request.result && request.result.value) {
          const loaded = { ...DEFAULT_SETTINGS, ...request.result.value };
          resolve(loaded);
        } else {
          resolve(DEFAULT_SETTINGS);
        }
      };
      request.onerror = () => {
        reject(request.error || new Error('Vault settings could not be read. Existing data has been retained.'));
      };
    });
  }

  async saveSettings(settings: Partial<AppSettings>): Promise<AppSettings> {
    const current = await this.getSettings();
    const updated = { ...current, ...settings };
    const db = await this.getDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction('settings', 'readwrite');
      const store = tx.objectStore('settings');
      const request = store.put({ key: 'app_config', value: updated });
      request.onsuccess = () => resolve(updated);
      request.onerror = () => reject(request.error);
    });
  }

  // Initialize an empty ledger. Titles/IDs never authorize deleting evidence.
  async seedInitialDataIfEmpty(): Promise<void> {
    try {
      // Check if genesis block exists, create only if ledger is completely empty
      const blocks = await this.getAllLedgerBlocks();
      if (blocks.length === 0) {
        const genesisBlock = await createLedgerBlock(
          0,
          GENESIS_PREVIOUS_HASH,
          'GENESIS_NETWORK_NODE',
          'RECORDING_INIT',
          'VeriVault Secure Tamper-Evident Ledger Initialized',
          'GENESIS_INIT'
        );
        await this.saveLedgerBlock(genesisBlock);
      }
    } catch (e) {
      console.warn('Initial storage check note:', e);
    }
  }
}

export const dbService = new IndexedDBStorage();
