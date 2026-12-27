import React, { useState, useRef, useEffect } from 'react';
import { api } from '../lib/api.js';
import { IconChat, IconSend } from './Icons.jsx';

export default function FanChat({ matchId, user, messages, onMessagePosted, onRequireAuth }) {
  const [text, setText] = useState('');
  const [sending, setSending] = useState(false);
  const [error, setError] = useState(null);
  const listRef = useRef(null);

  useEffect(() => {
    if (listRef.current) {
      listRef.current.scrollTop = listRef.current.scrollHeight;
    }
  }, [messages.length]);

  async function handleSend(e) {
    e.preventDefault();
    if (!user) {
      onRequireAuth();
      return;
    }
    const clean = text.trim();
    if (!clean) return;
    setError(null);
    setSending(true);
    try {
      const saved = await api.postChat(matchId, clean);
      setText('');
      onMessagePosted(saved);
    } catch (err) {
      if (err.status === 422) {
        setError({ kind: 'moderation', text: `Blocked by AI moderation (422): ${err.message}` });
      } else if (err.status === 429) {
        setError({ kind: 'ratelimit', text: err.message });
      } else {
        setError({ kind: 'error', text: err.message });
      }
    } finally {
      setSending(false);
    }
  }

  return (
    <section className="panel" aria-label="Moderated fan chat">
      <div className="panel-header">
        <h2 className="panel-title">
          <IconChat /> Fan Chat
        </h2>
        <span style={{ fontSize: 11, color: 'var(--text-dim)' }}>5/10s limit · AI moderated</span>
      </div>
      <div className="panel-body">
        <div ref={listRef} className="chat-list" role="log" aria-live="polite" aria-relevant="additions">
          {messages.length === 0 ? (
            <div className="empty-state">No messages yet. Cheer on your team!</div>
          ) : (
            messages.map((m) => (
              <div key={m.id} className="chat-msg">
                <div className="chat-msg-head">
                  <span className="chat-msg-author">
                    {m.userName}{' '}
                    {m.userRole === 'admin' && (
                      <span className="pill pill-admin" style={{ padding: '1px 6px', fontSize: 9.5 }}>ADMIN</span>
                    )}
                  </span>
                  <span>
                    {new Date(m.createdAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}
                  </span>
                </div>
                <div className="chat-msg-body">{m.text}</div>
              </div>
            ))
          )}
        </div>

        {error && (
          <div
            className={`banner ${error.kind === 'moderation' ? 'banner-error' : 'banner-warn'}`}
            role="alert"
            style={{ padding: '8px 10px', fontSize: 12 }}
          >
            <span>{error.text}</span>
          </div>
        )}

        <form onSubmit={handleSend} className="input-row">
          <label htmlFor="chat-input" className="sr-only">Send a chat message</label>
          <input
            id="chat-input"
            className="input"
            type="text"
            maxLength={400}
            placeholder={user ? 'Say something about the match...' : 'Sign in to join fan chat...'}
            value={text}
            onChange={(e) => setText(e.target.value)}
            disabled={sending}
          />
          <button type="submit" className="btn btn-primary" disabled={sending} aria-label="Send message">
            <IconSend />
          </button>
        </form>
      </div>
    </section>
  );
}
