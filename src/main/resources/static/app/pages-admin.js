/* SYSTEM_ADMIN pages: users, audit, common headers/footers. */
window.Pages = window.Pages || {};
(() => {
  const { $, $$, h, dt, badge, content, toast, fail, openModal, closeModal, formData, pager, qs, list } = UI;

  function auditTable(items) {
    return `<table><thead><tr><th>Time</th><th>User</th><th>Action</th><th>Entity</th><th>Metadata</th><th>Correlation</th></tr></thead><tbody>` +
      items.map(a => `<tr><td>${dt(a.timestamp)}</td><td>${h(a.userId)}</td><td>${h(a.action)}</td><td>${h(a.entityType)} ${h(a.entityId)}</td>
        <td><pre>${h(JSON.stringify(a.metadata || {}))}</pre></td><td class="muted">${h(a.correlationId)}</td></tr>`).join('') + '</tbody></table>';
  }

  async function users(page = 0) {
    const q = qs().get('q') || '';
    const d = await Api.get(`/users?page=${page}&size=20&q=${encodeURIComponent(q)}`);
    const c = content();
    c.innerHTML = `<div class="card"><div class="row"><input id="q" placeholder="Search name or email" value="${h(q)}" style="max-width:300px"><button class="btn" id="sb">Search</button>
      <button class="btn btn-primary right" id="nu">+ New user</button></div>
      <table class="mt"><thead><tr><th>Name</th><th>Email</th><th>Role</th><th>Status</th><th>Last login</th><th></th></tr></thead><tbody>
      ${d.content.map(u => `<tr><td>${h(u.fullName)}</td><td>${h(u.email)}</td><td>${h(u.role)}</td><td>${badge(u.active ? 'ACTIVE' : 'INACTIVE')}</td><td>${dt(u.lastLoginAt)}</td>
      <td class="row"><button class="btn btn-sm" data-a="edit" data-id="${h(u.id)}">Edit</button>
      <button class="btn btn-sm" data-a="${u.active ? 'deactivate' : 'activate'}" data-id="${h(u.id)}">${u.active ? 'Deactivate' : 'Activate'}</button>
      <button class="btn btn-sm" data-a="pw" data-id="${h(u.id)}">Reset password</button>
      <button class="btn btn-sm" data-a="audit" data-id="${h(u.id)}">Activity</button>
      <button class="btn btn-sm btn-danger" data-a="del" data-id="${h(u.id)}">Delete</button></td></tr>`).join('')}</tbody></table></div>`;
    $('.card', c).appendChild(pager(d, users));
    $('#sb').onclick = () => { location.hash = '#/users?q=' + encodeURIComponent($('#q').value); };
    $('#nu').onclick = () => userForm();
    $$('[data-a]', c).forEach(b => b.onclick = async () => {
      const id = b.dataset.id, a = b.dataset.a;
      try {
        if (a === 'edit') return userForm(d.content.find(u => u.id === id));
        if (a === 'audit') { const r = await Api.get(`/users/${id}/audit?size=50`); return openModal('User activity', auditTable(r.content)); }
        if (a === 'pw') {
          return openModal('Reset password', `<form id="rp"><label>New password</label><input name="newPassword" type="password" required>
            <p class="muted">Min 8 chars incl. upper, lower, digit and special character. All user sessions are revoked.</p><button class="btn btn-primary mt">Reset</button></form>`, m => {
            $('#rp', m).onsubmit = async e => { e.preventDefault(); try { await Api.post(`/users/${id}/reset-password`, formData(e.target)); closeModal(); toast('Password reset'); } catch (er) { fail(er); } };
          });
        }
        if (a === 'del') { if (!confirm('Delete this user?')) return; await Api.del(`/users/${id}`); }
        else await Api.post(`/users/${id}/${a}`);
        toast('Done'); users(page);
      } catch (er) { fail(er); }
    });
  }

  function userForm(u) {
    openModal(u ? 'Edit user' : 'New user', `<form id="uf">
      ${u ? '' : '<label>Email</label><input name="email" type="email" required>'}
      <label>Full name</label><input name="fullName" value="${h(u && u.fullName)}" required>
      <label>Phone</label><input name="phone" value="${h(u && u.phone)}">
      <label>Department</label><input name="department" value="${h(u && u.department)}">
      <label>Role</label><select name="role"><option ${u && u.role === 'MAILER' ? 'selected' : ''}>MAILER</option><option ${u && u.role === 'SYSTEM_ADMIN' ? 'selected' : ''}>SYSTEM_ADMIN</option></select>
      ${u ? '' : '<label>Initial password</label><input name="password" type="password" required>'}
      <button class="btn btn-primary mt">${u ? 'Save' : 'Create user'}</button></form>`, m => {
      $('#uf', m).onsubmit = async e => {
        e.preventDefault();
        try { if (u) await Api.put(`/users/${u.id}`, formData(e.target)); else await Api.post('/users', formData(e.target)); closeModal(); toast('Saved'); users(); } catch (er) { fail(er); }
      };
    });
  }

  async function audit(page = 0) {
    const p = qs(); const keys = ['userId', 'action', 'entityType', 'entityId'];
    const filt = keys.map(k => p.get(k) ? `&${k}=${encodeURIComponent(p.get(k))}` : '').join('');
    const d = await Api.get(`/audit?page=${page}&size=50${filt}`);
    const c = content();
    c.innerHTML = `<div class="card"><form id="af" class="row">${keys.map(k => `<input name="${k}" placeholder="${k}" value="${h(p.get(k))}" style="max-width:180px">`).join('')}<button class="btn">Filter</button></form>
      <div class="mt">${auditTable(d.content)}</div></div>`;
    $('.card', c).appendChild(pager(d, audit));
    $('#af').onsubmit = e => { e.preventDefault(); location.hash = '#/audit?' + new URLSearchParams(Object.entries(formData(e.target)).filter(([, v]) => v)).toString(); };
  }

  async function components(kind) {
    const items = list(await Api.get(`/templates/components/${kind}`));
    const c = content();
    c.innerHTML = `<div class="card"><div class="row"><span class="muted">Reusable ${kind} are snapshotted into each job when it is created, so edits never alter historical jobs.</span>
      <button class="btn btn-primary right" id="nc">+ New</button></div>
      <table class="mt"><thead><tr><th>Name</th><th>Version</th><th>Status</th><th>Updated</th><th></th></tr></thead><tbody>
      ${items.map(x => `<tr><td>${h(x.name)}</td><td>v${h(x.version)}</td><td>${badge(x.active ? 'ACTIVE' : 'INACTIVE')}</td><td>${dt(x.updatedAt)}</td>
      <td class="row"><button class="btn btn-sm" data-a="edit" data-id="${h(x.id)}">Edit</button><button class="btn btn-sm" data-a="view" data-id="${h(x.id)}">Preview</button>
      <button class="btn btn-sm" data-a="${x.active ? 'deactivate' : 'activate'}" data-id="${h(x.id)}">${x.active ? 'Deactivate' : 'Activate'}</button></td></tr>`).join('')}</tbody></table></div>`;
    const form = x => openModal((x ? 'Edit ' : 'New ') + kind.slice(0, -1), `<form id="cf"><label>Name</label><input name="name" value="${h(x && x.name)}" required>
      <label>HTML</label><textarea name="html" style="min-height:260px" required>${h(x && x.html)}</textarea><button class="btn btn-primary mt">Save</button></form>`, m => {
      $('#cf', m).onsubmit = async e => {
        e.preventDefault();
        try { const b = formData(e.target); if (x) await Api.put(`/templates/components/${kind}/${x.id}`, b); else await Api.post(`/templates/components/${kind}`, b); closeModal(); toast('Saved'); components(kind); } catch (er) { fail(er); }
      };
    });
    $('#nc').onclick = () => form(null);
    $$('[data-a]', c).forEach(b => b.onclick = async () => {
      const x = items.find(i => i.id === b.dataset.id);
      if (b.dataset.a === 'edit') return form(x);
      if (b.dataset.a === 'view') return openModal(x.name, '<iframe class="preview" sandbox></iframe>', m => { $('iframe', m).srcdoc = x.html; });
      try { await Api.post(`/templates/components/${kind}/${x.id}/${b.dataset.a}`); components(kind); } catch (er) { fail(er); }
    });
  }

  Object.assign(Pages, { users, audit, components });
})();
