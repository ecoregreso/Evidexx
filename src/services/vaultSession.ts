/** A process-local authorization lease. Account identity is checked separately. */
export class VaultSession {
  private state: Readonly<{ unlocked: boolean; epoch: number }> = Object.freeze({ unlocked: false, epoch: 0 });
  private listeners = new Set<() => void>();
  snapshot = () => this.state;
  subscribe = (listener: () => void) => { this.listeners.add(listener); return () => { this.listeners.delete(listener); }; };
  lock() { this.change(false); }
  unlock() { this.change(true); }
  private change(unlocked: boolean) {
    this.state = Object.freeze({ unlocked, epoch: this.state.epoch + 1 });
    this.listeners.forEach(listener => listener());
  }
  lease(): number { if (!this.state.unlocked) throw new Error('Unlock the evidence vault first.'); return this.state.epoch; }
  current(lease: number) { return this.state.unlocked && lease === this.state.epoch; }
  require(lease: number) { if (!this.current(lease)) throw new Error('The vault session ended. Unlock again to continue.'); }
}
export const vaultSession = new VaultSession();
const mediaUrls = new Set<string>();
vaultSession.subscribe(() => {
  if (!vaultSession.snapshot().unlocked) {
    if (typeof document !== 'undefined') document.querySelectorAll<HTMLMediaElement>('[data-vault-media]').forEach(player => {
      player.pause(); player.removeAttribute('src'); player.load();
    });
    if (typeof window !== 'undefined') window.speechSynthesis?.cancel();
    for (const url of mediaUrls) URL.revokeObjectURL(url);
    mediaUrls.clear();
  }
});
export function vaultMediaUrl(blob: Blob, lease = vaultSession.lease()) {
  vaultSession.require(lease);
  const url = URL.createObjectURL(blob); mediaUrls.add(url); return url;
}
export function configuredPin(pin: unknown): pin is string { return typeof pin === 'string' && /^[0-9]{4,12}$/.test(pin); }
export function matchesVaultPin(input: string, expected: string) { return configuredPin(expected) && input === expected; }
