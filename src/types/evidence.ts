export interface TranscriptItem {
  id: string;
  timestamp: number;
  relativeTime: string;
  text: string;
  isAmbient?: boolean;
  speaker?: string;
  dialect?: string;
  confidence?: number;
  verificationHash?: string;
  emotion?: 'Aggressive' | 'Distressed' | 'Neutral' | 'Fearful' | 'Agitated' | 'Calm' | string;
  emotionConfidence?: number;
  sentimentExplanation?: string;
}

export interface AmbientEventItem {
  id: string;
  timestamp: number;
  relativeTime: string;
  tag: string;
  description: string;
  decibels?: number;
  frequencyHz?: number;
  verificationHash?: string;
}

export interface BookmarkItem {
  id: string;
  timestamp: number;
  relativeTime: string;
  label: string;
  severity: 'info' | 'warning' | 'critical';
}

export interface LedgerBlock {
  index: number;
  timestamp: number;
  evidenceId: string;
  eventType: 'RECORDING_INIT' | 'CHUNK_STREAMED' | 'TRANSCRIPT_APPEND' | 'BOOKMARK_LOG' | 'RECORDING_SEALED' | 'AUDIT_VERIFICATION' | 'DIALECT_ANALYSIS' | 'AMBIENT_LOG' | 'SCREEN_LOCKED' | 'SCREEN_UNLOCKED';
  payloadSummary: string;
  previousHash: string;
  currentHash: string;
  merkleLeaf?: string;
  actionType?: string;
  description?: string;
  nonce: number;
  tampered?: boolean;
  verifiedInCloud?: boolean;
}

export interface BlockchainProof {
  blockIndex: number;
  previousHash: string;
  payloadHash: string;
  merkleRoot: string;
  blockHash: string;
  validatorSignature: string;
  verified: boolean;
  tampered?: boolean;
}

export interface DeviceTelemetry {
  userAgent: string;
  networkStatus: 'online' | 'offline';
  location?: {
    latitude: number;
    longitude: number;
    accuracy: number;
  } | null;
  batteryLevel?: number | null;
}

export interface SpeakerDialectProfile {
  speaker: string;
  dialect: string;
  acousticCharacteristics: string;
  credibilityNotes?: string;
}

export interface TimelineLogItem {
  timestamp: string;
  type: 'SPEECH' | 'AMBIENT' | 'BOOKMARK' | 'BLOCKCHAIN';
  speaker?: string;
  content: string;
  dialectNotes?: string;
  verificationHash: string;
  cloudVerified?: boolean;
}

export interface ForensicIncidentReport {
  title: string;
  generatedAt: string;
  executiveSummary: string;
  speakerProfiles: SpeakerDialectProfile[];
  ambientAssessment: string;
  chronologicalLog: TimelineLogItem[];
  chainOfCustody: string;
  certification: string;
  cloudMerkleProof?: string;
}

export interface EvidenceRecord {
  id: string;
  title: string;
  timestamp: number;
  isoTimestamp: string;
  duration: number; // in seconds
  mediaType: 'video' | 'audio';
  mimeType: string;
  videoBlobUrl?: string;
  audioBlobUrl?: string;
  blobData?: Blob;
  chunksCount: number;
  totalBytes: number;
  transcript: TranscriptItem[];
  ambientEvents: AmbientEventItem[];
  bookmarks: BookmarkItem[];
  blockchain: BlockchainProof;
  deviceMetadata: DeviceTelemetry;
  syncStatus: 'synced' | 'pending' | 'syncing' | 'failed';
  cloudSynced?: boolean;
  cloudStorageKey?: string;
  lastSyncedAt?: number;
  cloudBackupReceipt?: import("../services/desktopEvidenceBackup").DesktopBackupReceipt;
  forensicReport?: ForensicIncidentReport;
}

// Data package sent from Transcriber to Chatbot
export interface TranscriberDataPackage {
  sessionId: string;
  transcripts: TranscriptItem[];
  ambientEvents: AmbientEventItem[];
  summary: string;
  modelUsed: string;
  audioDurationSeconds: number;
  voiceCommandDetected?: string;
}

export interface AppSettings {
  emergencySetup?: import('../services/emergencyCapture').EmergencySetup;
  pinCode: string;
  pinConfigured: boolean;
  mfaEnabled: boolean;
  autoLockMinutes: number;
  fontSize: 'normal' | 'large' | 'xlarge';
  highContrast: boolean;
  voiceTriggerEnabled: boolean;
  voiceTriggerPhrase: string;
  simulatedHardwareTrigger: 'power_triple' | 'volume_up_triple' | 'volume_down_triple' | 'space_triple';
  hardwareTriggerActive: boolean;
  autoSyncEnabled: boolean;
  hapticFeedback: boolean;
  liveClosedCaptions: boolean;
  ambientSoundDetection: boolean;
  lockScreenRecordingEnabled: boolean;
  stealthBlackoutEnabled: boolean;
  cloudSyncEndpoint?: string;
}
