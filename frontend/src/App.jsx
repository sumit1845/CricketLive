import React, { useState, useEffect, useRef, useCallback } from 'react';
import {
  api,
  getStoredToken,
  getStoredUser,
  setStoredAuth,
  cacheMatchDetail,
  loadCachedMatchDetail,
} from './lib/api.js';
import { createMatchSocket } from './lib/ws.js';
import { IconBall, IconBell, IconUser } from './components/Icons.jsx';
import AuthModal from './components/AuthModal.jsx';
import Scoreboard from './components/Scoreboard.jsx';
import PredictionsPanel from './components/PredictionsPanel.jsx';
import FanChat from './components/FanChat.jsx';
import AskMatch from './components/AskMatch.jsx';

export default function App() {
  const [matches, setMatches] = useState([]);
  const [selectedMatchId, setSelectedMatchId] = useState(null);
  const [detail, setDetail] = useState(null);
  const [balls, setBalls] = useState([]);
  const [leaderboard, setLeaderboard] = useState([]);
  const [myPredictions, setMyPredictions] = useState([]);
  const [chatMessages, setChatMessages] = useState([]);

  const [user, setUser] = useState(() => getStoredUser());
  const [authModalOpen, setAuthModalOpen] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [offlineInfo, setOfflineInfo] = useState(null);

  const [wsStatus, setWsStatus] = useState('connecting');
  const [latestSeqId, setLatestSeqId] = useState(0);
  const [simBusy, setSimBusy] = useState(false);
  const [simError, setSimError] = useState('');
  const [mobileTab, setMobileTab] = useState('live');

  const [notifEnabled, setNotifEnabled] = useState(
    () => typeof Notification !== 'undefined' && Notification.permission === 'granted'
  );
  const [wicketToast, setWicketToast] = useState(null);

  const lastSeqRef = useRef(0);
  const socketRef = useRef(null);
  const toastTimerRef = useRef(null);

  // Verify saved token once on boot
  useEffect(() => {
    if (getStoredToken()) {
      api.me()
        .then((u) => {
          setUser(u);
          setStoredAuth(getStoredToken(), u);
        })
        .catch(() => {
          setUser(null);
          setStoredAuth('', null);
        });
    }
  }, []);

  // Load match list
  const loadMatches = useCallback(async () => {
    try {
      const list = await api.getMatches();
      setMatches(list);
      setError('');
      setOfflineInfo(null);
      if (list.length > 0) {
        setSelectedMatchId((prev) => prev || list[0].id);
      }
    } catch (err) {
      setError('Could not load matches from server. Check that the backend is running.');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadMatches();
    const onOnline = () => {
      setOfflineInfo(null);
      loadMatches();
      socketRef.current?.reconnectNow();
    };
    const onOffline = () => {
      setOfflineInfo('You are offline — showing the last cached scorecard.');
      setWsStatus('offline');
    };
    window.addEventListener('online', onOnline);
    window.addEventListener('offline', onOffline);
    return () => {
      window.removeEventListener('online', onOnline);
      window.removeEventListener('offline', onOffline);
    };
  }, [loadMatches]);

  // Refresh selected match snapshot
  const loadMatchSnapshot = useCallback(async (matchId, currentUser) => {
    try {
      const [det, ballsRes, lb, chat] = await Promise.all([
        api.getMatch(matchId),
        api.getBallsSince(matchId, 0),
        api.getLeaderboard(matchId),
        api.getChat(matchId),
      ]);
      setDetail(det);
      cacheMatchDetail(matchId, det);
      const list = ballsRes.balls || [];
      setBalls(list);
      const maxSeq = list.length > 0 ? list[list.length - 1].seq : det.match.lastSeq || 0;
      lastSeqRef.current = maxSeq;
      setLeaderboard(lb);
      setChatMessages(chat);
      setOfflineInfo(null);

      if (currentUser) {
        api.getMyPredictions(matchId).then(setMyPredictions).catch(() => {});
      } else {
        setMyPredictions([]);
      }
    } catch {
      const cached = loadCachedMatchDetail(matchId);
      if (cached?.detail) {
        setDetail(cached.detail);
        setOfflineInfo(`Offline mode — showing cached scorecard from ${new Date(cached.savedAt).toLocaleTimeString()}.`);
      } else {
        setError('Unable to load match details.');
      }
    }
  }, []);

  const triggerWicketAlert = useCallback((evt) => {
    const label = `${evt.batsman} (${evt.wicketType}) — ${evt.score} (${evt.overs} ov)`;
    setWicketToast({ title: `WICKET! ${evt.overLabel}`, body: label });
    if (toastTimerRef.current) clearTimeout(toastTimerRef.current);
    toastTimerRef.current = setTimeout(() => setWicketToast(null), 5000);

    if (notifEnabled && typeof Notification !== 'undefined' && Notification.permission === 'granted') {
      try {
        new Notification(`WICKET! (${evt.overLabel})`, {
          body: label,
          icon: '/icon.svg',
          tag: `wicket-${evt.matchId}-${evt.seq}`,
        });
      } catch {}
    }
  }, [notifEnabled]);

  // Connect WebSocket for selected match
  useEffect(() => {
    if (!selectedMatchId) return;
    let active = true;
    lastSeqRef.current = 0;

    loadMatchSnapshot(selectedMatchId, user).then(() => {
      if (!active) return;
      socketRef.current?.close();
      socketRef.current = createMatchSocket({
        matchId: selectedMatchId,
        getLastSeq: () => lastSeqRef.current,
        onStatusChange: (st) => {
          if (active) setWsStatus(st);
        },
        onMessage: (msg) => {
          if (!active) return;
          if (msg.type === 'ball') {
            setBalls((prev) => {
              if (prev.some((b) => b.seq === msg.seq)) return prev;
              const next = [...prev, msg].sort((a, b) => a.seq - b.seq);
              return next;
            });
            if (msg.seq > lastSeqRef.current) {
              lastSeqRef.current = msg.seq;
              setLatestSeqId(msg.seq);
            }
          } else if (msg.type === 'commentary') {
            setBalls((prev) =>
              prev.map((b) => (b.seq === msg.seq ? { ...b, commentary: msg.commentary } : b))
            );
          } else if (msg.type === 'wicket') {
            triggerWicketAlert(msg);
          } else if (msg.type === 'chat') {
            setChatMessages((prev) => (prev.some((m) => m.id === msg.id) ? prev : [...prev, msg]));
          } else if (msg.type === 'leaderboard') {
            setLeaderboard(msg.leaderboard || []);
            if (user) {
              api.getMyPredictions(selectedMatchId).then(setMyPredictions).catch(() => {});
            }
          } else if (msg.type === 'match_update' || msg.type === 'innings_summary') {
            api.getMatch(selectedMatchId).then((det) => {
              if (!active) return;
              setDetail(det);
              cacheMatchDetail(selectedMatchId, det);
              setMatches((prev) =>
                prev.map((m) => (m.id === det.match.id ? det.match : m))
              );
            }).catch(() => {});
          }
        },
      });
    });

    return () => {
      active = false;
      socketRef.current?.close();
    };
  }, [selectedMatchId, loadMatchSnapshot, triggerWicketAlert, user?.id]);

  function handleAuthSuccess({ token, user: authUser }) {
    setStoredAuth(token, authUser);
    setUser(authUser);
    setAuthModalOpen(false);
    if (selectedMatchId) {
      api.getMyPredictions(selectedMatchId).then(setMyPredictions).catch(() => {});
    }
  }

  function handleLogout() {
    setStoredAuth('', null);
    setUser(null);
    setMyPredictions([]);
  }

  async function toggleWicketNotifications() {
    if (typeof Notification === 'undefined') {
      alert('Push notifications are not supported by this browser.');
      return;
    }
    if (Notification.permission === 'granted') {
      setNotifEnabled((v) => !v);
      return;
    }
    const perm = await Notification.requestPermission();
    setNotifEnabled(perm === 'granted');
  }

  async function handleSimulate(payload) {
    if (!selectedMatchId) return;
    setSimError('');
    setSimBusy(true);
    try {
      await api.simulate(selectedMatchId, payload);
    } catch (err) {
      setSimError(err.message);
    } finally {
      setSimBusy(false);
    }
  }

  async function handleToggleAutoSim(enabled) {
    if (!selectedMatchId) return;
    setSimError('');
    try {
      await api.autoSimulate(selectedMatchId, enabled, 1800);
      const det = await api.getMatch(selectedMatchId);
      setDetail(det);
    } catch (err) {
      setSimError(err.message);
    }
  }

  const connClass =
    wsStatus === 'live' ? 'pill-live' : wsStatus === 'offline' ? 'pill-offline' : 'pill-reconnecting';
  const connLabel =
    wsStatus === 'live' ? 'Live' : wsStatus === 'offline' ? 'Offline' : 'Reconnecting';

  return (
    <div className="app-shell">
      <a href="#main-content" className="skip-link">Skip to live match</a>

      <header className="topbar">
        <div className="brand">
          <div className="brand-mark"><IconBall /></div>
          <div>
            <div className="brand-title">CricketLive</div>
            <div className="brand-sub">Real-time feed · Predictions · Grounded AI</div>
          </div>
        </div>

        <div className="topbar-actions">
          <span className={`pill ${connClass}`} role="status" aria-live="polite">
            <span className="pulse-dot" /> {connLabel}
          </span>

          <button
            type="button"
            className={`btn btn-sm ${notifEnabled ? 'btn-primary' : ''}`}
            onClick={toggleWicketNotifications}
            aria-pressed={notifEnabled}
            title="Toggle browser push notifications for wickets"
          >
            <IconBell /> {notifEnabled ? 'Alerts On' : 'Wicket Alerts'}
          </button>

          {user ? (
            <>
              <span className={`pill ${user.role === 'admin' ? 'pill-admin' : 'pill-upcoming'}`}>
                <IconUser /> {user.name} ({user.role})
              </span>
              <button type="button" className="btn btn-sm btn-ghost" onClick={handleLogout}>
                Sign out
              </button>
            </>
          ) : (
            <button type="button" className="btn btn-sm btn-primary" onClick={() => setAuthModalOpen(true)}>
              Sign in
            </button>
          )}
        </div>
      </header>

      <main id="main-content">
        {offlineInfo && (
          <div className="banner banner-offline" role="alert">
            <span>{offlineInfo}</span>
            <button className="btn btn-sm" onClick={() => socketRef.current?.reconnectNow()}>Retry</button>
          </div>
        )}

        {error && (
          <div className="banner banner-error" role="alert">
            <span>{error}</span>
            <button className="btn btn-sm" onClick={loadMatches}>Reload</button>
          </div>
        )}

        {loading ? (
          <div className="panel">
            <div className="panel-body stack">
              <div className="skeleton" style={{ width: '45%', height: 22 }} />
              <div className="skeleton" style={{ width: '30%', height: 40 }} />
              <div className="skeleton" style={{ width: '100%', height: 60 }} />
            </div>
          </div>
        ) : matches.length === 0 ? (
          <div className="panel">
            <div className="empty-state">No matches available right now.</div>
          </div>
        ) : (
          <>
            {/* Match selector */}
            <nav className="match-strip" aria-label="Select match">
              {matches.map((m) => (
                <button
                  key={m.id}
                  type="button"
                  className={`match-card-btn ${m.id === selectedMatchId ? 'active' : ''}`}
                  aria-current={m.id === selectedMatchId ? 'true' : undefined}
                  onClick={() => setSelectedMatchId(m.id)}
                >
                  <div className="match-card-top">
                    <span className="match-card-teams">{m.teamAShort} vs {m.teamBShort}</span>
                    <span
                      className={`pill ${
                        m.status === 'LIVE'
                          ? 'pill-live'
                          : m.status === 'COMPLETED'
                          ? 'pill-completed'
                          : m.status === 'INNINGS_BREAK'
                          ? 'pill-reconnecting'
                          : 'pill-upcoming'
                      }`}
                      style={{ padding: '2px 8px', fontSize: 10 }}
                    >
                      {m.status}
                    </span>
                  </div>
                  <div className="match-card-meta">
                    <span>{m.title}</span>
                    <span className="match-card-score tabular">
                      {m.runs}/{m.wickets} ({m.overs})
                    </span>
                  </div>
                </button>
              ))}
            </nav>

            {/* Mobile Tabs */}
            <div className="mobile-tabs" role="tablist" aria-label="Match sections">
              {[
                { id: 'live', label: 'Live' },
                { id: 'predict', label: 'Predict' },
                { id: 'chat', label: 'Chat' },
                { id: 'ask', label: 'Ask AI' },
              ].map((t) => (
                <button
                  key={t.id}
                  role="tab"
                  aria-selected={mobileTab === t.id}
                  className={`mobile-tab ${mobileTab === t.id ? 'active' : ''}`}
                  onClick={() => setMobileTab(t.id)}
                >
                  {t.label}
                </button>
              ))}
            </div>

            <div className="main-grid">
              <div className={mobileTab !== 'live' ? 'hide-mobile' : ''}>
                <Scoreboard
                  detail={detail}
                  balls={balls}
                  user={user}
                  latestSeqId={latestSeqId}
                  onSimulate={handleSimulate}
                  onToggleAutoSim={handleToggleAutoSim}
                  simBusy={simBusy}
                  simError={simError}
                  wsStatus={wsStatus}
                />
              </div>

              <div className="stack">
                <div className={mobileTab !== 'predict' ? 'hide-mobile' : ''}>
                  <PredictionsPanel
                    match={detail?.match}
                    user={user}
                    leaderboard={leaderboard}
                    myPredictions={myPredictions}
                    onPredictionSaved={(p) => setMyPredictions((prev) => [p, ...prev])}
                    onRequireAuth={() => setAuthModalOpen(true)}
                  />
                </div>
                <div className={mobileTab !== 'ask' ? 'hide-mobile' : ''}>
                  {selectedMatchId && <AskMatch matchId={selectedMatchId} />}
                </div>
                <div className={mobileTab !== 'chat' ? 'hide-mobile' : ''}>
                  {selectedMatchId && (
                    <FanChat
                      matchId={selectedMatchId}
                      user={user}
                      messages={chatMessages}
                      onMessagePosted={(m) =>
                        setChatMessages((prev) => (prev.some((x) => x.id === m.id) ? prev : [...prev, m]))
                      }
                      onRequireAuth={() => setAuthModalOpen(true)}
                    />
                  )}
                </div>
              </div>
            </div>
          </>
        )}
      </main>

      {authModalOpen && (
        <AuthModal
          onClose={() => setAuthModalOpen(false)}
          onSuccess={handleAuthSuccess}
        />
      )}

      {wicketToast && (
        <div className="wicket-toast" role="alert" aria-live="assertive">
          <div className="wicket-toast-title">{wicketToast.title}</div>
          <div className="wicket-toast-body">{wicketToast.body}</div>
        </div>
      )}
    </div>
  );
}
