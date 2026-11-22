export type Envelope = { format: 2; iv: Uint8Array; ciphertext: ArrayBuffer };
export type VaultCredential = { salt: Uint8Array; wrapped: Envelope };
const encoder = new TextEncoder();
export async function pinKey(pin: string, salt: Uint8Array) {
  const material = await crypto.subtle.importKey('raw', encoder.encode(pin), 'PBKDF2', false, ['deriveKey']);
  return crypto.subtle.deriveKey({name:'PBKDF2', salt: salt as BufferSource, iterations:600000, hash:'SHA-256'}, material,
    {name:'AES-GCM', length:256}, false, ['encrypt','decrypt']);
}
export async function encrypt(key: CryptoKey, bytes: ArrayBuffer | Uint8Array, context: string): Promise<Envelope> {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  return {format:2, iv, ciphertext:await crypto.subtle.encrypt({name:'AES-GCM', iv, additionalData:encoder.encode(context)}, key, bytes as BufferSource)};
}
export async function decrypt(key: CryptoKey, value: Envelope, context: string): Promise<ArrayBuffer> {
  return crypto.subtle.decrypt({name:'AES-GCM', iv:value.iv as BufferSource, additionalData:encoder.encode(context)}, key, value.ciphertext);
}
export async function credential(pin: string, raw: Uint8Array, context: string): Promise<VaultCredential> {
  const salt = crypto.getRandomValues(new Uint8Array(16));
  return {salt, wrapped:await encrypt(await pinKey(pin,salt),raw,context)};
}
export async function openCredential(pin: string, value: VaultCredential, context: string) {
  return new Uint8Array(await decrypt(await pinKey(pin,value.salt),value.wrapped,context));
}
export async function dataKey(raw: Uint8Array) {
  return crypto.subtle.importKey('raw',raw as BufferSource,'AES-GCM',false,['encrypt','decrypt']);
}
export const encode = (value: unknown) => encoder.encode(JSON.stringify(value));
export const decode = <T>(bytes: ArrayBuffer): T => JSON.parse(new TextDecoder().decode(bytes));
