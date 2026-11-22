import {StrictMode} from 'react';
import {createRoot} from 'react-dom/client';
import './index.css';
import { initializeAndroid } from './services/android';

initializeAndroid();

void import('./App.tsx').then(({ default: App }) => {
  createRoot(document.getElementById('root')!).render(
    <StrictMode>
      <App />
    </StrictMode>,
  );
});
