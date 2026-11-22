export interface TelemetryData {
  timestamp: number;
  latitude: number | null;
  longitude: number | null;
  altitude: number | null;
  accuracy: number | null;
  speed: number | null;
  heading: number | null;
  accelX?: number;
  accelY?: number;
  accelZ?: number;
}

export interface IncidentBookmark {
  id: string;
  timestamp: number;
  label: string;
  note: string;
  tag?: string;
}

export interface TranscriptEntry {
  id: string;
  timestamp: number;
  speaker: string;
  text: string;
  confidence: number;
  language: string;
}

export interface EvidenceChunk {
  id: string;
  chunkIndex: number;
  hash: string;
  timestamp: number;
  size: number;
  dataUrl?: string;
}

export interface EvidenceRecord {
  sealVersion?: 2;
  captureStatus?: 'recording' | 'interrupted' | 'sealed';
  mimeType?: string;
  recovered?: boolean;
  interruptionReason?: string;
  metadataSynced?: boolean;
  id: string;
  caseNumber: string;
  title: string;
  createdAt: number;
  durationSeconds: number;
  mediaType: 'video' | 'audio' | 'call';
  mediaUrl?: string;
  audioBlobUrl?: string;
  callerNumber?: string;
  callerName?: string;
  callDirection?: 'incoming' | 'outgoing';
  consentAcknowledged?: boolean;
  chunks: EvidenceChunk[];
  bookmarks: IncidentBookmark[];
  telemetry: TelemetryData[];
  transcripts: TranscriptEntry[];
  isSealed: boolean;
  sealHash?: string;
  merkleRoot?: string;
  cloudSynced: boolean;
  cloudUrl?: string;
  notes?: string;
  locationDescription?: string;
  primarySubject?: string;
}

export interface PermissionSyncStatus {
  microphone: boolean;
  phoneState: boolean;
  accessibilityService: boolean;
  notifications: boolean;
  batteryOptimizationIgnored: boolean;
  overlayPermission: boolean;
  consentJurisdiction: 'one-party' | 'two-party';
  autoAudioDisclosure: boolean;
}

export interface LedgerBlock {
  index: number;
  timestamp: number;
  evidenceId: string;
  caseNumber: string;
  merkleRoot: string;
  previousHash: string;
  blockHash: string;
}

export interface AppSettings {
  masterPin: string;
  decoyPin: string;
  stealthModeEnabled: boolean;
  autoCloudBackup: boolean;
  transcriptionLanguage: 'en' | 'es' | 'auto';
  biometricEnabled: boolean;
}

export interface ForensicIncidentReport {
  id: string;
  evidenceId: string;
  generatedAt: number;
  executiveSummary: string;
  chronology: { time: string; event: string }[];
  keyStatements: { speaker: string; quote: string; relevance: string }[];
  telemetryVerification: string;
  integritySealAudit: string;
  recommendations: string[];
}
