/**
 * Resilient auto-reconnecting WebSocket client.
 * Tracks lastSeq per match and always reconnects with /ws?matchId=<id>&since=<lastSeq>
 * so missed deliveries are replayed in order before live events resume.
 */
export function buildWsUrl(matchId, since = 0) {
  const customBase = import.meta.env.VITE_WS_BASE;
  if (customBase) {
    return `${customBase}/ws?matchId=${matchId}&since=${since}`;
  }
  const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  return `${proto}//${window.location.host}/ws?matchId=${matchId}&since=${since}`;
}

export function createMatchSocket({ matchId, getLastSeq, onMessage, onStatusChange }) {
  let ws = null;
  let closedByUser = false;
  let attempt = 0;
  let timer = null;
  let pingTimer = null;

  function clearTimers() {
    if (timer) { clearTimeout(timer); timer = null; }
    if (pingTimer) { clearInterval(pingTimer); pingTimer = null; }
  }

  function connect() {
    if (closedByUser) return;
    clearTimers();
    const since = getLastSeq();
    onStatusChange(attempt === 0 ? 'connecting' : 'reconnecting');

    try {
      ws = new WebSocket(buildWsUrl(matchId, since));
    } catch {
      scheduleReconnect();
      return;
    }

    ws.onopen = () => {
      attempt = 0;
      onStatusChange('live');
      pingTimer = setInterval(() => {
        if (ws && ws.readyState === WebSocket.OPEN) {
          ws.send('ping');
        }
      }, 25000);
    };

    ws.onmessage = (event) => {
      try {
        const msg = JSON.parse(event.data);
        if (msg.type === 'pong') return;
        onMessage(msg);
      } catch {}
    };

    ws.onerror = () => {
      // onclose handles reconnection backoff
    };

    ws.onclose = () => {
      clearTimers();
      if (!closedByUser) {
        onStatusChange('reconnecting');
        scheduleReconnect();
      }
    };
  }

  function scheduleReconnect() {
    attempt += 1;
    const base = Math.min(8000, 600 * Math.pow(1.6, attempt - 1));
    const jitter = Math.floor(Math.random() * 250);
    timer = setTimeout(connect, base + jitter);
  }

  connect();

  return {
    reconnectNow() {
      if (ws) {
        try { ws.close(); } catch {}
      }
      attempt = 1;
      connect();
    },
    close() {
      closedByUser = true;
      clearTimers();
      if (ws) {
        try { ws.close(); } catch {}
      }
    },
  };
}
