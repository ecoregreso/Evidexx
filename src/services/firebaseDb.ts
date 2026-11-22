import {
  doc,
  setDoc,
  getDoc,
  getDocFromServer,
  collection,
  getDocs,
  query,
  orderBy,
  limit,
  serverTimestamp
} from 'firebase/firestore';
import { db, auth, app, OperationType, handleFirestoreError } from '../lib/firebase';
import { getStorage, ref, uploadBytes, getMetadata } from 'firebase/storage';
import { readCloudObject } from './cloudObjectRead';
import { confirmDesktopBackup, type DesktopBackupReceipt } from './desktopEvidenceBackup';
import { EvidenceRecord, LedgerBlock } from '../types/evidence';

export interface CloudBlockchainBlock {
  blockIndex: number;
  previousHash: string;
  currentHash: string;
  evidenceId: string;
  userId: string;
  actionType: string;
  description: string;
  timestamp: number;
  nonce: number;
  verifiedInCloud: boolean;
  cloudAnchoredAt?: any;
}

export interface ChatMessageRecord {
  id: string;
  conversationId: string;
  sender: 'user' | 'gemini';
  role: 'user' | 'model';
  content: string;
  timestamp: number;
  voiceCommand?: string;
  metadata?: any;
}

export class FirebaseDatabaseService {
  private getUserId(): string | null {
    const user = auth.currentUser;
    if (!user || user.isAnonymous) return null;
    return user.uid;
  }

  // Anchor a single cryptographic blockchain block directly into Cloud Firestore
  public async anchorBlockToCloud(block: LedgerBlock): Promise<boolean> {
    const uid = this.getUserId();
    if (!uid) return false;
    const path = `users/${uid}/evidence/${block.evidenceId || 'GLOBAL'}/blocks/block-${block.index}`;
    try {
      const blockDocRef = doc(
        db,
        'users',
        uid,
        'evidence',
        block.evidenceId || 'GLOBAL',
        'blocks',
        `block-${block.index}`
      );

      const cloudBlock: CloudBlockchainBlock = {
        blockIndex: block.index,
        previousHash: block.previousHash,
        currentHash: block.currentHash,
        evidenceId: block.evidenceId || 'GLOBAL',
        userId: uid,
        actionType: block.actionType || block.eventType || 'EVIDENCE_EVENT',
        description: block.description || block.payloadSummary || 'Ledger event',
        timestamp: block.timestamp,
        nonce: block.nonce,
        verifiedInCloud: true,
        cloudAnchoredAt: serverTimestamp()
      };

      await setDoc(blockDocRef, cloudBlock, { merge: true });
      return true;
    } catch (err) {
      handleFirestoreError(err, OperationType.WRITE, path);
    }
  }

  // Retrieve cloud blockchain blocks for evidence
  public async getCloudBlocks(evidenceId: string): Promise<CloudBlockchainBlock[]> {
    const uid = this.getUserId();
    if (!uid) return [];
    const path = `users/${uid}/evidence/${evidenceId}/blocks`;
    try {
      const blocksColRef = collection(db, 'users', uid, 'evidence', evidenceId, 'blocks');
      const q = query(blocksColRef, orderBy('blockIndex', 'asc'), limit(100));
      const snap = await getDocs(q);
      return snap.docs.map((d) => d.data() as CloudBlockchainBlock);
    } catch (err) {
      handleFirestoreError(err, OperationType.LIST, path);
    }
  }

  public async backupEvidence(record: EvidenceRecord, requireCurrent: () => void): Promise<DesktopBackupReceipt> {
    const storage = getStorage(app);
    return confirmDesktopBackup(record, {
      owner: () => auth.currentUser && !auth.currentUser.isAnonymous ? auth.currentUser.uid : undefined,
      put: async (key, bytes, hash) => {
        requireCurrent(); const target = ref(storage, key);
        try { await getMetadata(target); }
        catch (e: any) { if (e.code !== 'storage/object-not-found') throw e; requireCurrent(); await uploadBytes(target, bytes, { contentType: 'application/zip', customMetadata: { sha256: hash } }); }
      },
      read: (key, max) => readCloudObject(key, max),
      publish: async (source, receipt) => {
        requireCurrent();
        if (!await this.saveEvidenceToCloud({ ...source, cloudSynced: true, cloudStorageKey: receipt.storageKey, cloudBackupReceipt: receipt })) return false;
        requireCurrent(); const saved = await getDocFromServer(doc(db, 'users', receipt.owner, 'evidence', source.id)); requireCurrent();
        return saved.exists() && saved.data().cloudStorageKey === receipt.storageKey && saved.data().cloudBackupReceipt?.packageSha256 === receipt.packageSha256 && saved.data().cloudSynced === true;
      }
    }, requireCurrent);
  }

