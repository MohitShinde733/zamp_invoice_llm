const state = { page: 'overview', invoicePage: 0, poPage: 0, selectedInvoiceId: null };

const $ = (id) => document.getElementById(id);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const fmt = (v) => v === null || v === undefined || v === '' ? '-' : v;
const money = (v, cur) => (v === null || v === undefined) ? '-' : `${cur ? cur + ' ' : ''}${Number(v).toLocaleString('en-IN', {maximumFractionDigits:2})}`;

function toast(msg, type='info') {
  const el = document.createElement('div');
  el.className = `toast toast-${type}`;
  el.textContent = msg;
  $('toastContainer').appendChild(el);
  setTimeout(() => el.remove(), 3500);
}

async function api(path, options={}) {
  const res = await fetch(path, { headers: { 'Accept': 'application/json', ...(options.headers||{}) }, ...options });
  const text = await res.text();
  let data;
  try { data = text ? JSON.parse(text) : null; } catch { data = text; }
  if (!res.ok) {
    const msg = (data && data.error) ? data.error : (typeof data === 'string' ? data : `Request failed (${res.status})`);
    throw new Error(msg);
  }
  return data;
}

function showSection(name) {
  state.page = name;
  document.querySelectorAll('.page-section').forEach(s => s.classList.add('hidden'));
  const sec = $(name + 'Section');
  if (sec) sec.classList.remove('hidden');
  document.querySelectorAll('.nav-item').forEach(b => b.classList.toggle('active', b.dataset.section === name));
  const titles = {overview:'Overview', upload:'Upload Invoice', invoices:'Invoices', 'invoiceDetail':'Invoice Detail', pos:'Purchase Orders'};
  $('pageTitle').textContent = titles[name] || name;
  if (name === 'overview') loadOverview();
  if (name === 'invoices') loadInvoices();
  if (name === 'pos') loadPos();
}

function statusBadge(status) {
  const map = {APPROVED:'badge-approved', MANUAL_LOOKUP:'badge-review', FAILED:'badge-rejected', INITIATED:'badge-hold'};
  return `<span class="status-badge ${map[status]||''}">${esc(status||'-')}</span>`;
}

function renderStats(invoices, posPage) {
  const items = invoices || [];
  const counts = {APPROVED:0, MANUAL_LOOKUP:0, FAILED:0, INITIATED:0};
  items.forEach(i => { if (counts[i.status] !== undefined) counts[i.status]++; });
  const cards = [
    ['Total Invoices', items.length, 'All loaded invoices'],
    ['Approved', counts.APPROVED, 'Auto/validated approvals'],
    ['Manual Lookup', counts.MANUAL_LOOKUP, 'Needs review'],
    ['Failed', counts.FAILED, 'Rejected/errored'],
    ['POs (page)', (posPage?.content||[]).length, 'Visible purchase orders'],
  ];
  $('statsGrid').innerHTML = cards.map(([label,value,sub]) => `
    <div class="stat-card"><span class="stat-label">${esc(label)}</span><strong class="stat-value">${esc(value)}</strong><span class="stat-sub">${esc(sub)}</span></div>
  `).join('');
}

async function loadOverview() {
  try {
    const [invPage, poPage] = await Promise.all([
      api('/api/v1/invoices?page=0&size=100'),
      api('/api/v1/purchase-orders?page=0&size=20')
    ]);
    const items = invPage.content || [];
    renderStats(items, poPage);
    const recent = items.slice(0, 8);
    $('recentInvoicesBody').innerHTML = recent.map(i => rowInvoice(i,true)).join('') || emptyRow(7,'No invoices yet. Upload an invoice to start.');
  } catch (e) { toast(e.message, 'error'); }
}

