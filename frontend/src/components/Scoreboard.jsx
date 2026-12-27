import React, { useState } from 'react';
import { IconSpark } from './Icons.jsx';

function chipClass(ball) {
  if (ball.wicket) return 'ball-chip b-w';
  if (ball.extraType === 'WIDE' || ball.extraType === 'NO_BALL' || ball.extraType === 'BYE' || ball.extraType === 'LEG_BYE') {
    return 'ball-chip b-ex';
  }
  if (ball.runsOffBat === 6) return 'ball-chip b-6';
  if (ball.runsOffBat === 4) return 'ball-chip b-4';
  return 'ball-chip';
}

function chipLabel(ball) {
  if (ball.wicket) return ball.totalRuns > 0 ? `W+${ball.totalRuns}` : 'W';
  if (ball.extraType === 'WIDE') return ball.extras > 1 ? `${ball.extras}wd` : 'wd';
  if (ball.extraType === 'NO_BALL') return ball.runsOffBat > 0 ? `nb+${ball.runsOffBat}` : 'nb';
  if (ball.extraType === 'BYE') return `${ball.extras}b`;
  if (ball.extraType === 'LEG_BYE') return `${ball.extras}lb`;
  return String(ball.runsOffBat);
}

function statusPill(status) {
  if (status === 'LIVE') {
    return (
      <span className="pill pill-live">
        <span className="pulse-dot" /> LIVE
      </span>
    );
  }
  if (status === 'INNINGS_BREAK') return <span className="pill pill-reconnecting">INNINGS BREAK</span>;
  if (status === 'COMPLETED') return <span className="pill pill-completed">COMPLETED</span>;
  return <span className="pill pill-upcoming">UPCOMING</span>;
}

