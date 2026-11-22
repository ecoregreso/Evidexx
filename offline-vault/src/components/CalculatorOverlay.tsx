import React, { useState } from 'react';
import { X } from 'lucide-react';
import { dbService } from '../services/db';

interface CalculatorOverlayProps {
  isOpen: boolean;
  onClose: () => void;
  onUnlockVault: (isDecoy: boolean) => void;
}

export const CalculatorOverlay: React.FC<CalculatorOverlayProps> = ({
  isOpen,
  onClose,
  onUnlockVault
}) => {
  const [display, setDisplay] = useState('0');
  const [expression, setExpression] = useState('');

  if (!isOpen) return null;

  const handleNum = (num: string) => {
    if (display === '0') {
      setDisplay(num);
    } else {
      setDisplay(display + num);
    }
  };

  const handleOp = (op: string) => {
    setExpression(display + ' ' + op + ' ');
    setDisplay('0');
  };

  const handleClear = () => {
    setDisplay('0');
    setExpression('');
  };

  const handleEquals = async () => {
    const cleaned = display.trim();
    if(!expression && /^\d{4,12}$/.test(cleaned)) {
      try{const mode=await dbService.unlock(cleaned);handleClear();onUnlockVault(mode==='decoy');return;}
      catch{handleClear();return;}
    }

    try {
      const fullExp = expression + display;
      const sanitized = fullExp.replace(/[^0-9+\-*/.]/g, '');
      const result = Function(`'use strict'; return (${sanitized})`)();
      setDisplay(String(result));
      setExpression('');
    } catch {
      setDisplay('Error');
    }
  };

  return (
    <div className="fixed inset-0 z-50 bg-black flex flex-col justify-end sm:justify-center items-center p-4">
      <div className="w-full max-w-sm bg-neutral-900 border border-neutral-800 rounded-3xl p-5 shadow-2xl">
        <div className="flex justify-between items-center mb-2 px-1 text-neutral-600">
          <span className="text-xs font-mono tracking-widest text-neutral-500 uppercase">Calculator</span>
          <button onClick={onClose} className="p-1 hover:text-neutral-400">
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="bg-black/40 rounded-2xl p-4 mb-4 text-right border border-neutral-800/80">
          <div className="text-xs font-mono text-neutral-500 h-4">{expression}</div>
          <div className="text-3xl font-mono text-white font-light overflow-x-auto whitespace-nowrap scrollbar-none">
            {display}
          </div>
        </div>

        <div className="grid grid-cols-4 gap-2.5">
          <button
            onClick={handleClear}
            className="p-4 rounded-2xl bg-neutral-800/90 hover:bg-neutral-700 text-rose-400 font-bold text-base transition active:scale-95"
          >
            AC
          </button>
          <button
            onClick={() => setDisplay(String(-parseFloat(display) || 0))}
            className="p-4 rounded-2xl bg-neutral-800/90 hover:bg-neutral-700 text-neutral-300 font-bold text-base transition active:scale-95"
          >
            ±
          </button>
          <button
            onClick={() => handleOp('%')}
            className="p-4 rounded-2xl bg-neutral-800/90 hover:bg-neutral-700 text-neutral-300 font-bold text-base transition active:scale-95"
          >
            %
          </button>
          <button
            onClick={() => handleOp('/')}
            className="p-4 rounded-2xl bg-amber-600/80 hover:bg-amber-600 text-white font-bold text-lg transition active:scale-95"
          >
            ÷
          </button>

          {['7', '8', '9'].map(n => (
            <button
              key={n}
              onClick={() => handleNum(n)}
              className="p-4 rounded-2xl bg-neutral-800/50 hover:bg-neutral-700 border border-neutral-800 text-white font-mono text-xl transition active:scale-95"
            >
              {n}
            </button>
          ))}
          <button
            onClick={() => handleOp('*')}
            className="p-4 rounded-2xl bg-amber-600/80 hover:bg-amber-600 text-white font-bold text-lg transition active:scale-95"
          >
            ×
          </button>

          {['4', '5', '6'].map(n => (
            <button
              key={n}
              onClick={() => handleNum(n)}
              className="p-4 rounded-2xl bg-neutral-800/50 hover:bg-neutral-700 border border-neutral-800 text-white font-mono text-xl transition active:scale-95"
            >
              {n}
            </button>
          ))}
          <button
            onClick={() => handleOp('-')}
            className="p-4 rounded-2xl bg-amber-600/80 hover:bg-amber-600 text-white font-bold text-lg transition active:scale-95"
          >
            −
          </button>

          {['1', '2', '3'].map(n => (
            <button
              key={n}
              onClick={() => handleNum(n)}
              className="p-4 rounded-2xl bg-neutral-800/50 hover:bg-neutral-700 border border-neutral-800 text-white font-mono text-xl transition active:scale-95"
            >
              {n}
            </button>
          ))}
          <button
            onClick={() => handleOp('+')}
            className="p-4 rounded-2xl bg-amber-600/80 hover:bg-amber-600 text-white font-bold text-lg transition active:scale-95"
          >
            +
          </button>

          <button
            onClick={() => handleNum('0')}
            className="col-span-2 p-4 rounded-2xl bg-neutral-800/50 hover:bg-neutral-700 border border-neutral-800 text-white font-mono text-xl transition active:scale-95 text-left pl-6"
          >
            0
          </button>
          <button
            onClick={() => handleNum('.')}
            className="p-4 rounded-2xl bg-neutral-800/50 hover:bg-neutral-700 border border-neutral-800 text-white font-mono text-xl transition active:scale-95"
          >
            .
          </button>
          <button
            onClick={handleEquals}
            className="p-4 rounded-2xl bg-emerald-600 hover:bg-emerald-500 text-white font-bold text-xl transition active:scale-95"
          >
            =
          </button>
        </div>
      </div>
    </div>
  );
};
