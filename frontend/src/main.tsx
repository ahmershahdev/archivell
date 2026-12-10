import { createRoot } from 'react-dom/client';
import App from './App';
import { ConnectionStatus } from './ConnectionStatus';
import './styles.css';

createRoot(document.getElementById('root')!).render(<><ConnectionStatus /><App /></>);

if (import.meta.env.PROD && 'serviceWorker' in navigator) {
  void navigator.serviceWorker.register('/offline-worker.js').catch(error =>
    console.warn('Offline page could not be installed.', error));
}
