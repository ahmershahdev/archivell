let checking = false;

async function reconnect() {
  if (checking) return;
  checking = true;
  const status = document.getElementById('connection');
  try {
    const response = await fetch('/api/health', { cache: 'no-store', signal: AbortSignal.timeout(4000) });
    if (!response.ok) throw new Error();
    window.location.replace(window.location.pathname === '/offline.html' ? '/workspace/documents' : window.location.href);
  } catch {
    status.textContent = navigator.onLine ? 'The workspace is still unreachable. Checking again shortly.'
      : 'Your device is offline. Archivell will check again when the connection returns.';
  } finally {
    checking = false;
  }
}

window.addEventListener('online', reconnect);
window.addEventListener('offline', reconnect);
document.getElementById('retry').addEventListener('click', reconnect);
window.setInterval(reconnect, 5000);
void reconnect();
