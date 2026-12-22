/* Recipient group pages (both roles; backend enforces ownership). */
window.Pages = window.Pages || {};
(() => {
  const { $, $$, h, dt, badge, content, toast, fail, openModal, closeModal, formData, parseKV, pager, qs, isAdmin, poll } = UI;

  async function groups(page = 0) {
    const q = qs().get('q') || '';
    const d = await Api.get(`/groups?page=${page}&size=20&q=${encodeURIComponent(q)}`);
    const c = content();
    c.innerHTML = `<div class="card"><div class="row"><input id="q" placeholder="Search groups" value="${h(q)}" style="max-width:300px"><button class="btn" id="sb">Search</button>
      <button class="btn btn-primary right" id="ng">+ New group</button></div>
      <table class="mt"><thead><tr><th>Name</th><th>Description</th><th>Recipients</th><th>Status</th>${isAdmin() ? '<th>Owner</th>' : ''}<th>Updated</th><th></th></tr></thead><tbody>
      ${d.content.map(g => `<tr><td><a href="#/groups/${h(g.groupId)}">${h(g.groupName)}</a></td><td>${h(g.description)}</td><td>${h(g.totalRecipients)}</td>
      <td>${badge(g.active ? 'ACTIVE' : 'INACTIVE')}</td>${isAdmin() ? `<td class="muted">${h(g.ownerId)}</td>` : ''}<td>${dt(g.updatedAt)}</td>
      <td class="row"><a class="btn btn-sm" href="#/groups/${h(g.groupId)}">Manage</a><button class="btn btn-sm" data-a="edit" data-id="${h(g.groupId)}">Edit</button>
      <button class="btn btn-sm" data-a="${g.active ? 'deactivate' : 'activate'}" data-id="${h(g.groupId)}">${g.active ? 'Deactivate' : 'Activate'}</button>
      <button class="btn btn-sm btn-danger" data-a="del" data-id="${h(g.groupId)}">Delete</button></td></tr>`).join('')}</tbody></table></div>`;
    $('.card', c).appendChild(pager(d, groups));
    $('#sb').onclick = () => { location.hash = '#/groups?q=' + encodeURIComponent($('#q').value); };
    $('#ng').onclick = () => groupForm();
    $$('[data-a]', c).forEach(b => b.onclick = async () => {
      const id = b.dataset.id, a = b.dataset.a;
      if (a === 'edit') return groupForm(d.content.find(g => g.groupId === id));
      try {
        if (a === 'del') { if (!confirm('Delete group and its recipients?')) return; await Api.del(`/groups/${id}`); }
        else await Api.post(`/groups/${id}/${a}`);
        groups(page);
      } catch (er) { fail(er); }
    });
  }

  function groupForm(g) {
    openModal(g ? 'Edit group' : 'New group', `<form id="gf"><label>Group name</label><input name="groupName" value="${h(g && g.groupName)}" required>
      <label>Description</label><textarea name="description" style="min-height:70px">${h(g && g.description)}</textarea><button class="btn btn-primary mt">Save</button></form>`, m => {
      $('#gf', m).onsubmit = async e => {
        e.preventDefault();
        try {
          const r = g ? await Api.put(`/groups/${g.groupId}`, formData(e.target)) : await Api.post('/groups', formData(e.target));
          closeModal(); toast('Saved'); if (g) groups(); else location.hash = '#/groups/' + r.groupId;
        } catch (er) { fail(er); }
      };
    });
  }

  async function groupDetail(id, page = 0) {
    const q = qs().get('q') || '';
    const [g, d, imports] = await Promise.all([Api.get(`/groups/${id}`),
      Api.get(`/groups/${id}/recipients?page=${page}&size=50&q=${encodeURIComponent(q)}`), Api.get(`/groups/${id}/recipients/imports`)]);
    const c = content();
    c.innerHTML = `<div class="card"><div class="row"><h3 style="margin:0">${h(g.groupName)}</h3>${badge(g.active ? 'ACTIVE' : 'INACTIVE')}<span class="muted">${h(g.totalRecipients)} recipients</span>
      <span class="right row"><button class="btn" id="add1">+ Add recipient</button><button class="btn" id="addb">Bulk add (API JSON)</button>
      <button class="btn" id="val">Validate list</button><button class="btn btn-primary" id="imp">Import CSV / Excel</button></span></div><p class="muted">${h(g.description)}</p></div>
      <div class="card"><h3>Imports</h3><div id="imps"></div></div>
      <div class="card" id="rc"><div class="row"><input id="q" placeholder="Search email / name" value="${h(q)}" style="max-width:300px"><button class="btn" id="sb">Search</button>
      <button class="btn btn-danger right" id="brm">Remove selected</button></div>
      <table class="mt"><thead><tr><th><input type="checkbox" id="all"></th><th>Email</th><th>Name</th><th>Attributes</th><th>Added</th><th></th></tr></thead><tbody>
      ${d.content.map(r => `<tr><td><input type="checkbox" class="sel" value="${h(r.id)}"></td><td>${h(r.email)}</td><td>${h(r.name)}</td><td><pre>${h(JSON.stringify(r.attributes || {}))}</pre></td><td>${dt(r.createdAt)}</td>
      <td class="row"><button class="btn btn-sm" data-e="${h(r.id)}">Edit</button><button class="btn btn-sm btn-danger" data-r="${h(r.id)}">Remove</button></td></tr>`).join('')}</tbody></table></div>`;
    $('#rc').appendChild(pager(d, p => groupDetail(id, p)));

    $('#imps').innerHTML = imports.length ? `<table><thead><tr><th>File</th><th>Status</th><th>Rows</th><th>Imported</th><th>Updated</th><th>Duplicates</th><th>Invalid</th><th>Uploaded</th><th></th></tr></thead><tbody>
      ${imports.slice(0, 10).map(i => `<tr><td>${h(i.originalFilename)}</td><td>${badge(i.status)}</td><td>${i.totalRows}</td><td>${i.importedRows}</td><td>${i.updatedRows}</td><td>${i.duplicateRows}</td><td>${i.invalidRows}</td><td>${dt(i.createdAt)}</td>
      <td>${i.errorReportId ? `<button class="btn btn-sm" data-er="${h(i.id)}">Error report</button>` : ''}${i.failureReason ? `<span class="err-box">${h(i.failureReason)}</span>` : ''}</td></tr>`).join('')}</tbody></table>` : '<p class="muted">No imports yet</p>';
    $$('[data-er]', c).forEach(b => b.onclick = () => Api.download(`/groups/${id}/recipients/imports/${b.dataset.er}/error-report`, 'import-errors.csv').catch(fail));
    if (imports.some(i => i.status === 'UPLOADED' || i.status === 'PROCESSING')) poll(() => { if (location.hash.startsWith('#/groups/' + id)) groupDetail(id, page); }, 3000);

    $('#sb').onclick = () => { location.hash = `#/groups/${id}?q=` + encodeURIComponent($('#q').value); };
    $('#all').onchange = e => $$('.sel', c).forEach(x => { x.checked = e.target.checked; });
    $('#brm').onclick = async () => {
      const ids = $$('.sel', c).filter(x => x.checked).map(x => x.value);
      if (!ids.length) return toast('Nothing selected', true);
      if (!confirm(`Remove ${ids.length} recipients?`)) return;
      try { const r = await Api.post(`/groups/${id}/recipients/bulk-remove`, { recipientIds: ids }); toast(`Removed ${r.removed}`); groupDetail(id, page); } catch (er) { fail(er); }
    };

    const recForm = r => openModal(r ? 'Edit recipient' : 'Add recipient', `<form id="rf"><label>Email</label><input name="email" type="email" value="${h(r && r.email)}" required>
      <label>Name</label><input name="name" value="${h(r && r.name)}">
      <label>Attributes for placeholders (key=value per line)</label><textarea name="attrs">${h(r && r.attributes ? Object.entries(r.attributes).map(([k, v]) => k + '=' + v).join('\n') : '')}</textarea>
      <button class="btn btn-primary mt">Save</button></form>`, m => {
      $('#rf', m).onsubmit = async e => {
        e.preventDefault(); const f = formData(e.target); const body = { email: f.email, name: f.name, attributes: parseKV(f.attrs) };
        try { if (r) await Api.put(`/groups/${id}/recipients/${r.id}`, body); else await Api.post(`/groups/${id}/recipients/single`, body); closeModal(); toast('Saved'); groupDetail(id, page); } catch (er) { fail(er); }
      };
    });
    $('#add1').onclick = () => recForm(null);
    $$('[data-e]', c).forEach(b => b.onclick = () => recForm(d.content.find(r => r.id === b.dataset.e)));
    $$('[data-r]', c).forEach(b => b.onclick = async () => { try { await Api.del(`/groups/${id}/recipients/${b.dataset.r}`); groupDetail(id, page); } catch (er) { fail(er); } });

    $('#addb').onclick = () => openModal('Bulk add recipients', `<form id="bf"><label>Recipients JSON array</label>
      <textarea name="json" style="min-height:220px">[\n  {"email": "user1@example.com", "name": "User One", "attributes": {"userName": "User One", "referenceNumber": "REF001"}}\n]</textarea>
      <label>Duplicate policy</label><select name="duplicatePolicy"><option>SKIP</option><option>UPDATE</option><option>REJECT</option></select>
      <button class="btn btn-primary mt">Add</button><div id="br"></div></form>`, m => {
      $('#bf', m).onsubmit = async e => {
        e.preventDefault(); const f = formData(e.target);
        let recipients; try { recipients = JSON.parse(f.json); } catch { return toast('Invalid JSON', true); }
        try { const r = await Api.post(`/groups/${id}/recipients`, { recipients, duplicatePolicy: f.duplicatePolicy }); $('#br', m).innerHTML = `<pre>${h(JSON.stringify(r, null, 2))}</pre>`; toast(`Added ${r.added}, updated ${r.updated}, duplicates ${r.duplicates}, invalid ${r.invalid}`); } catch (er) { fail(er); }
      };
    });
    $('#val').onclick = () => openModal('Validate email list', `<form id="vf"><label>Emails (one per line or comma separated)</label><textarea name="emails"></textarea><button class="btn btn-primary mt">Validate</button><div id="vr"></div></form>`, m => {
      $('#vf', m).onsubmit = async e => {
        e.preventDefault(); const emails = formData(e.target).emails.split(/[\n,;]+/).map(s => s.trim()).filter(Boolean);
        try { const r = await Api.post(`/groups/${id}/recipients/validate`, { emails }); $('#vr', m).innerHTML = `<pre>${h(JSON.stringify(r, null, 2))}</pre>`; } catch (er) { fail(er); }
      };
    });
    $('#imp').onclick = () => openModal('Import recipients', `<form id="if"><label>File (.csv or .xlsx, first row is the header)</label><input type="file" name="file" accept=".csv,.xlsx" required>
      <div class="grid g2"><div><label>Email column (default "email")</label><input name="emailColumn" placeholder="email"></div><div><label>Name column (default "name")</label><input name="nameColumn" placeholder="name"></div></div>
      <label>Duplicate handling</label><select name="duplicatePolicy"><option value="SKIP">SKIP - keep existing recipient</option><option value="UPDATE">UPDATE - overwrite name / attributes</option><option value="REJECT">REJECT - report as error row</option></select>
      <p class="muted">Other columns become recipient attributes usable as {{placeholders}}. Files are streamed and processed in background chunks.</p>
      <button class="btn btn-primary mt">Upload</button></form>`, m => {
      $('#if', m).onsubmit = async e => {
        e.preventDefault(); const f = e.target;
        const params = new URLSearchParams({ duplicatePolicy: f.duplicatePolicy.value });
        if (f.emailColumn.value.trim()) params.set('emailColumn', f.emailColumn.value.trim());
        if (f.nameColumn.value.trim()) params.set('nameColumn', f.nameColumn.value.trim());
        const fd = new FormData(); fd.append('file', f.file.files[0]);
        try { await Api.upload(`/groups/${id}/recipients/import?${params}`, fd); closeModal(); toast('Import accepted - processing'); groupDetail(id); } catch (er) { fail(er); }
      };
    });
  }

  Object.assign(Pages, { groups, groupDetail });
})();