export default function Scoreboard({
  detail,
  balls,
  user,
  latestSeqId,
  onSimulate,
  onToggleAutoSim,
  simBusy,
  simError,
  wsStatus,
}) {
  const [cardTab, setCardTab] = useState('batting');
  const [selectedInnings, setSelectedInnings] = useState(null);

  if (!detail) return null;
  const { match, innings, currentBatsman, currentNonStriker, currentBowler } = detail;

  const activeInningsNum = selectedInnings || match.currentInnings || 1;
  const activeCard = innings.find((i) => i.innings === activeInningsNum) || innings[innings.length - 1];
  const recentStrip = [...balls].slice(-14);
  const feedItems = [...balls].reverse().slice(0, 35);
  const isAdmin = user?.role === 'admin';

  return (
    <div className="stack">
      {/* Hero Scoreboard */}
      <section className="hero-score" aria-label="Live scoreboard">
        <div className="hero-top">
          <div>
            <h1 className="hero-match-title">{match.title}</h1>
            <div className="hero-venue">{match.venue} · {match.oversLimit}-over match · seq #{match.lastSeq}</div>
          </div>
          <div style={{ display: 'flex', gap: 6, alignItems: 'center', flexWrap: 'wrap' }}>
            {statusPill(match.status)}
            {wsStatus === 'live' && <span className="pill pill-live">WS Synced</span>}
          </div>
        </div>

        <div className="hero-main-row" aria-live="polite" aria-atomic="true">
          <div>
            <div style={{ fontSize: 12, color: 'var(--text-muted)', fontWeight: 700, marginBottom: 2 }}>
              {match.battingTeam} · Innings {match.currentInnings}
            </div>
            <div>
              <span className="hero-runs tabular">
                {match.runs}/{match.wickets}
              </span>
              <span className="hero-overs tabular">({match.overs} / {match.oversLimit} ov)</span>
            </div>
          </div>

          <div className="hero-stats">
            <div className="stat-chip">
              <div className="stat-label">CRR</div>
              <div className="stat-value tabular">{Number(match.runRate || 0).toFixed(2)}</div>
            </div>
            {match.targetRuns != null && (
              <>
                <div className="stat-chip">
                  <div className="stat-label">Target</div>
                  <div className="stat-value tabular">{match.targetRuns}</div>
                </div>
                <div className="stat-chip">
                  <div className="stat-label">Need</div>
                  <div className="stat-value tabular">{match.runsNeeded} off {match.ballsRemaining}</div>
                </div>
                <div className="stat-chip">
                  <div className="stat-label">RRR</div>
                  <div className="stat-value tabular">{Number(match.requiredRunRate || 0).toFixed(2)}</div>
                </div>
              </>
            )}
          </div>
        </div>

        {match.resultText && (
          <div className="banner banner-success" style={{ marginTop: 12, marginBottom: 0 }}>
            <strong>{match.resultText}</strong>
          </div>
        )}

        {match.status !== 'COMPLETED' && (
          <div className="crease-bar">
            <div className="crease-item">Striker: <strong>{currentBatsman} *</strong></div>
            <div className="crease-item">Non-striker: <strong>{currentNonStriker}</strong></div>
            <div className="crease-item">Bowler: <strong>{currentBowler}</strong></div>
          </div>
        )}

        <div className="ball-strip" aria-label="Recent deliveries">
          <span style={{ fontSize: 11, color: 'var(--text-dim)', fontWeight: 700, flexShrink: 0, marginRight: 2 }}>
            RECENT
          </span>
          {recentStrip.length === 0 ? (
            <span style={{ fontSize: 12, color: 'var(--text-muted)' }}>Waiting for first delivery...</span>
          ) : (
            recentStrip.map((b) => (
              <span
                key={b.seq}
                className={`${chipClass(b)} ${b.seq === latestSeqId ? 'is-new' : ''}`}
                title={`Seq #${b.seq} (${b.overLabel}) — ${b.commentary || `${b.totalRuns} runs`}`}
              >
                {chipLabel(b)}
              </span>
            ))
          )}
        </div>
      </section>

      {/* Admin Controls */}
      {isAdmin && (
        <section className="admin-bar" aria-label="Admin simulation controls">
          <span className="admin-label">Admin Sim</span>
          <button className="btn btn-primary btn-sm" disabled={simBusy || match.status === 'COMPLETED'} onClick={() => onSimulate({})}>
            Bowl Next Ball
          </button>
          <button className="btn btn-sm" disabled={simBusy || match.status === 'COMPLETED'} onClick={() => onSimulate({ event: 'DOT' })}>
            0
          </button>
          <button className="btn btn-amber btn-sm" disabled={simBusy || match.status === 'COMPLETED'} onClick={() => onSimulate({ event: 'FOUR' })}>
            4
          </button>
          <button className="btn btn-violet btn-sm" disabled={simBusy || match.status === 'COMPLETED'} onClick={() => onSimulate({ event: 'SIX' })}>
            6
          </button>
          <button className="btn btn-danger btn-sm" disabled={simBusy || match.status === 'COMPLETED'} onClick={() => onSimulate({ event: 'WICKET' })}>
            W
          </button>
          <button className="btn btn-sm" disabled={simBusy || match.status === 'COMPLETED'} onClick={() => onSimulate({ event: 'WIDE' })}>
            WD
          </button>
          <button className="btn btn-sm" disabled={simBusy || match.status === 'COMPLETED'} onClick={() => onSimulate({ count: 6 })}>
            +6 Balls
          </button>
          <button
            className={`btn btn-sm ${match.autoSimulating ? 'btn-danger' : 'btn-violet'}`}
            disabled={simBusy || match.status === 'COMPLETED'}
            onClick={() => onToggleAutoSim(!match.autoSimulating)}
          >
            {match.autoSimulating ? 'Stop Auto-Feed' : 'Start Auto-Feed'}
          </button>
          {simError && <span style={{ color: '#fda4af', fontSize: 12 }}>{simError}</span>}
        </section>
      )}

      {/* G2 Innings Summaries */}
      {(match.innings1Summary || match.innings2Summary) && (
        <div className="stack">
          {[match.innings1Summary, match.innings2Summary].filter(Boolean).map((sum) => (
            <section key={sum.innings} className="summary-card" aria-label={`Innings ${sum.innings} AI summary`}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 11, fontWeight: 800, color: 'var(--sky)', marginBottom: 4 }}>
                <IconSpark /> AI INNINGS {sum.innings} SUMMARY · 3 HIGHLIGHTS
              </div>
              <p className="summary-headline">{sum.headline}</p>
              <ul className="summary-list">
                {sum.highlights.map((h, idx) => (
                  <li key={idx}>{h}</li>
                ))}
              </ul>
            </section>
          ))}
        </div>
      )}

      {/* Ball-by-Ball Commentary Feed */}
      <section className="panel" aria-label="Ball-by-ball commentary">
        <div className="panel-header">
          <h2 className="panel-title">Live Commentary</h2>
          <span style={{ fontSize: 11.5, color: 'var(--text-dim)' }}>{balls.length} deliveries synced</span>
        </div>
        <div className="panel-body">
          {feedItems.length === 0 ? (
            <div className="empty-state">
              No balls bowled yet. {isAdmin ? 'Click "Bowl Next Ball" to start the match!' : 'Live updates will stream here automatically.'}
            </div>
          ) : (
            <div className="feed-list" role="log" aria-live="polite" aria-relevant="additions">
              {feedItems.map((b) => (
                <div key={b.seq} className="feed-item">
                  <div className="feed-meta">
                    <span className={chipClass(b)} style={{ minWidth: 32, height: 28, fontSize: 11 }}>
                      {chipLabel(b)}
                    </span>
                    <span className="feed-over tabular">{b.overLabel}</span>
                  </div>
                  <div style={{ flex: 1, minWidth: 0 }}>
                    <div className="feed-text">
                      {b.commentary && b.commentary.trim()
                        ? b.commentary
                        : `${b.bowler} to ${b.batsman}: ${b.totalRuns} run${b.totalRuns === 1 ? '' : 's'} (generating AI commentary...)`}
                    </div>
                    <div className="feed-sub tabular">
                      seq #{b.seq} · Innings {b.innings} · {b.inningsRunsAfter}/{b.inningsWicketsAfter} ({b.oversDisplayAfter} ov)
                    </div>
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      </section>

      {/* Full Scorecard */}
      <section className="panel" aria-label="Full scorecard">
        <div className="panel-header" style={{ flexWrap: 'wrap' }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
            <h2 className="panel-title">Scorecard</h2>
            {innings.length > 1 && (
              <div className="subtabs" role="tablist" aria-label="Select innings">
                {innings.map((inn) => (
                  <button
                    key={inn.innings}
                    role="tab"
                    aria-selected={activeCard?.innings === inn.innings}
                    className={`subtab ${activeCard?.innings === inn.innings ? 'active' : ''}`}
                    onClick={() => setSelectedInnings(inn.innings)}
                  >
                    {inn.battingTeam} ({inn.runs}/{inn.wickets})
                  </button>
                ))}
              </div>
            )}
          </div>
          <div className="subtabs" role="tablist" aria-label="Scorecard view">
            {['batting', 'bowling', 'overs'].map((t) => (
              <button
                key={t}
                role="tab"
                aria-selected={cardTab === t}
                className={`subtab ${cardTab === t ? 'active' : ''}`}
                onClick={() => setCardTab(t)}
              >
                {t.charAt(0).toUpperCase() + t.slice(1)}
              </button>
            ))}
          </div>
        </div>
        <div className="panel-body">
          {!activeCard || (activeCard.batting.length === 0 && activeCard.bowling.length === 0) ? (
            <div className="empty-state">Scorecard populates as soon as the first delivery is bowled.</div>
          ) : cardTab === 'batting' ? (
            <div className="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>Batter</th>
                    <th className="num">R</th>
                    <th className="num">B</th>
                    <th className="num">4s</th>
                    <th className="num">6s</th>
                    <th className="num">SR</th>
                  </tr>
                </thead>
                <tbody>
                  {activeCard.batting.map((bt) => (
                    <tr key={bt.name}>
                      <td>
                        <strong>{bt.name}</strong>
                        <span className="dismissal-text">{bt.dismissal}</span>
                      </td>
                      <td className="num"><strong>{bt.runs}</strong></td>
                      <td className="num">{bt.balls}</td>
                      <td className="num">{bt.fours}</td>
                      <td className="num">{bt.sixes}</td>
                      <td className="num">{bt.strikeRate.toFixed(1)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              <div style={{ fontSize: 12, color: 'var(--text-muted)', marginTop: 10 }}>
                Extras: <strong>{activeCard.extras}</strong> (wd {activeCard.wides}, nb {activeCard.noBalls}, b {activeCard.byes}, lb {activeCard.legByes})
              </div>
              {activeCard.fallOfWickets.length > 0 && (
                <div style={{ fontSize: 12, color: 'var(--text-muted)', marginTop: 6 }}>
                  Fall of wickets:{' '}
                  {activeCard.fallOfWickets
                    .map((f) => `${f.wicketNumber}-${f.score} (${f.batsman}, ${f.overs})`)
                    .join(' · ')}
                </div>
              )}
            </div>
          ) : cardTab === 'bowling' ? (
            <div className="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>Bowler</th>
                    <th className="num">O</th>
                    <th className="num">R</th>
                    <th className="num">W</th>
                    <th className="num">WD</th>
                    <th className="num">NB</th>
                    <th className="num">Econ</th>
                  </tr>
                </thead>
                <tbody>
                  {activeCard.bowling.map((bo) => (
                    <tr key={bo.name}>
                      <td><strong>{bo.name}</strong></td>
                      <td className="num">{bo.overs}</td>
                      <td className="num">{bo.runsConceded}</td>
                      <td className="num"><strong>{bo.wickets}</strong></td>
                      <td className="num">{bo.wides}</td>
                      <td className="num">{bo.noBalls}</td>
                      <td className="num">{bo.economy.toFixed(2)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
              {activeCard.oversList.map((ov) => (
                <div key={ov.over} className="pred-row">
                  <span>
                    <strong>Over {ov.over}</strong> ({ov.completed ? 'completed' : `${ov.legalBalls}/6 legal`})
                  </span>
                  <span style={{ color: 'var(--text-muted)' }}>{ov.balls.join(' · ')}</span>
                  <strong className="tabular">{ov.runs} runs{ov.wickets > 0 ? `, ${ov.wickets}w` : ''}</strong>
                </div>
              ))}
            </div>
          )}
        </div>
      </section>
    </div>
  );
}
