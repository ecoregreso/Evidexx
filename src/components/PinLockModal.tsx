import React, { useState, useEffect, useRef, useSyncExternalStore } from 'react';
import { Lock, Fingerprint, AlertCircle, X, Check, ShieldCheck } from 'lucide-react';
import { matchesVaultPin, vaultSession } from '../services/vaultSession';
import { authenticateVaultFactor, enrollVaultFactor } from '../services/vaultFactor';
import { androidCall, isAndroidApp } from '../services/android';

interface PinLockModalProps {
  isOpen: boolean;
  correctPin: string;
  mfaEnabled: boolean;
  onSuccess: () => void;
  onClose: () => void;
}

export const PinLockModal: React.FC<PinLockModalProps> = ({
  isOpen,
  correctPin,
  mfaEnabled,
  onSuccess,
  onClose
}) => {
  const vault = useSyncExternalStore(vaultSession.subscribe, vaultSession.snapshot);
  const pinProof = useRef<number | null>(null);
  const inputEpoch = useRef(vault.epoch);
  const [pin, setPin] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [mfaStep, setMfaStep] = useState(false);
  const [mfaSuccess, setMfaSuccess] = useState(false);

  useEffect(() => {
    if (isOpen) {
      setPin('');
      setError(null);
      setMfaStep(false);
      pinProof.current = null; inputEpoch.current = vaultSession.snapshot().epoch;
      setMfaSuccess(false);
    }
  }, [isOpen, vault.epoch]);

  const opening = useRef(0);
  const mounted = useRef(false);
  useEffect(() => { mounted.current = isOpen; opening.current++; return () => { mounted.current = false; opening.current++; }; }, [isOpen, correctPin, vault.epoch]);

  // Handle keyboard typing
  useEffect(() => {
    if (!isOpen) return;

    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key >= '0' && e.key <= '9') {
        handleDigit(e.key);
      } else if (e.key === 'Backspace') {
        handleBackspace();
      } else if (e.key === 'Enter') {
        if (pin.length === correctPin.length) {
          validatePin(pin);
        }
      } else if (e.key === 'Escape') {
        onClose();
      }
    };

    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isOpen, pin, correctPin]);

  if (!isOpen) return null;

  const handleDigit = (digit: string) => {
    const epoch = vaultSession.snapshot().epoch;
    const buffer = inputEpoch.current === epoch ? pin : ''; inputEpoch.current = epoch;
    if (buffer.length < 12) {
      const nextPin = buffer + digit;
      setPin(nextPin);
      setError(null);

      // Auto-submit when length reached
      if (nextPin.length === correctPin.length) {
        validatePin(nextPin);
      }
    }
  };

  const handleBackspace = () => {
    setPin(prev => prev.slice(0, -1));
    setError(null);
  };

  const validatePin = (inputPin: string) => {
    if (inputEpoch.current === vaultSession.snapshot().epoch && matchesVaultPin(inputPin, correctPin)) {
      pinProof.current = vaultSession.snapshot().epoch;
      if (mfaEnabled) {
        setMfaStep(true);
      } else {
        onSuccess();
      }
    } else {
      setError('Invalid PIN code. Access denied.');
      setPin('');
    }
  };

  const triggerBiometricMFA = async () => {
    const token = opening.current; const epoch = vaultSession.snapshot().epoch;
    if (pinProof.current !== epoch) { setError('Reenter your PIN for this vault session.'); return; }
    try {
      await authenticateVaultFactor();
      if (mounted.current && opening.current === token && pinProof.current === epoch && vaultSession.snapshot().epoch === epoch) { setMfaSuccess(true); onSuccess(); }
    } catch (error) { if (mounted.current) setError(error instanceof Error ? error.message : 'Identity verification failed.'); }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/80 backdrop-blur-md p-4 animate-in fade-in duration-200">
      <div className="w-full max-w-sm rounded-2xl border border-neutral-800 bg-neutral-900 p-6 shadow-2xl">
        <div className="flex items-center justify-between mb-4">
          <div className="flex items-center gap-2 text-neutral-200">
            <Lock className="h-5 w-5 text-emerald-400" />
            <h3 className="font-semibold text-base">Encrypted Vault Access</h3>
          </div>
          <button
            onClick={onClose}
            className="rounded-lg p-1 text-neutral-400 hover:text-white hover:bg-neutral-800 transition-colors"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {!mfaStep ? (
          <div>
            <p className="text-xs text-neutral-400 mb-6">
              Enter authorized PIN passcode to decrypt secure recordings and chain-of-custody logs.
            </p>

            {/* PIN Indicator Dots */}
            <div className="flex justify-center gap-3 mb-6">
              {Array.from({ length: correctPin.length }).map((_, i) => (
                <div
                  key={i}
                  className={`h-4 w-4 rounded-full border transition-all ${
                    i < pin.length
                      ? 'bg-emerald-400 border-emerald-400 scale-110'
                      : 'border-neutral-600 bg-neutral-800'
                  }`}
                />
              ))}
            </div>

            {error && (
              <div className="flex items-center justify-center gap-1.5 text-xs text-rose-400 mb-4 font-medium">
                <AlertCircle className="h-3.5 w-3.5" />
                <span>{error}</span>
              </div>
            )}

            {/* Keypad Grid */}
            <div className="grid grid-cols-3 gap-2.5 mb-4">
              {['1', '2', '3', '4', '5', '6', '7', '8', '9'].map((digit) => (
                <button
                  key={digit}
                  onClick={() => handleDigit(digit)}
                  className="h-12 rounded-xl bg-neutral-800 border border-neutral-700 text-lg font-semibold text-neutral-100 hover:bg-neutral-700 active:scale-95 transition-all focus:outline-none"
                >
                  {digit}
                </button>
              ))}
              <button
                onClick={() => setPin('')}
                className="h-12 rounded-xl bg-neutral-800/60 border border-neutral-800 text-xs font-medium text-neutral-400 hover:text-white hover:bg-neutral-800 active:scale-95 transition-all"
              >
                Clear
              </button>
              <button
                onClick={() => handleDigit('0')}
                className="h-12 rounded-xl bg-neutral-800 border border-neutral-700 text-lg font-semibold text-neutral-100 hover:bg-neutral-700 active:scale-95 transition-all"
              >
                0
              </button>
              <button
                onClick={handleBackspace}
                className="h-12 rounded-xl bg-neutral-800/60 border border-neutral-800 text-xs font-medium text-neutral-400 hover:text-white hover:bg-neutral-800 active:scale-95 transition-all"
              >
                Del
              </button>
            </div>
          </div>
        ) : (
          /* Multi-Factor Authentication Challenge Step */
          <div className="text-center py-4">
            <div className="mx-auto mb-4 flex h-16 w-16 items-center justify-center rounded-2xl bg-neutral-800 border border-neutral-700 text-emerald-400">
              {mfaSuccess ? (
                <ShieldCheck className="h-8 w-8 text-emerald-400 animate-bounce" />
              ) : (
                <Fingerprint className="h-8 w-8 text-emerald-400 animate-pulse" />
              )}
            </div>

            <h4 className="text-base font-semibold text-neutral-100 mb-1">
              Multi-Factor Authentication
            </h4>
            <p className="text-xs text-neutral-400 mb-6">
              PIN verified. Complete secondary biometric or hardware token authentication.
            </p>

            <button
              onClick={triggerBiometricMFA}
              disabled={mfaSuccess}
              className="w-full flex items-center justify-center gap-2 py-3 px-4 rounded-xl bg-emerald-600 hover:bg-emerald-500 text-white font-medium text-sm transition-all shadow-lg active:scale-95"
            >
              {mfaSuccess ? (
                <>
                  <Check className="h-4 w-4" />
                  <span>Biometric Verified</span>
                </>
              ) : (
                <>
                  <Fingerprint className="h-4 w-4" />
                  <span>Verify Biometric Token</span>
                </>
              )}
            </button>
            {!isAndroidApp() && <button type="button" className="text-xs text-neutral-400 underline mt-3" onClick={async () => { try { if(pinProof.current !== vaultSession.snapshot().epoch) throw new Error('Reenter your PIN for this session.'); await enrollVaultFactor(); } catch (e) { setError(e instanceof Error ? e.message : 'Security key setup failed.'); } }}>Enroll a security key for this browser</button>}

          </div>
        )}
      </div>
    </div>
  );
};
