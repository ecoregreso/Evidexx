import React, { useState, useEffect, useCallback, useRef, useSyncExternalStore } from 'react';
import { matchesVaultPin, vaultSession } from '../services/vaultSession';
import { authenticateVaultFactor, enrollVaultFactor } from '../services/vaultFactor';
import { androidCall, isAndroidApp } from '../services/android';
import {
  Calculator as CalculatorIcon,
  CheckCircle2,
  Fingerprint
} from 'lucide-react';

interface CalculatorOverlayProps {
  isOpen: boolean;
  isFirstLaunch?: boolean;
  correctPin?: string;
  mfaEnabled: boolean;
  onUnlock: () => void;
  onSetPin?: (newPin: string) => Promise<void>;
  isRecording?: boolean;
}

export const CalculatorOverlay: React.FC<CalculatorOverlayProps> = ({
  isOpen,
  correctPin = '',
  mfaEnabled,
  onUnlock,
  isRecording = false
}) => {
  const vault = useSyncExternalStore(vaultSession.subscribe, vaultSession.snapshot);
  const pinProof = useRef<number | null>(null);
  const inputEpoch = useRef(vault.epoch);
  // Calculator engine state
  const [display, setDisplay] = useState('0');
  const [prevValue, setPrevValue] = useState<number | null>(null);
  const [operator, setOperator] = useState<string | null>(null);
  const [waitingForOperand, setWaitingForOperand] = useState(false);

  // Key buffer sequence for PIN detection
  const [keySequence, setKeySequence] = useState<string>('');
  const [unlockStatus, setUnlockStatus] = useState<'idle' | 'success'>('idle');
  const [mfaStep, setMfaStep] = useState(false);
  const [mfaError, setMfaError] = useState('');

  // Reset when opening
  useEffect(() => {
    if (isOpen) {
      setDisplay('0');
      setPrevValue(null);
      setOperator(null);
      setWaitingForOperand(false);
      setKeySequence('');
      setUnlockStatus('idle');
      setMfaStep(false);
      pinProof.current = null; inputEpoch.current = vaultSession.snapshot().epoch;
    }
  }, [isOpen, vault.epoch]);

  const mounted = useRef(false);
  const opening = useRef(0);
  useEffect(() => { mounted.current = isOpen; opening.current++; return () => { mounted.current = false; opening.current++; }; }, [isOpen, correctPin, vault.epoch]);
  const triggerSuccessUnlock = useCallback(() => {
    if (!mounted.current) return;
    setUnlockStatus('success');
    if (mfaEnabled) setMfaStep(true); else onUnlock();
  }, [mfaEnabled, onUnlock]);
  const checkPinMatch = useCallback((seq: string) => {
    if (inputEpoch.current !== vaultSession.snapshot().epoch || !matchesVaultPin(seq, correctPin)) return false;
    pinProof.current = vaultSession.snapshot().epoch;
    triggerSuccessUnlock(); return true;
  }, [correctPin, triggerSuccessUnlock]);

  // Handle calculator digits
  const inputDigit = (digit: string) => {
    let nextDisplay = '';
    if (waitingForOperand) {
      nextDisplay = digit;
      setDisplay(digit);
      setWaitingForOperand(false);
    } else {
      nextDisplay = display === '0' ? digit : display + digit;
      setDisplay(nextDisplay);
    }

    const epoch = vaultSession.snapshot().epoch;
    const newSeq = (inputEpoch.current === epoch ? keySequence : '') + digit; inputEpoch.current = epoch;
    setKeySequence(newSeq);
    checkPinMatch(newSeq);
  };

  // Standard calculator operations
  const inputDecimal = () => {
    setKeySequence('');
    if (waitingForOperand) {
      setDisplay('0.');
      setWaitingForOperand(false);
      return;
    }
    if (!display.includes('.')) {
      setDisplay(display + '.');
    }
  };

  const clearAll = () => {
    setDisplay('0');
    setPrevValue(null);
    setOperator(null);
    setWaitingForOperand(false);
    setKeySequence('');
    setUnlockStatus('idle');
  };

  const toggleSign = () => {
    setKeySequence('');
    const value = parseFloat(display);
    if (!isNaN(value)) {
      setDisplay(String(value * -1));
    }
  };

  const inputPercent = () => {
    setKeySequence('');
    const value = parseFloat(display);
    if (!isNaN(value)) {
      setDisplay(String(value / 100));
    }
  };

  const performOperation = (nextOperator: string) => {
    setKeySequence('');
    const inputValue = parseFloat(display);

    if (prevValue === null) {
      setPrevValue(inputValue);
    } else if (operator) {
      const currentValue = prevValue || 0;
      let result = currentValue;

      if (operator === '+') result = currentValue + inputValue;
      else if (operator === '-') result = currentValue - inputValue;
      else if (operator === '×') result = currentValue * inputValue;
      else if (operator === '÷') result = inputValue !== 0 ? currentValue / inputValue : 0;

      const rounded = Math.round(result * 100000000) / 100000000;
      setDisplay(String(rounded));
      setPrevValue(rounded);
    }

    setWaitingForOperand(true);
    setOperator(nextOperator);
  };

  const handleEquals = () => {
    if (checkPinMatch(keySequence)) return;

    if (!operator || prevValue === null) return;
    const inputValue = parseFloat(display);
    let result = prevValue;

    if (operator === '+') result = prevValue + inputValue;
    else if (operator === '-') result = prevValue - inputValue;
    else if (operator === '×') result = prevValue * inputValue;
    else if (operator === '÷') result = inputValue !== 0 ? prevValue / inputValue : 0;

    const rounded = Math.round(result * 100000000) / 100000000;
    setDisplay(String(rounded));
    setPrevValue(null);
    setOperator(null);
    setWaitingForOperand(true);
  };

  // Keyboard shortcut support
  useEffect(() => {
    if (!isOpen) return;

    const handleKeyDown = (e: KeyboardEvent) => {
      if (['INPUT', 'TEXTAREA'].includes((e.target as HTMLElement)?.tagName)) return;

      if (e.key >= '0' && e.key <= '9') {
        inputDigit(e.key);
      } else if (e.key === '.') {
        inputDecimal();
      } else if (e.key === '+' || e.key === '-') {
        performOperation(e.key);
      } else if (e.key === '*') {
        performOperation('×');
      } else if (e.key === '/') {
        e.preventDefault();
        performOperation('÷');
      } else if (e.key === 'Enter' || e.key === '=') {
        e.preventDefault();
        handleEquals();
      } else if (e.key === 'Backspace') {
        setDisplay(prev => (prev.length > 1 ? prev.slice(0, -1) : '0'));
      } else if (e.key === 'Escape') {
        clearAll();
      }
    };

    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isOpen, display, prevValue, operator, waitingForOperand, keySequence, correctPin, checkPinMatch]);

  if (!isOpen) return null;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/95 backdrop-blur-xl p-4 animate-in fade-in duration-200 select-none">
      <div className="w-full max-w-sm rounded-3xl border border-neutral-800 bg-neutral-950 p-6 shadow-2xl flex flex-col justify-between">
        {/* Top Header */}
        <div className="flex items-center justify-between mb-4 border-b border-neutral-800/80 pb-3">
          <div className="flex items-center gap-2">
            <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-neutral-900 border border-neutral-800 text-neutral-400">
              <CalculatorIcon className="h-4 w-4" />
            </div>
            <span className="text-xs font-semibold tracking-wider text-neutral-300 block">
              Calculator
            </span>
          </div>

          {/* Discreet covert background evidence logging indicator */}
          {isRecording && (
            <div className="flex items-center gap-1.5 px-2.5 py-1 rounded-full bg-neutral-900/90 border border-neutral-800 text-[10px] font-mono text-neutral-400">
              <span className="h-2 w-2 rounded-full bg-rose-500 animate-pulse" />
              <span className="text-neutral-300 font-semibold tracking-wide">REC</span>
            </div>
          )}
        </div>

        {/* Display Screen */}
        <div className="mb-5 rounded-2xl bg-neutral-900/90 border border-neutral-800 p-4 text-right shadow-inner flex flex-col justify-end min-h-[90px]">
          <div>
            {/* Operator history / status */}
            <div className="text-xs font-mono text-neutral-500 h-4 truncate">
              {unlockStatus === 'success' ? (
                <span className="text-emerald-400 font-semibold flex items-center justify-end gap-1">
                  <CheckCircle2 className="h-3.5 w-3.5" />
                  <span>AUTHENTICATED • UNLOCKING</span>
                </span>
              ) : prevValue !== null && operator ? (
                `${prevValue} ${operator}`
              ) : (
                ' '
              )}
            </div>

            {/* Main numeric digital readout */}
            <div className="text-3xl font-mono font-bold tracking-tight text-neutral-100 overflow-x-auto whitespace-nowrap scrollbar-none">
              {display}
            </div>
          </div>
        </div>

        {/* Calculator Keypad */}
        <div className="grid grid-cols-4 gap-2.5">
          {/* Row 1 */}
          <button
            onClick={clearAll}
            className="h-12 rounded-2xl bg-neutral-800/80 border border-neutral-700/80 text-sm font-semibold text-neutral-300 hover:bg-neutral-700 active:scale-95 transition-all"
          >
            C
          </button>
          <button
            onClick={toggleSign}
            className="h-12 rounded-2xl bg-neutral-800/80 border border-neutral-700/80 text-sm font-semibold text-neutral-300 hover:bg-neutral-700 active:scale-95 transition-all"
          >
            ±
          </button>
          <button
            onClick={inputPercent}
            className="h-12 rounded-2xl bg-neutral-800/80 border border-neutral-700/80 text-sm font-semibold text-neutral-300 hover:bg-neutral-700 active:scale-95 transition-all"
          >
            %
          </button>
          <button
            onClick={() => performOperation('÷')}
            className={`h-12 rounded-2xl border text-base font-bold transition-all active:scale-95 ${
              operator === '÷'
                ? 'bg-amber-500 border-amber-400 text-neutral-950'
                : 'bg-amber-600/90 border-amber-500/80 text-white hover:bg-amber-500'
            }`}
          >
            ÷
          </button>

          {/* Row 2 */}
          <button
            onClick={() => inputDigit('7')}
            className="h-12 rounded-2xl bg-neutral-800 border border-neutral-700 text-lg font-semibold text-neutral-100 hover:bg-neutral-700 active:scale-95 transition-all"
          >
            7
          </button>
          <button
            onClick={() => inputDigit('8')}
            className="h-12 rounded-2xl bg-neutral-800 border border-neutral-700 text-lg font-semibold text-neutral-100 hover:bg-neutral-700 active:scale-95 transition-all"
          >
            8
          </button>
          <button
            onClick={() => inputDigit('9')}
            className="h-12 rounded-2xl bg-neutral-800 border border-neutral-700 text-lg font-semibold text-neutral-100 hover:bg-neutral-700 active:scale-95 transition-all"
          >
            9
          </button>
          <button
            onClick={() => performOperation('×')}
            className={`h-12 rounded-2xl border text-base font-bold transition-all active:scale-95 ${
              operator === '×'
                ? 'bg-amber-500 border-amber-400 text-neutral-950'
                : 'bg-amber-600/90 border-amber-500/80 text-white hover:bg-amber-500'
            }`}
          >
            ×
          </button>

          {/* Row 3 */}
          <button
            onClick={() => inputDigit('4')}
            className="h-12 rounded-2xl bg-neutral-800 border border-neutral-700 text-lg font-semibold text-neutral-100 hover:bg-neutral-700 active:scale-95 transition-all"
          >
            4
          </button>
          <button
            onClick={() => inputDigit('5')}
            className="h-12 rounded-2xl bg-neutral-800 border border-neutral-700 text-lg font-semibold text-neutral-100 hover:bg-neutral-700 active:scale-95 transition-all"
          >
            5
          </button>
          <button
            onClick={() => inputDigit('6')}
            className="h-12 rounded-2xl bg-neutral-800 border border-neutral-700 text-lg font-semibold text-neutral-100 hover:bg-neutral-700 active:scale-95 transition-all"
          >
            6
          </button>
          <button
            onClick={() => performOperation('-')}
            className={`h-12 rounded-2xl border text-base font-bold transition-all active:scale-95 ${
              operator === '-'
                ? 'bg-amber-500 border-amber-400 text-neutral-950'
                : 'bg-amber-600/90 border-amber-500/80 text-white hover:bg-amber-500'
            }`}
          >
            -
          </button>

          {/* Row 4 */}
          <button
            onClick={() => inputDigit('1')}
            className="h-12 rounded-2xl bg-neutral-800 border border-neutral-700 text-lg font-semibold text-neutral-100 hover:bg-neutral-700 active:scale-95 transition-all"
          >
            1
          </button>
          <button
            onClick={() => inputDigit('2')}
            className="h-12 rounded-2xl bg-neutral-800 border border-neutral-700 text-lg font-semibold text-neutral-100 hover:bg-neutral-700 active:scale-95 transition-all"
          >
            2
          </button>
          <button
            onClick={() => inputDigit('3')}
            className="h-12 rounded-2xl bg-neutral-800 border border-neutral-700 text-lg font-semibold text-neutral-100 hover:bg-neutral-700 active:scale-95 transition-all"
          >
            3
          </button>
          <button
            onClick={() => performOperation('+')}
            className={`h-12 rounded-2xl border text-base font-bold transition-all active:scale-95 ${
              operator === '+'
                ? 'bg-amber-500 border-amber-400 text-neutral-950'
                : 'bg-amber-600/90 border-amber-500/80 text-white hover:bg-amber-500'
            }`}
          >
            +
          </button>

          {/* Row 5 */}
          <button
            onClick={() => inputDigit('0')}
            className="col-span-2 h-12 rounded-2xl bg-neutral-800 border border-neutral-700 text-lg font-semibold text-neutral-100 hover:bg-neutral-700 active:scale-95 transition-all flex items-center justify-center"
          >
            0
          </button>
          <button
            onClick={inputDecimal}
            className="h-12 rounded-2xl bg-neutral-800 border border-neutral-700 text-lg font-semibold text-neutral-100 hover:bg-neutral-700 active:scale-95 transition-all"
          >
            .
          </button>
          <button
            onClick={handleEquals}
            className="h-12 rounded-2xl border font-bold text-base transition-all active:scale-95 flex items-center justify-center bg-emerald-600 border-emerald-500 text-white hover:bg-emerald-500"
          >
            =
          </button>
        </div>

        {/* Secondary Multi-Factor Biometric Prompt */}
        {mfaStep && (
          <div className="fixed inset-0 z-60 flex items-center justify-center bg-black/85 backdrop-blur-md p-4 animate-in fade-in">
            <div className="w-full max-w-xs rounded-2xl border border-neutral-800 bg-neutral-900 p-6 text-center space-y-4 shadow-2xl">
              <div className="mx-auto flex h-14 w-14 items-center justify-center rounded-2xl bg-emerald-950/60 border border-emerald-800/80 text-emerald-400">
                <Fingerprint className="h-8 w-8 animate-pulse" />
              </div>
              <div>
                <h3 className="text-sm font-bold text-white">Biometric Verification</h3>
                <p className="text-xs text-neutral-400 mt-1">
                  Confirm identity via biometric sensor.
                </p>
              </div>
              <button
                onClick={async () => {
                  const token = opening.current; const epoch = vaultSession.snapshot().epoch;
                  if (pinProof.current !== epoch) { setMfaError('Reenter your PIN for this vault session.'); return; }
                  try { await authenticateVaultFactor(); if (mounted.current && pinProof.current === epoch && token === opening.current && epoch === vaultSession.snapshot().epoch) onUnlock(); }
                  catch (error) { setMfaError(error instanceof Error ? error.message : 'Identity verification failed.'); }
                }}
                className="w-full py-2.5 px-4 rounded-xl bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-semibold transition-all"
              >
                Authenticate Biometric Token
              </button>
              {!isAndroidApp() && <button type="button" className="text-xs text-neutral-400 underline mt-3" onClick={async () => { try { if(pinProof.current !== vaultSession.snapshot().epoch) throw new Error('Reenter your PIN for this session.'); await enrollVaultFactor(); } catch (e) { setMfaError(e instanceof Error ? e.message : 'Security key setup failed.'); } }}>Enroll a security key for this browser</button>}
              {mfaError && <p role="alert" className="text-xs text-rose-400">{mfaError}</p>}
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
