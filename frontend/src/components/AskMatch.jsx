import React, { useState, useRef } from 'react';
import { api } from '../lib/api.js';
import { IconMic, IconSpark } from './Icons.jsx';

const QUICK_QUESTIONS = [
  'Who is the top scorer?',
  'Who took the most wickets?',
  'Current score and run rate?',
  'How many runs in over 2?',
  'Any extras so far?',
  'What is the weather tomorrow?',
];

export default function AskMatch({ matchId }) {
  const [question, setQuestion] = useState('');
  const [loading, setLoading] = useState(false);
  const [result, setResult] = useState(null);
  const [error, setError] = useState('');
  const [listening, setListening] = useState(false);
  const recognitionRef = useRef(null);

  const SpeechRec = typeof window !== 'undefined'
    ? window.SpeechRecognition || window.webkitSpeechRecognition
    : null;

  async function ask(qText) {
    const q = (qText ?? question).trim();
    if (!q) return;
    setQuestion(q);
    setError('');
    setLoading(true);
    try {
      const res = await api.askMatch(matchId, q);
      setResult(res);
    } catch (err) {
      setError(err.message);
    } finally {
      setLoading(false);
    }
  }

  function handleVoiceToggle() {
    if (!SpeechRec) {
      setError('Voice recognition is not supported in this browser.');
      return;
    }
    if (listening && recognitionRef.current) {
      recognitionRef.current.stop();
      setListening(false);
      return;
    }
    const rec = new SpeechRec();
    rec.lang = 'en-US';
    rec.interimResults = false;
    rec.maxAlternatives = 1;
    rec.onstart = () => setListening(true);
    rec.onerror = () => setListening(false);
    rec.onend = () => setListening(false);
    rec.onresult = (event) => {
      const transcript = event.results?.[0]?.[0]?.transcript;
      if (transcript) {
        ask(transcript);
      }
    };
    recognitionRef.current = rec;
    rec.start();
  }

  return (
    <section className="panel" aria-label="Ask the match AI">
      <div className="panel-header">
        <h2 className="panel-title">
          <IconSpark /> Ask the Match
        </h2>
        <span style={{ fontSize: 11, color: 'var(--text-dim)' }}>Grounded in DB</span>
      </div>
      <div className="panel-body">
        <form
          onSubmit={(e) => {
            e.preventDefault();
            ask();
          }}
          className="input-row"
        >
          <label htmlFor="ask-input" className="sr-only">Ask a question about this match</label>
          <input
            id="ask-input"
            className="input"
            type="text"
            placeholder="e.g. Who is the top scorer?"
            value={question}
            onChange={(e) => setQuestion(e.target.value)}
            disabled={loading}
          />
          {SpeechRec && (
            <button
              type="button"
              className={`btn mic-btn ${listening ? 'listening' : ''}`}
              onClick={handleVoiceToggle}
              title={listening ? 'Stop listening' : 'Voice Ask the Match'}
              aria-label={listening ? 'Stop voice input' : 'Ask using voice'}
            >
              <IconMic />
            </button>
          )}
          <button type="submit" className="btn btn-primary" disabled={loading}>
            {loading ? '...' : 'Ask'}
          </button>
        </form>

        <div className="chip-row" aria-label="Suggested questions">
          {QUICK_QUESTIONS.map((q) => (
            <button key={q} type="button" className="quick-chip" onClick={() => ask(q)} disabled={loading}>
              {q}
            </button>
          ))}
        </div>

        {error && (
          <div className="banner banner-error" role="alert">
            <span>{error}</span>
          </div>
        )}

        {result && (
          <div className={`ask-answer ${result.grounded ? 'grounded' : 'refused'}`} aria-live="polite">
            <div className="ask-badge-row">
              <span className={`pill ${result.grounded ? 'pill-live' : 'pill-reconnecting'}`} style={{ padding: '2px 8px', fontSize: 10 }}>
                {result.grounded ? 'VERIFIED FROM MATCH DATA' : 'REFUSED — NOT IN DATA'}
              </span>
              {result.sources?.length > 0 && (
                <span style={{ color: 'var(--text-dim)', fontSize: 10.5 }}>
                  Source: {result.sources.join(', ')}
                </span>
              )}
            </div>
            <div style={{ fontSize: 13.5 }}>{result.answer}</div>
          </div>
        )}
      </div>
    </section>
  );
}