function rowInvoice(i, compact=false) {
  return `<tr>
    <td><strong>${esc((i.invoiceNumber || i.invoiceId || '').toString().slice(0,18))}</strong><div class="muted small-note">${esc((i.invoiceId||'').toString().slice(0,8))}</div></td>
    <td>${esc(fmt(i.vendorCode))}</td>
    <td>${esc(fmt(i.poNumber))}</td>
    <td>${statusBadge(i.status)}</td>
    <td>${esc(fmt(i.confidencePct))}</td>
    <td>${esc(money(i.totalAmount, i.currency))}</td>
    ${compact ? '' : `<td>${esc((i.createdAt||'').toString().replace('T',' ').slice(0,19))}</td>`}
    <td class="align-right"><button class="button button-quiet" onclick="openInvoice('${esc(i.invoiceId)}')">View</button></td>
  </tr>`;
}
function emptyRow(cols,msg){ return `<tr><td colspan="${cols}"><div class="empty-state" style="padding:20px 0;"><strong>${esc(msg)}</strong></div></td></tr>`; }

async function loadInvoices() {
  try {
    const params = new URLSearchParams();
    params.set('page', state.invoicePage);
    params.set('size', '20');
    const status = $('filterStatus').value; if (status) params.set('status', status);
    const vendor = $('filterVendor').value.trim(); if (vendor) params.set('vendorCode', vendor);
    const minC = $('filterMinConfidence').value; if (minC) params.set('minConfidence', minC);
    const from = $('filterFromDate').value.trim(); if (from) params.set('fromDate', from);
    const to = $('filterToDate').value.trim(); if (to) params.set('toDate', to);
    const data = await api('/api/v1/invoices?' + params.toString());
    const items = data.content || [];
    $('invoicesTableBody').innerHTML = items.map(i => rowInvoice(i,false)).join('') || emptyRow(8,'No invoices found.');
    $('invoicesEmpty').classList.toggle('hidden', items.length !== 0);
    $('invoicesPagination').innerHTML = `Page ${data.number+1} of ${Math.max(data.totalPages,1)} · ${data.totalElements} total ` +
      `<button class="button button-quiet" ${data.first?'disabled':''} onclick="changeInvoicePage(-1)">Prev</button> ` +
      `<button class="button button-quiet" ${data.last?'disabled':''} onclick="changeInvoicePage(1)">Next</button>`;
  } catch (e) { toast(e.message, 'error'); }
}
function changeInvoicePage(delta){ state.invoicePage = Math.max(0, state.invoicePage + delta); loadInvoices(); }

async function openInvoice(id) {
  state.selectedInvoiceId = id;
  showSection('invoiceDetail');
  $('invoiceDetailContent').innerHTML = '<div class="muted">Loading...</div>';
  try {
    const inv = await api(`/api/v1/invoices/${id}`);
    renderInvoiceDetail(inv);
  } catch (e) { $('invoiceDetailContent').innerHTML = `<div class="form-error">${esc(e.message)}</div>`; }
}

