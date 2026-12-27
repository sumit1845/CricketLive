import React, { useState, useEffect } from 'react';
import { api } from '../lib/api.js';
import { IconTrophy } from './Icons.jsx';

const BUCKETS = [
  { id: '0-5', label: '0–5', hint: 'Quiet over' },
  { id: '6-10', label: '6–10', hint: 'Steady over' },
  { id: '11+', label: '11+', hint: 'Big over' },
];

export default function PredictionsPanel({
  match,
  user,
  leaderboard,
  myPredictions,
  onPredictionSaved,
  onRequireAuth,
}) {
  const defaultOver = match?.currentPredictableOver || 1;
  const [selectedOver, setSelectedOver] = useState(defaultOver);
  const [bucket, setBucket] = useState('6-10');
  const [submitting, setSubmitting] = useState(false);
  const [feedback, setFeedback] = useState(null);

  useEffect(() => {
    setSelectedOver(match?.currentPredictableOver || 1);
  }, [match?.id, match?.currentPredictableOver]);

  if (!match) return null;
  const innings = match.currentInnings || 1;
  const alreadyPredicted = myPredictions.find(
    (p) => p.innings === innings && p.over === selectedOver
  );
  const matchEnded = match.status === 'COMPLETED';

  async function handleSubmit(e) {
    e.preventDefault();
    if (!user) {
      onRequireAuth();
      return;
    }
    setFeedback(null);
    setSubmitting(true);
    try {
      const pred = await api.placePrediction(match.id, {
        innings,
        over: Number(selectedOver),
        bucket,
      });
      onPredictionSaved(pred);
      setFeedback({ type: 'success', text: `Locked in "${bucket}" for Innings ${innings}, Over ${selectedOver}!` });
    } catch (err) {
      setFeedback({ type: 'error', text: err.message });
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <section className="panel" aria-label="Over predictions and leaderboard">
      <div className="panel-header">
        <h2 className="panel-title">
          <IconTrophy /> Over Predictions
        </h2>
        <span style={{ fontSize: 11, color: 'var(--text-dim)' }}>10 pts exact · 3 pts next</span>
      </div>
      <div className="panel-body">
        {feedback && (
          <div className={`banner ${feedback.type === 'success' ? 'banner-success' : 'banner-error'}`} role="alert">
            <span>{feedback.text}</span>
          </div>
        )}

        <form onSubmit={handleSubmit}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
            <label htmlFor="pred-over" style={{ fontSize: 12.5, fontWeight: 700, color: 'var(--text-muted)' }}>
              Predict Innings {innings} · Over
            </label>
            <select
              id="pred-over"
              className="select"
              style={{ width: 96, padding: '5px 8px' }}
              value={selectedOver}
              onChange={(e) => setSelectedOver(Number(e.target.value))}
              disabled={matchEnded}
            >
              {Array.from({ length: match.oversLimit }, (_, i) => i + 1).map((ov) => (
                <option key={ov} value={ov}>
                  Over {ov}
                </option>
              ))}
            </select>
          </div>

          <div className="bucket-grid" role="radiogroup" aria-label="Runs bucket">
            {BUCKETS.map((b) => (
              <button
                key={b.id}
                type="button"
                role="radio"
                aria-checked={bucket === b.id}
                className={`bucket-btn ${bucket === b.id ? 'selected' : ''}`}
                onClick={() => setBucket(b.id)}
                disabled={matchEnded || !!alreadyPredicted}
              >
                <strong>{b.label}</strong>
                <span>{b.hint}</span>
              </button>
            ))}
          </div>

          {matchEnded ? (
            <div className="empty-state" style={{ padding: '8px 0' }}>Match completed — predictions closed.</div>
          ) : alreadyPredicted ? (
            <div className="banner banner-warn" style={{ marginBottom: 0 }}>
              <span>
                Your pick for Over {selectedOver}: <strong>{alreadyPredicted.bucket}</strong>{' '}
                ({alreadyPredicted.status === 'SCORED' ? `${alreadyPredicted.pointsAwarded} pts` : 'awaiting over completion'})
              </span>
            </div>
          ) : (
            <button type="submit" className="btn btn-primary" style={{ width: '100%' }} disabled={submitting}>
              {!user ? 'Sign in to Predict' : submitting ? 'Submitting...' : `Lock "${bucket}" for Over ${selectedOver}`}
            </button>
          )}
        </form>

        {myPredictions.length > 0 && (
          <div className="pred-history">
            <div style={{ fontSize: 11, fontWeight: 800, color: 'var(--text-dim)', textTransform: 'uppercase' }}>
              Your Picks
            </div>
            {myPredictions.slice(0, 5).map((p) => (
              <div key={p.id} className="pred-row">
                <span>
                  Inn {p.innings} Ov {p.over}: <strong>{p.bucket}</strong>
                </span>
                <span className="tabular" style={{ color: p.status === 'SCORED' ? '#34d399' : 'var(--text-muted)', fontWeight: 700 }}>
                  {p.status === 'SCORED' ? `${p.actualRuns}r → +${p.pointsAwarded} pts` : 'Pending'}
                </span>
              </div>
            ))}
          </div>
        )}

        <div style={{ marginTop: 16, paddingTop: 12, borderTop: '1px solid var(--border)' }}>
          <div style={{ fontSize: 11.5, fontWeight: 800, color: 'var(--text-muted)', textTransform: 'uppercase', marginBottom: 8 }}>
            Live Leaderboard
          </div>
          {leaderboard.length === 0 ? (
            <div className="empty-state" style={{ padding: '12px 0' }}>
              No predictions yet. Be the first on the board!
            </div>
          ) : (
            <div className="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>#</th>
                    <th>Fan</th>
                    <th className="num">Exact</th>
                    <th className="num">Pts</th>
                  </tr>
                </thead>
                <tbody>
                  {leaderboard.slice(0, 8).map((row) => (
                    <tr key={row.userId}>
                      <td className="tabular">{row.rank}</td>
                      <td>
                        <strong>{row.name}</strong>
                      </td>
                      <td className="num">{row.exactHits}</td>
                      <td className="num"><strong>{row.totalPoints}</strong></td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
      </div>
    </section>
  );
}
