export type EmergencyGesture = 'card' | 'double-tap' | 'triple-tap';
export interface EmergencySetup {
  gesture: EmergencyGesture;
  callerName: string;
  phrase: string;
  messageTemplate?: string;
}
export const defaultEmergencySetup: EmergencySetup = { gesture: 'card', callerName: '', phrase: '' };
export const defaultDispatcherMessage = 'I need police. I’m in danger and I can’t speak safely.';
export const maxDispatcherMessageLength = 600;
export type EmergencyRequest = { id: string; profile: EmergencySetup };

export function tapGesture(required: number) {
  let taps = 0;
  let first = 0;
  return (now: number) => {
    if (!taps || now - first > 650 || now < first) { first = now; taps = 0; }
    taps++;
    if (taps < required) return false;
    taps = 0;
    return true;
  };
}

const words = (value: string) => value.normalize('NFKC').toLowerCase().match(/[\p{L}\p{M}\p{N}]+/gu) ?? [];

export function emergencyPhraseMatches(text: string, phrase: string): boolean {
  const target = words(phrase);
  const heard = words(text);
  return target.length > 0 && heard.some((_, index) => target.every((word, offset) => heard[index + offset] === word));
}

export interface EmergencyLocation {
  latitude: number;
  longitude: number;
  accuracy: number;
  timestamp: number;
}

export function emergencyMessage(name: string, location: EmergencyLocation | null, now = Date.now(), template?: string): string {
  const fix = location && now >= location.timestamp && now - location.timestamp <= 30_000 &&
    Math.abs(location.latitude) <= 90 && Math.abs(location.longitude) <= 180 &&
    Number.isFinite(location.accuracy) && location.accuracy > 0 ? location : null;
  const caller = name.trim();
  const coordinates = fix && `latitude ${fix.latitude.toFixed(6)}, longitude ${fix.longitude.toFixed(6)}, within ${Math.ceil(fix.accuracy)} meters`;
  const wording = template?.trim().slice(0, maxDispatcherMessageLength) || defaultDispatcherMessage;
  const identity = caller && !wording.includes('{name}') ? `My name is ${caller}. ` : '';
  const position = wording.includes('{location}') ? '' : coordinates
    ? ` My phone estimates my location at ${coordinates}.` : ' My current location is unavailable.';
  const message = wording.replace(/\{(name|location)\}/g, (_, field) => field === 'name'
    ? caller || 'caller name unavailable' : coordinates || 'current location unavailable');
  return `${identity}${message}${position}`;
}

export async function requestEmergencyMedia(): Promise<MediaStream> {
  if (typeof MediaRecorder === 'undefined' || !navigator.mediaDevices?.getUserMedia) {
    throw new Error('This browser needs a secure page and camera and microphone access to record.');
  }
  const stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: { ideal: 'environment' } }, audio: true });
  if (!stream.getVideoTracks().some(track => track.readyState === 'live') || !stream.getAudioTracks().some(track => track.readyState === 'live')) {
    for (const track of stream.getTracks()) track.stop();
    throw new Error('Emergency Mode requires a working camera and microphone.');
  }
  return stream;
}