function renderInvoiceDetail(inv) {
  const warnings = Array.isArray(inv.warnings) ? inv.warnings : (inv.warnings ? [inv.warnings] : []);
  const meta = inv.meta || {};
  const reasons = meta.reasonCodes || [];
  const candidates = meta.candidatePos || inv.candidatePos || [];
  const lines = inv.lineItems || [];
  $('invoiceDetailContent').innerHTML = `
    <div class="panel-grid">
      <div class="table-card panel">
        <h3>Invoice Summary</h3>
        <div class="stack">
          <div><span class="muted">Invoice ID</span><div><strong>${esc(inv.invoiceId)}</strong></div></div>
          <div><span class="muted">Status</span><div>${statusBadge(inv.status)}</div></div>
          <div><span class="muted">Confidence</span><div>${esc(fmt(inv.confidencePct))}</div></div>
          <div><span class="muted">Invoice No / Date</span><div>${esc(fmt(inv.invoiceNumber))} / ${esc(fmt(inv.invoiceDate))}</div></div>
          <div><span class="muted">Vendor / GSTIN</span><div>${esc(fmt(inv.vendorCode))} / ${esc(fmt(inv.vendorGstin))}</div></div>
          <div><span class="muted">PO / Currency</span><div>${esc(fmt(inv.poNumber))} / ${esc(fmt(inv.currency))}</div></div>
          <div><span class="muted">Amounts</span><div>Subtotal: ${esc(fmt(inv.subtotalAmount))} · Tax: ${esc(fmt(inv.taxAmount))} · Total: <strong>${esc(fmt(inv.totalAmount))}</strong></div></div>
          <div><span class="muted">Error / Reason</span><div style="color:#b45353;">${esc(fmt(inv.errorMessage))}</div></div>
        </div>
      </div>
      <div class="table-card panel">
        <h3>Warnings / Reasons</h3>
        <div style="margin-bottom:10px;">${reasons.map(r=>`<span class="chip" style="margin:2px;">${esc(r)}</span>`).join('') || '<span class="muted">No reason codes</span>'}</div>
        <h4>Warnings</h4>
        <ul class="plain-list">${warnings.length ? warnings.map(w=>`<li>${esc(typeof w==='string'?w:JSON.stringify(w))}</li>`).join('') : '<li class="muted">No warnings</li>'}</ul>
        <h4 style="margin-top:12px;">Candidate POs</h4>
        <div>${(candidates.length?candidates:['-']).map(c=>`<span class="chip" style="margin:2px;">${esc(typeof c==='string'?c:JSON.stringify(c))}</span>`).join('')}</div>
        ${inv.status === 'MANUAL_LOOKUP' ? `
        <div style="margin-top:16px; border-top:1px solid #eee; padding-top:12px;">
          <h4>Manual Decision</h4>
          <label class="field"><span>Reviewer</span><input id="decisionReviewer" placeholder="ap.reviewer"></label>
          <label class="field"><span>Notes / Reason</span><input id="decisionNotes" placeholder="Reason for decision"></label>
          <div style="display:flex; gap:8px; margin-top:8px;">
            <button class="button button-primary" onclick="submitDecision('APPROVE')">Approve</button>
            <button class="button" style="background:#b45353;color:#fff;" onclick="submitDecision('REJECT')">Reject</button>
          </div>
        </div>` : ''}
      </div>
    </div>
    <div class="table-card" style="margin-top:16px;">
      <h3>Line Items</h3>
      <div class="table-scroll"><table>
        <thead><tr><th>#</th><th>Product</th><th>Description</th><th>PO</th><th>Qty</th><th>Unit</th><th>Amount</th><th>Tax</th><th>Total</th><th>Allocated Qty</th></tr></thead>
        <tbody>${lines.map(l=>`<tr>
          <td>${esc(fmt(l.lineNo))}</td><td>${esc(fmt(l.productCode))}</td><td>${esc(fmt(l.description))}</td><td>${esc(fmt(l.poNumber))}</td>
          <td>${esc(fmt(l.qty))}</td><td>${esc(fmt(l.unitPrice))}</td><td>${esc(fmt(l.amount))}</td><td>${esc(fmt(l.taxAmount))}</td><td>${esc(fmt(l.totalAmount))}</td><td>${esc(fmt(l.allocatedQty))}</td>
        </tr>`).join('') || emptyRow(10,'No line items')}</tbody>
      </table></div>
    </div>
    <div class="table-card" style="margin-top:16px;">
      <h3>Raw Meta</h3>
      <pre style="white-space:pre-wrap;font-size:12px;">${esc(JSON.stringify(meta, null, 2))}</pre>
    </div>`;
}

async function submitDecision(decision) {
  try {
    const body = {
      decision,
      reviewer: $('decisionReviewer').value || 'demo.user',
      notes: $('decisionNotes').value || ''
    };
    const res = await api(`/api/v1/invoices/${state.selectedInvoiceId}/decision`, {
      method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify(body)
    });
    toast(`Invoice ${decision.toLowerCase()}d`, 'success');
    renderInvoiceDetail(res);
    loadOverview();
  } catch (e) { toast(e.message, 'error'); }
}

