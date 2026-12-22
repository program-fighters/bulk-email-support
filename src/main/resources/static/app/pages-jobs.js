/* Email job pages: create, list, live monitor. */
window.Pages = window.Pages || {};
(() => {
  const { $, $$, h, dt, badge, content, toast, fail, openModal, formData, parseKV, pager, qs, poll } = UI;
  const TERMINAL = ['COMPLETED', 'COMPLETED_WITH_ERRORS', 'FAILED', 'CANCELLED'];

  function jobsTable(items) {
    if (!items.length) return '<p class="muted">No jobs yet. <a href="#/jobs/new">Create one</a>.</p>';
    return `<table><thead><tr><th>Job</th><th>Template</th><th>Status</th><th>Progress</th><th>Sent / Failed / Total</th><th>Created</th></tr></thead><tbody>` +
      items.map(j => `<tr><td><a href="#/jobs/${h(j.jobId)}">${h(j.jobName)}</a></td><td>${h(j.templateCode)} v${h(j.templateVersion)}</td><td>${badge(j.status)}</td>
      <td style="min-width:130px"><div class="progress"><div style="width:${j.progress.progressPercentage}%"></div></div><span class="muted">${j.progress.progressPercentage}%</span></td>
      <td>${j.progress.sent} / ${j.progress.failed} / ${j.progress.totalRecipients}</td><td>${dt(j.createdAt)}</td></tr>`).join('') + '</tbody></table>';
  }

  async function newJob() {
    const pre = qs().get('templateId');
    const [tpls, groups] = await Promise.all([Api.get('/templates?size=200'), Api.get('/groups?size=200&active=true')]);
    const active = tpls.content.filter(t => t.active);
    content().innerHTML = `<div class="card"><form id="jf">
      <div class="grid g2"><div><label>Job name</label><input name="jobName" placeholder="Monthly Notification"></div>
      <div><label>Template</label><select name="templateId" id="tpl" required><option value="">-- select --</option>${active.map(t => `<option value="${h(t.id)}" ${pre === t.id ? 'selected' : ''}>${h(t.templateName)} (${h(t.templateCode)} v${t.version})</option>`).join('')}</select></div></div>
      <div id="tplinfo" class="muted mt"></div>
      <label>Recipient groups (duplicate emails across groups are sent once)</label>
      <div class="chips">${groups.content.map(g => `<label><input type="checkbox" name="g" value="${h(g.groupId)}"> ${h(g.groupName)} <span class="muted">(${g.totalRecipients})</span></label>`).join('') || '<span class="muted">No active groups. <a href="#/groups">Create one</a>.</span>'}</div>
      <label>Description</label><input name="description">
      <div class="grid g2"><div><label>Execution mode</label><select name="executionMode" id="mode"><option>IMMEDIATE</option><option>SCHEDULED</option></select></div>
      <div id="schedwrap" class="hidden"><label>Scheduled at</label><input type="datetime-local" name="scheduledAt"></div></div>
      <label>Execution data - shared placeholder values (key=value per line; recipient attributes override)</label><textarea name="executionData" style="min-height:80px"></textarea>
      <div class="chips"><label><input type="checkbox" name="allowMissingData"> Allow missing placeholder data (affected recipients fail instead of blocking the job)</label></div>
      <div class="row mt"><button class="btn btn-primary">Create &amp; start job</button></div></form></div>`;
    const info = () => {
      const t = active.find(x => x.id === $('#tpl').value);
      $('#tplinfo').innerHTML = t ? `Subject: <b>${h(t.subject)}</b> &middot; placeholders: ${Array.from(t.placeholders || []).map(p => '<code>{{' + h(p) + '}}</code>').join(' ') || 'none'} &middot; attachments: ${(t.attachmentMetadata || []).length}` : '';
    };
    $('#tpl').onchange = info; info();
    $('#mode').onchange = () => $('#schedwrap').classList.toggle('hidden', $('#mode').value !== 'SCHEDULED');
    $('#jf').onsubmit = async e => {
      e.preventDefault(); const f = e.target; const d = formData(f);
      const body = {
        jobName: d.jobName || null, templateId: d.templateId, groupIds: $$('input[name=g]', f).filter(x => x.checked).map(x => x.value),
        description: d.description || null, executionMode: d.executionMode, executionData: parseKV(d.executionData), allowMissingData: f.allowMissingData.checked,
      };
      if (d.executionMode === 'SCHEDULED' && d.scheduledAt) body.scheduledAt = new Date(d.scheduledAt).toISOString();
      if (!body.groupIds.length) return toast('Select at least one group', true);
      try { const j = await Api.post('/email/jobs', body); toast('Job accepted: ' + j.jobId); location.hash = '#/jobs/' + j.jobId; } catch (er) { fail(er); }
    };
  }

  async function jobs(page = 0) {
    const p = qs(); const q = p.get('q') || '', st = p.get('status') || '';
    const d = await Api.get(`/email/jobs?page=${page}&size=20&q=${encodeURIComponent(q)}${st ? '&status=' + st : ''}`);
    const c = content();
    const statuses = ['CREATED', 'QUEUED', 'PROCESSING', 'PAUSED', 'RESUMED', ...TERMINAL];
    c.innerHTML = `<div class="card"><form id="jf" class="row"><input name="q" placeholder="Search job name" value="${h(q)}" style="max-width:260px">
      <select name="status" style="max-width:220px"><option value="">All statuses</option>${statuses.map(s => `<option ${s === st ? 'selected' : ''}>${s}</option>`).join('')}</select>
      <button class="btn">Filter</button><a class="btn btn-primary right" href="#/jobs/new">+ New job</a></form><div class="mt">${jobsTable(d.content)}</div></div>`;
    $('.card', c).appendChild(pager(d, jobs));
    $('#jf').onsubmit = e => { e.preventDefault(); location.hash = '#/jobs?' + new URLSearchParams(Object.entries(formData(e.target)).filter(([, v]) => v)).toString(); };
    if (d.content.some(j => !TERMINAL.includes(j.status))) poll(() => { if (location.hash.split('?')[0] === '#/jobs') jobs(page); }, 5000);
  }

  async function jobDetail(id, state = { status: '', page: 0 }) {
    const [j, stats, rec] = await Promise.all([Api.get(`/email/jobs/${id}`), Api.get(`/email/jobs/${id}/statistics`),
      Api.get(`/email/jobs/${id}/recipients?page=${state.page}&size=50${state.status ? '&status=' + state.status : ''}`)]);
    const p = j.progress;
    const c = content();
    const can = {
      pause: ['CREATED', 'QUEUED', 'PROCESSING', 'RESUMED'].includes(j.status), resume: j.status === 'PAUSED',
      cancel: !TERMINAL.includes(j.status), retry: p.failed > 0 && !['CANCELLED', 'PAUSED'].includes(j.status),
    };
    const tiles = [['Total', p.totalRecipients], ['Pending', p.pending], ['Queued', p.queued], ['Processing', p.processing], ['Sent', p.sent], ['Retry pending', p.retryPending], ['Failed', p.failed], ['Cancelled', p.cancelled]];
    c.innerHTML = `<div class="card"><div class="row"><h3 style="margin:0">${h(j.jobName)}</h3>${badge(j.status)}<span class="muted">${h(j.templateCode)} v${h(j.templateVersion)}</span>
      <span class="right row">${can.pause ? '<button class="btn" data-a="pause">Pause</button>' : ''}${can.resume ? '<button class="btn btn-primary" data-a="resume">Resume</button>' : ''}
      ${can.retry ? '<button class="btn" data-a="retry-failed">Retry failed</button>' : ''}${can.cancel ? '<button class="btn btn-danger" data-a="cancel">Cancel</button>' : ''}<button class="btn" id="hist">History</button></span></div>
      <p class="muted">${h(j.description)}</p><div class="progress"><div style="width:${p.progressPercentage}%"></div></div>
      <p><b>${p.progressPercentage}%</b> complete ${p.materialized ? '' : '&middot; <i>preparing recipients...</i>'}${j.executionMode === 'SCHEDULED' && j.status === 'CREATED' ? ' &middot; scheduled for ' + dt(j.scheduledAt) : ''}</p>
      <div class="grid g4">${tiles.map(([l, v]) => `<div class="stat"><div class="l">${l}</div><div class="v">${v}</div></div>`).join('')}</div>
      <p class="muted mt">Created ${dt(j.createdAt)} &middot; started ${dt(p.startedAt)} &middot; last activity ${dt(p.lastProcessedAt)} &middot; completed ${dt(p.completedAt)}
      ${stats.throughputPerMinute != null ? ` &middot; ${stats.throughputPerMinute.toFixed(1)} emails/min` : ''}${stats.avgSendMs != null ? ` &middot; avg send ${stats.avgSendMs.toFixed(0)} ms` : ''} &middot; ${stats.totalAttempts} attempts</p>
      ${Object.keys(stats.failuresByErrorCode || {}).length ? `<p><b>Failures by code:</b> ${Object.entries(stats.failuresByErrorCode).map(([k, v]) => `${h(k)}: ${v}`).join(', ')}</p>` : ''}
      ${j.failureReason ? `<p class="err-box">${h(j.failureReason)}</p>` : ''}</div>
      <div class="card" id="rc"><div class="row"><h3 style="margin:0">Recipient status</h3><select id="rs" style="max-width:200px" class="right"><option value="">All</option>
      ${['PENDING', 'QUEUED', 'PROCESSING', 'SENT', 'RETRY_PENDING', 'FAILED', 'CANCELLED'].map(s => `<option ${s === state.status ? 'selected' : ''}>${s}</option>`).join('')}</select></div>
      <table class="mt"><thead><tr><th>Email</th><th>Status</th><th>Attempts</th><th>Last error</th><th>Next attempt</th><th>Sent at</th><th></th></tr></thead><tbody>
      ${rec.content.map(r => `<tr><td>${h(r.email)}</td><td>${badge(r.status)}</td><td>${r.attempts}</td><td>${h(r.errorCode)} ${h(r.lastError)}</td>
      <td>${r.status === 'RETRY_PENDING' ? dt(r.nextAttemptAt) : '-'}</td><td>${dt(r.sentAt)}</td><td><button class="btn btn-sm" data-att="${h(r.id)}">Attempts</button></td></tr>`).join('')}</tbody></table></div>`;
    $('#rc').appendChild(pager(rec, pg => jobDetail(id, { status: state.status, page: pg })));
    $('#rs').onchange = e => jobDetail(id, { status: e.target.value, page: 0 });
    $$('[data-a]', c).forEach(b => b.onclick = async () => {
      const a = b.dataset.a;
      if (a === 'cancel' && !confirm('Cancel this job? Unsent recipients will not be emailed.')) return;
      try { const r = await Api.post(`/email/jobs/${id}/${a}`); toast(a === 'retry-failed' ? `Retrying ${r.retried} recipients` : 'Job ' + a + (a.endsWith('e') ? 'd' : 'ed')); jobDetail(id, state); } catch (er) { fail(er); }
    });
    $('#hist').onclick = async () => {
      try {
        const hs = await Api.get(`/email/jobs/${id}/history`);
        openModal('Job execution history', `<table><thead><tr><th>Time</th><th>Event</th><th>From</th><th>To</th><th>Actor</th><th>Details</th></tr></thead><tbody>
          ${hs.map(x => `<tr><td>${dt(x.timestamp)}</td><td>${h(x.event)}</td><td>${h(x.fromStatus)}</td><td>${h(x.toStatus)}</td><td>${h(x.actor)}</td><td><pre>${h(JSON.stringify(x.details || {}))}</pre></td></tr>`).join('')}</tbody></table>`);
      } catch (er) { fail(er); }
    };
    $$('[data-att]', c).forEach(b => b.onclick = async () => {
      try {
        const at = await Api.get(`/email/jobs/${id}/recipients/${b.dataset.att}/attempts`);
        openModal('Delivery attempts', at.length ? `<table><thead><tr><th>#</th><th>Outcome</th><th>Code</th><th>Error</th><th>Provider message</th><th>ms</th><th>At</th></tr></thead><tbody>
          ${at.map(a => `<tr><td>${a.attempt}</td><td>${badge(a.outcome)}</td><td>${h(a.errorCode)}</td><td>${h(a.error)}</td><td>${h(a.providerMessageId)}</td><td>${a.durationMs}</td><td>${dt(a.attemptedAt)}</td></tr>`).join('')}</tbody></table>` : '<p class="muted">No attempts yet</p>');
      } catch (er) { fail(er); }
    });
    if (!TERMINAL.includes(j.status)) poll(() => { if (location.hash.split('?')[0] === '#/jobs/' + id && $('#modal').classList.contains('hidden')) jobDetail(id, state); }, 3000);
  }

  Object.assign(Pages, { jobsTable, newJob, jobs, jobDetail });
})();
