/** Native call context lives in an existing version-2 sealed metadata field. */
export const CALL_CAPTURE_PREFIX = 'EVIDDEX_CALL_V1\n';
export const CALL_CAPTURE_MODE = 'MICROPHONE_SPEAKERPHONE';
export interface CallCaptureMetadata {
  callerName: string;
  callerNumber: string;
  direction: 'INCOMING' | 'OUTGOING' | 'UNKNOWN';
  consentAffirmed: true;
  noticeRequested: boolean;
  consentAffirmedAtMs: number;
  captureMode: typeof CALL_CAPTURE_MODE;
}
const keys = ['callerName', 'callerNumber', 'direction', 'consentAffirmed', 'noticeRequested', 'consentAffirmedAtMs', 'captureMode'].sort();
const unsupportedCharacter = /[\u0000-\u001f\u007f-\u009f\u2028-\u202e\u2066-\u2069]/;

/** Legacy subject text and malformed or future versions remain uninterpreted. */
export function parseCallCaptureMetadata(raw: unknown): CallCaptureMetadata | null {
  if (typeof raw !== 'string' || !raw.startsWith(CALL_CAPTURE_PREFIX) || raw.length > 4096) return null;
  try {
    const value: unknown = JSON.parse(raw.slice(CALL_CAPTURE_PREFIX.length));
    if (!value || typeof value !== 'object' || Array.isArray(value)) return null;
    const m = value as Record<string, unknown>;
    const present = Object.keys(m).sort();
    if (present.length !== keys.length || present.some((key, index) => key !== keys[index])) return null;
    if (typeof m.callerName !== 'string' || m.callerName.length > 200 || unsupportedCharacter.test(m.callerName)) return null;
    if (typeof m.callerNumber !== 'string' || m.callerNumber.length > 64 || unsupportedCharacter.test(m.callerNumber)) return null;
    if (m.direction !== 'INCOMING' && m.direction !== 'OUTGOING' && m.direction !== 'UNKNOWN') return null;
    if (m.captureMode !== CALL_CAPTURE_MODE || m.consentAffirmed !== true || typeof m.noticeRequested !== 'boolean') return null;
    if (typeof m.consentAffirmedAtMs !== 'number' || !Number.isSafeInteger(m.consentAffirmedAtMs) || m.consentAffirmedAtMs < 0) return null;
    return m as unknown as CallCaptureMetadata;
  } catch { return null; }
}