async function handleUpload(e) {
  e.preventDefault();
  const file = $('invoiceFile').files[0];
  if (!file) return;
  const btn = $('uploadButton');
  btn.disabled = true; $('uploadStatus').textContent = 'Processing... (synchronous, may take a few seconds)';
  try {
    const fd = new FormData();
    fd.append('file', file);
    const res = await api('/api/v1/invoices/upload', { method:'POST', body: fd });
    $('uploadStatus').textContent = res.message || 'Done';
    renderUploadResult(res);
    toast('Invoice processed', 'success');
    loadOverview();
  } catch (e) {
    $('uploadStatus').textContent = 'Error: ' + e.message;
    toast(e.message, 'error');
  } finally { btn.disabled = false; }
}

function renderUploadResult(res) {
  const inv = (res.invoices && res.invoices[0]) || {};
  $('uploadResult').innerHTML = `
    <div class="table-card panel">
      <h3>Result</h3>
      <p><strong>Message:</strong> ${esc(res.message || '')}</p>
      <p><strong>Status:</strong> ${statusBadge(inv.status)}</p>
      <p><strong>Invoice ID:</strong> ${esc(inv.invoiceId || '')} ${inv.invoiceId ? `<button class="button button-quiet" onclick="openInvoice('${esc(inv.invoiceId)}')">Open detail</button>` : ''}</p>
      <p><strong>Confidence:</strong> ${esc(fmt(inv.confidencePct))}</p>
      <p><strong>PO:</strong> ${esc(fmt(inv.poNumber))} &nbsp; <strong>Vendor:</strong> ${esc(fmt(inv.vendorCode))}</p>
      <p><strong>Total:</strong> ${esc(fmt(inv.totalAmount))}</p>
      <p style="color:#b45353;"><strong>Error:</strong> ${esc(fmt(inv.errorMessage))}</p>
      <pre style="white-space:pre-wrap;font-size:12px;margin-top:8px;">${esc(JSON.stringify(res, null, 2))}</pre>
    </div>`;
}

async function loadPos() {
  try {
    const params = new URLSearchParams();
    params.set('page', state.poPage); params.set('size','20');
    const poNumber = $('poFilterNumber').value.trim(); if (poNumber) params.set('poNumber', poNumber);
    const vendor = $('poFilterVendor').value.trim(); if (vendor) params.set('vendorCode', vendor);
    const status = $('poFilterStatus').value; if (status) params.set('status', status);
    const data = await api('/api/v1/purchase-orders?' + params.toString());
    const items = data.content || [];
    $('posTableBody').innerHTML = items.map(po => `<tr>
      <td><strong>${esc(po.poNumber)}</strong></td>
      <td>${esc(fmt(po.vendorCode))}</td>
      <td>${esc(money(po.totalAmount, po.currency))}</td>
      <td>${esc(money((po.totalAmount||0)-(po.allocatedAmount||0), po.currency))}</td>
      <td>${statusBadge(po.status)}</td>
      <td>${(po.items||[]).length} line(s)</td>
      <td class="align-right"><button class="button button-quiet" onclick='showPoDetail(${JSON.stringify(JSON.stringify(po))})'>View</button></td>
    </tr>`).join('') || emptyRow(7,'No purchase orders found.');
    $('posPagination').innerHTML = `Page ${data.number+1} of ${Math.max(data.totalPages,1)} · ${data.totalElements} total ` +
      `<button class="button button-quiet" ${data.first?'disabled':''} onclick="changePoPage(-1)">Prev</button> ` +
      `<button class="button button-quiet" ${data.last?'disabled':''} onclick="changePoPage(1)">Next</button>`;
  } catch (e) { toast(e.message, 'error'); }
}
function changePoPage(d){ state.poPage = Math.max(0, state.poPage + d); loadPos(); }
function showPoDetail(jsonStr) {
  const po = JSON.parse(jsonStr);
  const items = po.items || [];
  $('poDetail').innerHTML = `
    <div class="table-card panel">
      <h3>PO ${esc(po.poNumber)} (${esc(po.vendorCode)})</h3>
      <p class="muted">Status: ${esc(po.status)} · Total: ${esc(money(po.totalAmount, po.currency))} · Allocated: ${esc(money(po.allocatedAmount, po.currency))}</p>
      <div class="table-scroll"><table>
        <thead><tr><th>Product</th><th>Description</th><th>Qty</th><th>Remaining</th><th>Unit</th><th>Amount</th><th>Tax</th><th>Total</th></tr></thead>
        <tbody>${items.map(i=>`<tr><td>${esc(fmt(i.productCode))}</td><td>${esc(fmt(i.description))}</td><td>${esc(fmt(i.qty))}</td><td>${esc(fmt(i.remainingQty))}</td><td>${esc(fmt(i.unitPrice))}</td><td>${esc(fmt(i.amount))}</td><td>${esc(fmt(i.taxAmount))}</td><td>${esc(fmt(i.totalAmount))}</td></tr>`).join('') || emptyRow(8,'No items')}</tbody>
      </table></div>
      <pre style="white-space:pre-wrap;font-size:12px;margin-top:8px;">${esc(JSON.stringify(po, null, 2))}</pre>
    </div>`;
}

