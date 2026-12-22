/* Template pages. Admin: full CRUD; Mailer: view/preview/test active permitted templates. */
window.Pages = window.Pages || {};
(() => {
  const { $, $$, h, dt, badge, content, toast, fail, formData, parseKV, pager, qs, isAdmin, user, list } = UI;

  async function templates(page = 0) {
    const q = qs().get('q') || '';
    const d = await Api.get(`/templates?page=${page}&size=20&q=${encodeURIComponent(q)}`);
    const c = content();
    c.innerHTML = `<div class="card"><div class="row"><input id="q" placeholder="Search templates" value="${h(q)}" style="max-width:300px"><button class="btn" id="sb">Search</button>
      ${isAdmin() ? '<a class="btn btn-primary right" href="#/templates/new">+ New template</a>' : ''}</div>
      <table class="mt"><thead><tr><th>Name</th><th>Code</th><th>Type</th><th>Version</th><th>Status</th><th>Attachments</th><th>Updated</th><th></th></tr></thead><tbody>
      ${d.content.map(t => `<tr><td><a href="#/templates/${h(t.id)}">${h(t.templateName)}</a></td><td>${h(t.templateCode)}</td><td>${h(t.templateType)}</td><td>v${h(t.version)}</td>
      <td>${badge(t.active ? 'ACTIVE' : 'INACTIVE')}</td><td>${(t.attachmentMetadata || []).length}</td><td>${dt(t.updatedAt)}</td>
      <td class="row"><a class="btn btn-sm" href="#/templates/${h(t.id)}">Open</a>${t.active ? `<a class="btn btn-sm" href="#/jobs/new?templateId=${h(t.id)}">Use</a>` : ''}</td></tr>`).join('')}</tbody></table></div>`;
    $('.card', c).appendChild(pager(d, templates));
    $('#sb').onclick = () => { location.hash = '#/templates?q=' + encodeURIComponent($('#q').value); };
  }

  async function templateEdit(id) {
    const [t, headers, footers] = await Promise.all([id ? Api.get(`/templates/${id}`) : null,
      Api.get('/templates/components/headers'), Api.get('/templates/components/footers')]);
    const opt = (l, sel) => '<option value="">-- none --</option>' + list(l).map(x => `<option value="${h(x.id)}" ${sel === x.id ? 'selected' : ''}>${h(x.name)}${x.active ? '' : ' (inactive)'}</option>`).join('');
    const type = t ? t.templateType : 'HTML';
    content().innerHTML = `<div class="card"><form id="tf">
      <div class="grid g2"><div><label>Template name</label><input name="templateName" value="${h(t && t.templateName)}" required></div>
      <div><label>Template code (A-Z, 0-9, _)</label><input name="templateCode" value="${h(t && t.templateCode)}" required pattern="[A-Z0-9_]{3,50}"></div></div>
      <div class="grid g2"><div><label>Type</label><select name="templateType" id="tt"><option ${type === 'HTML' ? 'selected' : ''}>HTML</option><option ${type === 'PLAIN_TEXT' ? 'selected' : ''}>PLAIN_TEXT</option></select></div>
      <div><label>Subject</label><input name="subject" value="${h(t && t.subject)}" required placeholder="Hello {{userName}}, your account is ready"></div></div>
      <div id="html-fields"><div class="grid g2"><div><label>Common header</label><select name="headerId">${opt(headers, t && t.headerId)}</select></div>
      <div><label>Common footer</label><select name="footerId">${opt(footers, t && t.footerId)}</select></div></div>
      <label>HTML body (use {{placeholder}}; final email = header + body + footer)</label><textarea name="htmlBody" style="min-height:260px">${h(t && t.htmlBody)}</textarea>
      <label>Plain-text alternative (optional)</label></div>
      <div id="text-label"><label>Plain-text body</label></div><textarea name="plainTextBody" style="min-height:160px">${h(t && t.plainTextBody)}</textarea>
      <label>Restrict to MAILER user IDs (comma separated, empty = all mailers)</label><input name="allowedUserIds" value="${h(t && t.allowedUserIds ? Array.from(t.allowedUserIds).join(',') : '')}">
      <div class="chips"><label><input type="checkbox" name="active" ${!t || t.active ? 'checked' : ''}> Active</label></div>
      <div class="row mt"><button class="btn btn-primary">${t ? 'Save (creates new version)' : 'Create template'}</button><a class="btn" href="${t ? '#/templates/' + h(t.id) : '#/templates'}">Cancel</a></div></form></div>`;
    const sync = () => { const html = $('#tt').value === 'HTML'; $('#html-fields').classList.toggle('hidden', !html); $('#text-label').classList.toggle('hidden', html); };
    $('#tt').onchange = sync; sync();
    $('#tf').onsubmit = async e => {
      e.preventDefault(); const f = e.target; const b = formData(f);
      b.active = f.active.checked;
      b.allowedUserIds = b.allowedUserIds ? b.allowedUserIds.split(',').map(s => s.trim()).filter(Boolean) : [];
      if (b.templateType === 'PLAIN_TEXT') { b.headerId = null; b.footerId = null; b.htmlBody = null; }
      ['headerId', 'footerId', 'htmlBody', 'plainTextBody'].forEach(k => { if (b[k] === '') b[k] = null; });
      try { const r = t ? await Api.put(`/templates/${t.id}`, b) : await Api.post('/templates', b); toast('Template saved (v' + r.version + ')'); location.hash = '#/templates/' + r.id; } catch (er) { fail(er); }
    };
  }

  async function templateDetail(id) {
    const t = await Api.get(`/templates/${id}`);
    const admin = isAdmin();
    const c = content();
    const ph = Array.from(t.placeholders || []);
    c.innerHTML = `<div class="card"><div class="row"><h3 style="margin:0">${h(t.templateName)} <span class="muted">${h(t.templateCode)} &middot; v${h(t.version)} &middot; ${h(t.templateType)}</span></h3>${badge(t.active ? 'ACTIVE' : 'INACTIVE')}
      <span class="right row">${t.active ? `<a class="btn btn-primary" href="#/jobs/new?templateId=${h(t.id)}">Use in job</a>` : ''}
      ${admin ? `<a class="btn" href="#/templates/${h(t.id)}/edit">Edit</a><button class="btn" id="tog">${t.active ? 'Deactivate' : 'Activate'}</button><button class="btn btn-danger" id="del">Delete</button>` : ''}</span></div>
      <p><b>Subject:</b> ${h(t.subject)}</p><p><b>Placeholders:</b> ${ph.length ? ph.map(p => `<code>{{${h(p)}}}</code>`).join(' ') : '<span class="muted">none</span>'}</p></div>
      <div class="grid g2"><div class="card"><h3>Preview / validate / test</h3><label>Sample data (key=value per line)</label><textarea id="data">${ph.map(p => p + '=').join('\n')}</textarea>
        <div class="row mt"><button class="btn" id="pv">Preview</button><button class="btn" id="vl">Validate placeholders</button></div>
        ${admin ? '<label>Send test email to</label><div class="row"><input id="to" type="email" style="flex:1"><button class="btn btn-primary" id="ts">Send test</button></div>' : ''}
        <div id="vres" class="mt"></div></div>
      <div class="card"><h3>Rendered preview</h3><div id="psub" class="muted"></div><iframe class="preview" id="pframe" sandbox></iframe></div></div>
      <div class="card"><h3>Attachments</h3>${admin ? '<form id="up" class="row"><input type="file" name="file" required style="max-width:340px"><button class="btn">Upload</button><span class="muted">PDF, DOC(X), XLS(X), CSV, TXT, PNG, JPG</span></form>' : ''}<div id="atts" class="mt"></div></div>
      ${admin ? '<div class="card"><h3>Version history</h3><div id="vers"></div></div>' : ''}`;
    const data = () => parseKV($('#data').value);
    $('#pv').onclick = async () => {
      try { const r = await Api.post(`/templates/${id}/preview`, { data: data() }); $('#psub').textContent = 'Subject: ' + r.subject; $('#pframe').srcdoc = r.html || `<pre style="white-space:pre-wrap;font-family:monospace">${h(r.text)}</pre>`; } catch (er) { fail(er); }
    };
    $('#vl').onclick = async () => {
      try { const r = await Api.post(`/templates/${id}/validate-placeholders`, { data: data() }); $('#vres').innerHTML = `${badge(r.valid ? 'COMPLETED' : 'FAILED')} missing: ${h((r.missing || []).join(', ') || 'none')}; malformed: ${h((r.malformed || []).join(', ') || 'none')}`; } catch (er) { fail(er); }
    };
    if (admin) {
      $('#ts').onclick = async () => { try { await Api.post(`/templates/${id}/test-send`, { toEmail: $('#to').value, data: data() }); toast('Test email sent'); } catch (er) { fail(er); } };
      $('#tog').onclick = async () => { try { await Api.post(`/templates/${id}/${t.active ? 'deactivate' : 'activate'}`); templateDetail(id); } catch (er) { fail(er); } };
      $('#del').onclick = async () => { if (!confirm('Delete template?')) return; try { await Api.del(`/templates/${id}`); location.hash = '#/templates'; } catch (er) { fail(er); } };
      $('#up').onsubmit = async e => { e.preventDefault(); try { await Api.upload(`/templates/${id}/attachments`, new FormData(e.target)); toast('Uploaded'); templateDetail(id); } catch (er) { fail(er); } };
    }
    const atts = await Api.get(`/templates/${id}/attachments`);
    $('#atts').innerHTML = atts.length ? `<table><thead><tr><th>File</th><th>Type</th><th>Size</th><th></th></tr></thead><tbody>${atts.map(a => `<tr><td>${h(a.originalFilename)}</td><td>${h(a.contentType)}</td><td>${Math.max(1, Math.round(a.sizeBytes / 1024))} KB</td>
      <td class="row"><button class="btn btn-sm" data-dl="${h(a.id)}" data-fn="${h(a.originalFilename)}">Download</button>${admin ? `<button class="btn btn-sm btn-danger" data-rm="${h(a.id)}">Delete</button>` : ''}</td></tr>`).join('')}</tbody></table>` : '<p class="muted">No attachments</p>';
    $$('[data-dl]', c).forEach(b => b.onclick = () => Api.download(`/templates/${id}/attachments/${b.dataset.dl}`, b.dataset.fn).catch(fail));
    $$('[data-rm]', c).forEach(b => b.onclick = async () => { if (!confirm('Delete attachment?')) return; try { await Api.del(`/templates/${id}/attachments/${b.dataset.rm}`); templateDetail(id); } catch (er) { fail(er); } });
    if (admin) {
      const vers = await Api.get(`/templates/${id}/versions`);
      $('#vers').innerHTML = `<table><thead><tr><th>Version</th><th>Change</th><th>Subject</th><th>By</th><th>At</th></tr></thead><tbody>${vers.map(v => `<tr><td>v${h(v.version)}</td><td>${h(v.changeType || v.changeNote || '')}</td><td>${h(v.subject || (v.content && v.content.subject))}</td><td>${h(v.changedBy)}</td><td>${dt(v.changedAt)}</td></tr>`).join('')}</tbody></table>`;
    }
  }

  Object.assign(Pages, { templates, templateEdit, templateDetail });
})();
