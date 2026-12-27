const API_BASE = import.meta.env.VITE_API_BASE || '';

export class ApiError extends Error {
  constructor(status, error, message, details = [], retryAfter = null) {
    super(message || error || `Request failed (${status})`);
    this.status = status;
    this.error = error;
    this.details = details;
    this.retryAfter = retryAfter;
  }
}

export function getStoredToken() {
  try {
    return localStorage.getItem('cricketlive_token') || '';
  } catch {
    return '';
  }
}

export function setStoredAuth(token, user) {
  try {
    if (token) localStorage.setItem('cricketlive_token', token);
    else localStorage.removeItem('cricketlive_token');
    if (user) localStorage.setItem('cricketlive_user', JSON.stringify(user));
    else localStorage.removeItem('cricketlive_user');
  } catch {}
}

export function getStoredUser() {
  try {
    const raw = localStorage.getItem('cricketlive_user');
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
}

export function cacheMatchDetail(matchId, detail) {
  try {
    localStorage.setItem(`cricketlive_cache_match_${matchId}`, JSON.stringify({
      savedAt: new Date().toISOString(),
      detail,
    }));
  } catch {}
}

export function loadCachedMatchDetail(matchId) {
  try {
    const raw = localStorage.getItem(`cricketlive_cache_match_${matchId}`);
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
}

async function request(path, options = {}) {
  const token = getStoredToken();
  const headers = {
    'Content-Type': 'application/json',
    ...(options.headers || {}),
  };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }

  const res = await fetch(`${API_BASE}${path}`, {
    ...options,
    headers,
  });

  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = null;
  }

  if (!res.ok) {
    const retryAfterHeader = res.headers.get('Retry-After');
    throw new ApiError(
      res.status,
      data?.error || res.statusText,
      data?.reason || data?.message || `HTTP ${res.status}`,
      data?.details || [],
      retryAfterHeader ? Number(retryAfterHeader) : null
    );
  }
  return data;
}

export const api = {
  health: () => request('/api/health'),
  signup: (payload) => request('/api/auth/signup', { method: 'POST', body: JSON.stringify(payload) }),
  login: (payload) => request('/api/auth/login', { method: 'POST', body: JSON.stringify(payload) }),
  me: () => request('/api/auth/me'),
  getMatches: () => request('/api/matches'),
  getMatch: (id) => request(`/api/matches/${id}`),
  getBallsSince: (id, since = 0) => request(`/api/matches/${id}/balls?since=${since}`),
  placePrediction: (id, payload) =>
    request(`/api/matches/${id}/predictions`, { method: 'POST', body: JSON.stringify(payload) }),
  getMyPredictions: (id) => request(`/api/matches/${id}/predictions/me`),
  getLeaderboard: (id) => request(`/api/matches/${id}/leaderboard`),
  getChat: (id) => request(`/api/matches/${id}/chat`),
  postChat: (id, text) =>
    request(`/api/matches/${id}/chat`, { method: 'POST', body: JSON.stringify({ text }) }),
  askMatch: (id, question) =>
    request(`/api/matches/${id}/ask`, { method: 'POST', body: JSON.stringify({ question }) }),
  simulate: (id, payload = {}) =>
    request(`/api/matches/${id}/simulate`, { method: 'POST', body: JSON.stringify(payload) }),
  autoSimulate: (id, enabled, intervalMs = 1800) =>
    request(`/api/matches/${id}/auto-simulate`, {
      method: 'POST',
      body: JSON.stringify({ enabled, intervalMs }),
    }),
};
