import { androidCall, isAndroidApp } from './android';
import { vaultSession } from './vaultSession';

const key = 'eviddex_vault_webauthn_v1';
const encode = (bytes: ArrayBuffer) => btoa(String.fromCharCode(...new Uint8Array(bytes)));
const decode = (value: string) => Uint8Array.from(atob(value), c => c.charCodeAt(0));
function challenge() { return crypto.getRandomValues(new Uint8Array(32)); }
function validateClient(data: ArrayBuffer, expected: Uint8Array, type: string) {
  const client = JSON.parse(new TextDecoder().decode(data));
  const encoded = encode(expected.buffer as ArrayBuffer).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  if (client.type !== type || client.challenge !== encoded || client.origin !== location.origin || client.crossOrigin === true) throw new Error('Security key response did not match this unlock request.');
}
/** Enrollment is explicitly requested only after the configured PIN has been checked. */
export function hasVaultFactor() { return localStorage.getItem(key) !== null; }
export async function enrollVaultFactor() {
  if (localStorage.getItem(key)) throw new Error('A security key is already enrolled. Authenticate with that key.');
  const epoch = vaultSession.snapshot().epoch;
  const value = challenge();
  const credential = await navigator.credentials.create({ publicKey: {
    challenge: value, rp: { name: 'EVIDDEX Vault' }, user: { id: challenge(), name: 'local-vault', displayName: 'EVIDDEX Vault' },
    pubKeyCredParams: [{ type: 'public-key', alg: -7 }], authenticatorSelection: { userVerification: 'required' }, attestation: 'none', timeout: 120000
  } }) as PublicKeyCredential | null;
  if (!credential || epoch !== vaultSession.snapshot().epoch) throw new Error('Security key setup cancelled because the session changed.');
  const response = credential.response as AuthenticatorAttestationResponse;
  validateClient(response.clientDataJSON, value, 'webauthn.create');
  const publicKey = response.getPublicKey?.();
  const data = new Uint8Array(response.getAuthenticatorData());
  if (!publicKey || !(data[32] & 4)) throw new Error('A user verified security key with exportable verification key is required.');
  localStorage.setItem(key, JSON.stringify({ id: encode(credential.rawId), publicKey: encode(publicKey) }));
}
export async function authenticateVaultFactor() {
  if (isAndroidApp()) { await androidCall('biometric', {}, 120000); return; }
  const saved = localStorage.getItem(key);
  if (!saved) throw new Error('Enroll a security key for this browser after entering your PIN. Earlier builds did not enroll a real desktop factor.');
  const enrollment = JSON.parse(saved); const value = challenge();
  const credential = await navigator.credentials.get({ publicKey: { challenge: value, allowCredentials: [{ type: 'public-key', id: decode(enrollment.id) }], userVerification: 'required', timeout: 120000 } }) as PublicKeyCredential | null;
  if (!credential || encode(credential.rawId) !== enrollment.id) throw new Error('Security key authentication cancelled.');
  const response = credential.response as AuthenticatorAssertionResponse;
  validateClient(response.clientDataJSON, value, 'webauthn.get');
  const data = new Uint8Array(response.authenticatorData);
  const rpHash = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(location.hostname)));
  if (!(data[32] & 1) || !(data[32] & 4) || rpHash.some((b, i) => b !== data[i])) throw new Error('Security key did not verify this user and website.');
  const clientHash = new Uint8Array(await crypto.subtle.digest('SHA-256', response.clientDataJSON));
  const message = new Uint8Array(data.length + clientHash.length); message.set(data); message.set(clientHash, data.length);
  const der = new Uint8Array(response.signature); const signature = new Uint8Array(64);
  // WebAuthn ES256 signatures use DER integers; WebCrypto uses fixed-width r and s.
  let offset = 2;
  for (let part = 0; part < 2; part++) {
    if (der[offset++] !== 2) throw new Error('Invalid security key signature.');
    const length = der[offset++]; let number = der.slice(offset, offset + length); offset += length;
    while (number.length > 32 && number[0] === 0) number = number.slice(1);
    if (number.length > 32) throw new Error('Invalid security key signature.');
    signature.set(number, part * 32 + 32 - number.length);
  }
  const publicKey = await crypto.subtle.importKey('spki', decode(enrollment.publicKey), { name: 'ECDSA', namedCurve: 'P-256' }, false, ['verify']);
  if (!await crypto.subtle.verify({ name: 'ECDSA', hash: 'SHA-256' }, publicKey, signature, message)) throw new Error('Security key signature verification failed.');
}
