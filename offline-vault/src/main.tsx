import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { SecureBrowserRequired } from '../../src/components/SecureBrowserRequired';
import './index.css';

const root = createRoot(document.getElementById('root')!);

if (!globalThis.crypto?.subtle) {
  root.render(<SecureBrowserRequired />);
} else {
  void import('./App.tsx').then(({ default: App }) => {
    root.render(<StrictMode><App /></StrictMode>);
  });
}