async function handleManualPo(e) {
  e.preventDefault();
  try {
    const body = JSON.parse($('poJsonInput').value);
    const res = await api('/api/v1/purchase-orders', { method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify(body) });
    $('manualPoStatus').textContent = 'Saved PO ' + (res.poNumber || '');
    toast('PO saved', 'success');
    loadPos();
  } catch (e) { $('manualPoStatus').textContent = 'Error: ' + e.message; toast(e.message,'error'); }
}

async function handlePoUpload(e) {
  e.preventDefault();
  const file = $('poFile').files[0]; if (!file) return;
  const btn = $('poUploadButton'); btn.disabled = true; $('poUploadStatus').textContent = 'Extracting...';
  try {
    const fd = new FormData(); fd.append('file', file);
    const res = await api('/api/v1/purchase-orders/upload', { method:'POST', body: fd });
    $('poUploadStatus').textContent = 'Saved PO ' + (res.poNumber || '');
    $('poUploadResult').innerHTML = `<pre style="white-space:pre-wrap;font-size:12px;">${esc(JSON.stringify(res,null,2))}</pre>`;
    toast('PO extracted and saved', 'success');
    loadPos();
  } catch (e) { $('poUploadStatus').textContent = 'Error: ' + e.message; toast(e.message,'error'); }
  finally { btn.disabled = false; }
}

function bind() {
  document.querySelectorAll('.nav-item[data-section]').forEach(btn => btn.addEventListener('click', () => showSection(btn.dataset.section)));
  $('uploadForm').addEventListener('submit', handleUpload);
  $('refreshOverviewButton').addEventListener('click', loadOverview);
  $('refreshInvoicesButton').addEventListener('click', () => { state.invoicePage=0; loadInvoices(); });
  $('applyInvoiceFilters').addEventListener('click', () => { state.invoicePage=0; loadInvoices(); });
  $('backToInvoicesButton').addEventListener('click', () => showSection('invoices'));
  $('refreshPosButton').addEventListener('click', () => { state.poPage=0; loadPos(); });
  $('applyPoFilters').addEventListener('click', () => { state.poPage=0; loadPos(); });
  $('manualPoForm').addEventListener('submit', handleManualPo);
  $('poUploadForm').addEventListener('submit', handlePoUpload);
}

bind();
showSection('overview');
