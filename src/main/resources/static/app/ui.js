/* Shared UI helpers (exposed as window.UI). */
window.UI = (() => {
  const $ = (sel, root = document) => root.querySelector(sel);
  const $$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));
  const h = v => v == null ? '' : String(v).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const dt = v => v ? new Date(v).toLocaleString() : '-';
  const badge = s => `<span class="badge s-${h(s)}">${h(s)}</span>`;
  const content = () => $('#content');

  function toast(msg, err) {
    const t = $('#toast'); t.textContent = msg; t.className = 'toast' + (err ? ' err' : '');
    clearTimeout(t._t); t._t = setTimeout(() => t.classList.add('hidden'), 4000);
  }
  function fail(e) {
    let m = e.message || String(e);
    if (e.details && typeof e.details === 'object') m += ' - ' + Object.entries(e.details).map(([k, v]) => k + ': ' + v).join('; ');
    toast(m, true);
  }
  function openModal(title, html, onMount) {
    $('#modal-title').textContent = title; $('#modal-body').innerHTML = html; $('#modal').classList.remove('hidden');
    if (onMount) onMount($('#modal-body'));
  }
  function closeModal() { $('#modal').classList.add('hidden'); $('#modal-body').innerHTML = ''; }
  function formData(form) {
    const o = {};
    new FormData(form).forEach((v, k) => { if (!(v instanceof File)) o[k] = typeof v === 'string' ? v.trim() : v; });
    return o;
  }
  function parseKV(text) {
    const o = {};
    (text || '').split('\n').map(l => l.trim()).filter(Boolean).forEach(l => { const i = l.indexOf('='); if (i > 0) o[l.slice(0, i).trim()] = l.slice(i + 1).trim(); });
    return o;
  }
  function pager(p, cb) {
    const wrap = document.createElement('div'); wrap.className = 'pager';
    wrap.innerHTML = `<span class="muted">${p.totalElements} items &middot; page ${p.page + 1} / ${Math.max(p.totalPages, 1)}</span>
      <button class="btn btn-sm" data-p="prev" ${p.page <= 0 ? 'disabled' : ''}>Prev</button>
      <button class="btn btn-sm" data-p="next" ${p.page + 1 >= p.totalPages ? 'disabled' : ''}>Next</button>`;
    wrap.querySelector('[data-p=prev]').onclick = () => cb(p.page - 1);
    wrap.querySelector('[data-p=next]').onclick = () => cb(p.page + 1);
    return wrap;
  }
  const user = () => Api.session();
  const isAdmin = () => (user() || {}).role === 'SYSTEM_ADMIN';
  const qs = () => new URLSearchParams((location.hash.split('?')[1]) || '');
  const list = x => Array.isArray(x) ? x : (x && x.content) || [];
  const state = { pollTimer: null };
  const poll = (fn, ms) => { clearTimeout(state.pollTimer); state.pollTimer = setTimeout(fn, ms); };

  return { $, $$, h, dt, badge, content, toast, fail, openModal, closeModal, formData, parseKV, pager, user, isAdmin, qs, list, state, poll };
})();
