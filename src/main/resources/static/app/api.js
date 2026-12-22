/* Thin API client: JWT bearer auth, transparent refresh-token rotation, consistent ApiResponse unwrapping. */
const Api = (() => {
  const BASE = '/api/v1';
  let access = sessionStorage.getItem('at');
  let refreshing = null;

  function session() { try { return JSON.parse(localStorage.getItem('session') || 'null'); } catch { return null; } }
  function save(tok) {
    access = tok.accessToken;
    sessionStorage.setItem('at', access);
    localStorage.setItem('rt', tok.refreshToken);
    localStorage.setItem('session', JSON.stringify(tok.user));
  }
  function clear() { access = null; sessionStorage.removeItem('at'); localStorage.removeItem('rt'); localStorage.removeItem('session'); }

  async function refresh() {
    const rt = localStorage.getItem('rt');
    if (!rt) throw new Error('Not logged in');
    if (!refreshing) {
      refreshing = fetch(BASE + '/auth/refresh', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ refreshToken: rt }) })
        .then(async r => { const b = await r.json().catch(() => ({})); if (!r.ok) { clear(); throw new Error(b.message || 'Session expired'); } save(b.data); })
        .finally(() => { refreshing = null; });
    }
    return refreshing;
  }

  async function raw(path, opts = {}, retry = true) {
    const headers = Object.assign({}, opts.headers || {});
    if (access) headers['Authorization'] = 'Bearer ' + access;
    if (opts.body && !(opts.body instanceof FormData) && typeof opts.body !== 'string') { headers['Content-Type'] = 'application/json'; opts.body = JSON.stringify(opts.body); }
    const res = await fetch(BASE + path, Object.assign({}, opts, { headers }));
    if (res.status === 401 && retry && localStorage.getItem('rt') && !path.startsWith('/auth/login')) {
      await refresh();
      return raw(path, opts, false);
    }
    return res;
  }

  async function call(method, path, body) {
    const res = await raw(path, { method, body });
    const b = await res.json().catch(() => ({}));
    if (!res.ok || b.success === false) {
      const err = new Error(b.message || ('HTTP ' + res.status));
      err.details = b.errors; err.status = res.status;
      if (res.status === 401) { clear(); location.hash = '#/login'; }
      throw err;
    }
    return b.data;
  }

  async function download(path, filename) {
    const res = await raw(path, { method: 'GET' });
    if (!res.ok) throw new Error('Download failed (' + res.status + ')');
    const blob = await res.blob();
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob); a.download = filename || 'download'; a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 2000);
  }

  return {
    session, save, clear, download,
    get: p => call('GET', p), post: (p, b) => call('POST', p, b), put: (p, b) => call('PUT', p, b), del: p => call('DELETE', p),
    upload: (p, form) => call('POST', p, form),
    async login(email, password) {
      const r = await fetch(BASE + '/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email, password }) });
      const b = await r.json().catch(() => ({}));
      if (!r.ok) throw new Error(b.message || 'Login failed');
      save(b.data); return b.data.user;
    },
    async logout() { try { await call('POST', '/auth/logout', { refreshToken: localStorage.getItem('rt') }); } catch (e) { /* ignore */ } clear(); },
  };
})();