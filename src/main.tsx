import {StrictMode} from 'react';
import {createRoot} from 'react-dom/client';
import './index.css';
import { initializeAndroid } from './services/android';
import { SecureBrowserRequired } from './components/SecureBrowserRequired';

const root = createRoot(document.getElementById('root')!);

if (!globalThis.crypto?.subtle) {
  root.render(<SecureBrowserRequired />);
} else {
  initializeAndroid();
  void import('./App.tsx').then(({ default: App }) => {
    root.render(<StrictMode><App /></StrictMode>);
  });
}
