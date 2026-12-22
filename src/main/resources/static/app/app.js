/* Shell: auth pages, dashboard, profile, role-based menu and hash router. */
(() => {
  const { $, $$, h, content, toast, fail, closeModal, formData, user, isAdmin, qs, state } = UI;

  const MENU = {
    SYSTEM_ADMIN: [
      ['Overview', [['#/dashboard', 'Dashboard']]],
      ['Administration', [['#/users', 'Users'], ['#/audit', 'Audit Logs']]],
      ['Templates', [['#/templates', 'Email Templates'], ['#/headers', 'Common Headers'], ['#/footers', 'Common Footers']]],
      ['Recipients', [['#/groups', 'Recipient Groups']]],
      ['Campaigns', [['#/jobs/new', 'New Email Job'], ['#/jobs', 'Email Jobs']]],
      ['Account', [['#/profile', 'My Profile']]],
    ],
    MAILER: [
      ['Overview', [['#/dashboard', 'Dashboard']]],
      ['Recipients', [['#/groups', 'My Groups']]],
      ['Templates', [['#/templates', 'Available Templates']]],
      ['Campaigns', [['#/jobs/new', 'New Email Job'], ['#/jobs', 'My Jobs']]],
      ['Account', [['#/profile', 'My Profile']]],
    ],
  };

  function renderMenu() {
    const u = user();
    $('#menu').innerHTML = (MENU[u.role] || []).map(([sec, items]) =>
      `<div class="sec">${h(sec)}</div>` + items.map(([href, label]) => `<a href="${href}">${h(label)}</a>`).join('')).join('');
    $('#who').innerHTML = `<b>${h(u.fullName)}</b><br>${h(u.email)}`;
    $('#role-badge').textContent = u.role === 'SYSTEM_ADMIN' ? 'System Admin' : 'Mailer';
    const path = location.hash.split('?')[0];
    let best = null;
    $$('#menu a').forEach(a => { const href = a.getAttribute('href'); if ((path === href || path.startsWith(href + '/')) && (!best || href.length > best.getAttribute('href').length)) best = a; });
    if (best) best.classList.add('active');
  }

  function authView(html, bind) {
    $('#app-view').classList.add('hidden');
    const v = $('#auth-view'); v.classList.remove('hidden');
    v.innerHTML = `<div class="auth-box"><h2>&#9993; BulkMail</h2><p class="muted">Enterprise Bulk Email Management</p>${html}</div>`;
    bind(v);
  }

  function login() {
    authView(`<form id="f"><label>Email</label><input name="email" type="email" required autocomplete="username">
      <label>Password</label><input name="password" type="password" required autocomplete="current-password">
      <div class="err-box" id="err"></div><button class="btn btn-primary w100 mt">Sign in</button></form>
      <p class="mt"><a href="#/forgot-password">Forgot password?</a></p>`, v => {
      $('#f', v).onsubmit = async e => {
        e.preventDefault(); const d = formData(e.target);
        try { await Api.login(d.email, d.password); location.hash = '#/dashboard'; } catch (er) { $('#err', v).textContent = er.message; }
      };
    });
  }

  function forgot() {
    authView(`<form id="f"><label>Account email</label><input name="email" type="email" required>
      <div class="err-box" id="err"></div><button class="btn btn-primary w100 mt">Send reset link</button></form><p class="mt"><a href="#/login">Back to login</a></p>`, v => {
      $('#f', v).onsubmit = async e => {
        e.preventDefault();
        try { await Api.post('/auth/forgot-password', formData(e.target)); $('#err', v).style.color = '#166534'; $('#err', v).textContent = 'If the account exists, a reset link has been emailed.'; }
        catch (er) { $('#err', v).textContent = er.message; }
      };
    });
  }

  function reset() {
    authView(`<form id="f"><label>Reset token</label><input name="token" value="${h(qs().get('token') || '')}" required>
      <label>New password</label><input name="newPassword" type="password" required>
      <p class="muted">Min 8 chars incl. upper, lower, digit and special character.</p>
      <div class="err-box" id="err"></div><button class="btn btn-primary w100 mt">Reset password</button></form><p class="mt"><a href="#/login">Back to login</a></p>`, v => {
      $('#f', v).onsubmit = async e => {
        e.preventDefault();
        try { await Api.post('/auth/reset-password', formData(e.target)); toast('Password reset. Please sign in.'); location.hash = '#/login'; } catch (er) { $('#err', v).textContent = er.message; }
      };
    });
  }

  async function dashboard() {
    const c = content();
    c.innerHTML = '<div class="grid g4" id="stats"></div><div class="card mt"><h3>Recent jobs</h3><div id="recent"></div></div>';
    const calls = [Api.get('/email/jobs?size=8'), Api.get('/groups?size=1'), Api.get('/templates?size=1')];
    if (isAdmin()) calls.push(Api.get('/users?size=1'));
    const [jobs, groups, tpls, users] = await Promise.all(calls);
    const running = jobs.content.filter(j => ['CREATED', 'QUEUED', 'PROCESSING', 'RESUMED'].includes(j.status)).length;
    const sent = jobs.content.reduce((a, j) => a + j.progress.sent, 0);
    const failed = jobs.content.reduce((a, j) => a + j.progress.failed, 0);
    const stats = [[isAdmin() ? 'All jobs' : 'My jobs', jobs.totalElements], ['Running (recent)', running], ['Sent (recent)', sent], ['Failed (recent)', failed],
      [isAdmin() ? 'Groups' : 'My groups', groups.totalElements], [isAdmin() ? 'Templates' : 'Available templates', tpls.totalElements]];
    if (users) stats.push(['Users', users.totalElements]);
    $('#stats').innerHTML = stats.map(([l, v]) => `<div class="stat"><div class="l">${h(l)}</div><div class="v">${h(v)}</div></div>`).join('');
    $('#recent').innerHTML = Pages.jobsTable(jobs.content);
  }

  async function profile() {
    const me = await Api.get('/auth/me');
    content().innerHTML = `<div class="grid g2"><div class="card"><h3>Profile</h3><form id="pf">
      <label>Email</label><input value="${h(me.email)}" disabled><label>Role</label><input value="${h(me.role)}" disabled>
      <label>Full name</label><input name="fullName" value="${h(me.fullName)}"><label>Phone</label><input name="phone" value="${h(me.phone)}">
      <label>Department</label><input name="department" value="${h(me.department)}"><button class="btn btn-primary mt">Save profile</button></form></div>
      <div class="card"><h3>Change password</h3><form id="cp"><label>Current password</label><input name="currentPassword" type="password" required>
      <label>New password</label><input name="newPassword" type="password" required><p class="muted">Changing the password signs out all sessions.</p>
      <button class="btn btn-primary mt">Change password</button></form></div></div>`;
    $('#pf').onsubmit = async e => {
      e.preventDefault();
      try { const u = await Api.put('/auth/me', formData(e.target)); localStorage.setItem('session', JSON.stringify(u)); renderMenu(); toast('Profile updated'); } catch (er) { fail(er); }
    };
    $('#cp').onsubmit = async e => {
      e.preventDefault();
      try { await Api.post('/auth/change-password', formData(e.target)); toast('Password changed. Please sign in again.'); await Api.logout(); location.hash = '#/login'; } catch (er) { fail(er); }
    };
  }

  // [pattern, title, handler, adminOnly]
  const routes = [
    [/^#\/dashboard$/, 'Dashboard', () => dashboard()],
    [/^#\/profile$/, 'My Profile', () => profile()],
    [/^#\/users$/, 'User Management', () => Pages.users(), true],
    [/^#\/audit$/, 'Audit Logs', () => Pages.audit(), true],
    [/^#\/headers$/, 'Common Headers', () => Pages.components('headers'), true],
    [/^#\/footers$/, 'Common Footers', () => Pages.components('footers'), true],
    [/^#\/templates$/, 'Email Templates', () => Pages.templates()],
    [/^#\/templates\/new$/, 'New Template', () => Pages.templateEdit(null), true],
    [/^#\/templates\/([^/]+)\/edit$/, 'Edit Template', m => Pages.templateEdit(m[1]), true],
    [/^#\/templates\/([^/]+)$/, 'Template Details', m => Pages.templateDetail(m[1])],
    [/^#\/groups$/, 'Recipient Groups', () => Pages.groups()],
    [/^#\/groups\/([^/]+)$/, 'Group Recipients', m => Pages.groupDetail(m[1])],
    [/^#\/jobs\/new$/, 'New Email Job', () => Pages.newJob()],
    [/^#\/jobs$/, 'Email Jobs', () => Pages.jobs()],
    [/^#\/jobs\/([^/]+)$/, 'Job Monitor', m => Pages.jobDetail(m[1])],
  ];

  async function route() {
    clearTimeout(state.pollTimer); closeModal();
    const path = location.hash.split('?')[0] || '#/';
    if (path === '#/login') return login();
    if (path === '#/forgot-password') return forgot();
    if (path === '#/reset-password') return reset();
    if (!user() || !localStorage.getItem('rt')) { location.hash = '#/login'; return; }
    $('#auth-view').classList.add('hidden'); $('#app-view').classList.remove('hidden');
    renderMenu();
    const r = routes.find(([re]) => re.test(path));
    if (!r) { location.hash = '#/dashboard'; return; }
    $('#page-title').textContent = r[1];
    if (r[3] && !isAdmin()) { content().innerHTML = '<div class="card">You do not have permission to view this page.</div>'; return; }
    content().innerHTML = '<p class="muted">Loading...</p>';
    try { await r[2](path.match(r[0])); } catch (e) { content().innerHTML = `<div class="card err-box">${h(e.message)}</div>`; }
  }

  $('#logout-btn').onclick = async () => { await Api.logout(); location.hash = '#/login'; };
  $('#modal-close').onclick = closeModal;
  $('#modal').addEventListener('click', e => { if (e.target.id === 'modal') closeModal(); });
  window.addEventListener('hashchange', route);
  if (!location.hash || location.hash === '#/') location.hash = '#/dashboard'; else route();
})();
