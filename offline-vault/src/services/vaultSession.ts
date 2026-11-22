// This protects application access, not malicious JavaScript executing on this origin.
class VaultSession {
  private mode: 'locked' | 'master' | 'decoy' = 'locked';
  private key: CryptoKey | null = null;
  private generation = 0;
  private authenticationGeneration = 0;
  private listeners = new Set<() => void>();
  private urls = new Set<string>();
  private channel=typeof window!=='undefined'&&typeof BroadcastChannel!=='undefined'?new BroadcastChannel('eviddex-vault-lock'):null;
  constructor(){this.channel?.addEventListener('message',()=>this.transition('locked',null,false));}
  subscribe = (listener: () => void) => { this.listeners.add(listener); return () => { this.listeners.delete(listener); }; };
  snapshot = () => this.mode;
  authenticationTicket() { return this.authenticationGeneration; }
  cancelUnlocks() { this.authenticationGeneration++; }
  requireAuthentication(ticket:number) { if(ticket!==this.authenticationGeneration)throw Error('Unlock cancelled by a later lock. Try again while the app is visible.'); }
  lease() { this.require(); return this.generation; }
  require(lease = this.generation): CryptoKey {
    if (this.mode !== 'master' || !this.key || lease !== this.generation) throw Error('Unlock the vault with your master PIN first.');
    return this.key;
  }
  private transition(mode: 'locked' | 'master' | 'decoy', key: CryptoKey | null, broadcast=false) {
    this.cancelUnlocks();
    if(typeof document!=='undefined')for(const media of document.querySelectorAll<HTMLMediaElement>('video,audio')){
      media.pause();media.removeAttribute('src');media.load();
    }
    for (const url of this.urls) URL.revokeObjectURL(url);
    this.urls.clear(); this.generation++; this.key = key; this.mode = mode;
    if(broadcast)this.channel?.postMessage('lock');
    for (const listener of this.listeners) listener();
  }
  unlock(key: CryptoKey) { this.transition('master', key); }
  decoy() { this.transition('decoy', null); }
  lock() { this.transition('locked', null,true); }
  mediaUrl(blob: Blob, lease: number) {
    this.require(lease); const url = URL.createObjectURL(blob); this.urls.add(url); return url;
  }
  revoke(url: string) { URL.revokeObjectURL(url); this.urls.delete(url); }
}
export const vaultSession = new VaultSession();