  // Persist Evidence Record to Cloud Firestore
  public async saveEvidenceToCloud(record: EvidenceRecord): Promise<boolean> {
    const uid = this.getUserId();
    if (!uid) return false;
    const path = `users/${uid}/evidence/${record.id}`;
    try {
      const evidenceDocRef = doc(db, 'users', uid, 'evidence', record.id);

      // Serialize without raw binary Blob
      const serializableData = {
        id: record.id,
        userId: uid,
        title: record.title,
        timestamp: record.timestamp,
        isoTimestamp: record.isoTimestamp,
        duration: record.duration,
        mediaType: record.mediaType,
        mimeType: record.mimeType,
        chunksCount: record.chunksCount,
        totalBytes: record.totalBytes,
        cloudSynced: record.cloudSynced === true && !!record.cloudBackupReceipt,
        cloudStorageKey: record.cloudBackupReceipt?.storageKey || '',
        cloudBackupReceipt: record.cloudBackupReceipt || null,
        blockchain: record.blockchain,
        transcript: record.transcript || [],
        ambientEvents: record.ambientEvents || [],
        bookmarks: record.bookmarks || [],
        deviceMetadata: record.deviceMetadata,
        forensicReport: record.forensicReport || null,
        updatedAt: Date.now()
      };

      await setDoc(evidenceDocRef, serializableData, { merge: true });

      // Anchor genesis block & latest block to cloud
      if (record.blockchain?.blockHash) {
        await this.anchorBlockToCloud({
          index: 0,
          timestamp: record.timestamp,
          previousHash: 'GENESIS_CLOUD_ANCHOR',
          currentHash: record.blockchain.blockHash,
          evidenceId: record.id,
          eventType: 'RECORDING_SEALED',
          payloadSummary: `Sealed evidence ${record.id} with ${record.transcript.length} transcripts and ${record.ambientEvents.length} ambient events.`,
          actionType: 'FINAL_EVIDENCE_SEALED',
          description: `Sealed evidence ${record.id} with ${record.transcript.length} transcripts and ${record.ambientEvents.length} ambient events.`,
          nonce: 0
        });
      }

      return true;
    } catch (err) {
      handleFirestoreError(err, OperationType.WRITE, path);
    }
  }

  // Save chat message to Cloud Firestore
  public async saveChatMessage(msg: ChatMessageRecord): Promise<void> {
    const uid = this.getUserId();
    if (!uid) return;
    const path = `users/${uid}/conversations/${msg.conversationId}/messages/${msg.id}`;
    try {
      const msgRef = doc(
        db,
        'users',
        uid,
        'conversations',
        msg.conversationId,
        'messages',
        msg.id
      );
      await setDoc(msgRef, {
        ...msg,
        cloudTimestamp: serverTimestamp()
      });
    } catch (err) {
      console.warn('Failed to save chat message to Firestore:', path, err);
    }
  }

  // Load chat messages for a conversation
  public async loadChatMessages(conversationId: string): Promise<ChatMessageRecord[]> {
    const uid = this.getUserId();
    if (!uid) return [];
    const path = `users/${uid}/conversations/${conversationId}/messages`;
    try {
      const colRef = collection(db, 'users', uid, 'conversations', conversationId, 'messages');
      const q = query(colRef, orderBy('timestamp', 'asc'), limit(50));
      const snap = await getDocs(q);
      return snap.docs.map((d) => d.data() as ChatMessageRecord);
    } catch (err) {
      console.warn('Failed to load chat messages from Firestore:', path, err);
      return [];
    }
  }
}

export const firebaseDb = new FirebaseDatabaseService();
