const state = { page: 'overview', invoicePage: 0, poPage: 0, selectedInvoiceId: null };

const $ = (id) => document.getElementById(id);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const fmt = (v) => (v === null || v === undefined || v === '') ? '-' : v;
const money = (v, cur) => (v === null || v === undefined || v === '') ? '-' : `${cur ? cur + ' ' : ''}${Number(v).toLocaleString('en-IN', { maximumFractionDigits: 2 })}`;
const fmtDate = (v) => {
  if (!v) return '-';
  const s = String(v);
  return s.replace('T', ' ').replace(/\.\d+/, '').replace(/Z|([+-]\d\d:\d\d)$/, (m) => m === 'Z' ? ' UTC' : ` ${m}`);
};
const shortId = (v) => {
  const s = String(v || '');
  return s.length > 12 ? `${s.slice(0, 8)}…${s.slice(-4)}` : s || '-';
};

function toast(msg, type = 'info') {
  const el = document.createElement('div');
  el.className = `toast ${type === 'error' ? 'toast-error' : type === 'success' ? 'toast-success' : ''}`;
  el.textContent = msg;
  $('toastContainer').appendChild(el);
  setTimeout(() => el.remove(), 3500);
}

async function api(path, options = {}) {
  const res = await fetch(path, { headers: { 'Accept': 'application/json', ...(options.headers || {}) }, ...options });
  const text = await res.text();
  let data;
  try { data = text ? JSON.parse(text) : null; } catch { data = text; }
  if (!res.ok) {
    const msg = (data && (data.error || data.message)) ? (data.error || data.message)
      : (typeof data === 'string' && data ? data : `Request failed (${res.status})`);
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
  const titles = { overview: 'Overview', upload: 'Upload Invoice', invoices: 'Invoices', invoiceDetail: 'Invoice Detail', pos: 'Purchase Orders' };
  $('pageTitle').textContent = titles[name] || name;
  if (name === 'overview') loadOverview();
  if (name === 'invoices') loadInvoices();
  if (name === 'pos') loadPos();
}

function statusBadge(status) {
  const s = String(status || '-').toUpperCase();
  const map = {
    APPROVED: 'badge-approved',
    MANUAL_LOOKUP: 'badge-review',
    FAILED: 'badge-rejected',
    INITIATED: 'badge-hold',
    OPEN: 'badge-approved',
    PARTIALLY_BILLED: 'badge-review',
    CLOSED: 'badge-closed',
    CANCELLED: 'badge-rejected'
  };
  const cls = map[s] || '';
  return `<span class="status-badge ${esc(cls)}">${esc(s || '-')}</span>`;
}

function renderStats(invoices, posPage) {
  const items = invoices || [];
  const counts = { APPROVED: 0, MANUAL_LOOKUP: 0, FAILED: 0, INITIATED: 0 };
  items.forEach(i => { const k = String(i.status || '').toUpperCase(); if (counts[k] !== undefined) counts[k]++; });
  const poItems = (posPage && posPage.content) || [];
  const openPos = poItems.filter(p => p.status === 'OPEN' || p.status === 'PARTIALLY_BILLED').length;
  const cards = [
    ['Total Invoices', items.length, 'Loaded from recent page'],
    ['Approved', counts.APPROVED, 'Validated / auto-approved'],
    ['Manual Lookup', counts.MANUAL_LOOKUP, 'Needs reviewer decision'],
    ['Failed', counts.FAILED, 'Rejected or processing errors'],
    ['Purchase Orders', poItems.length, `${openPos} open/partially billed (page)`],
  ];
  $('statsGrid').innerHTML = cards.map(([label, value, sub]) => `
    <div class="stat-card"><span class="stat-label">${esc(label)}</span><strong class="stat-value">${esc(value)}</strong><span class="stat-sub">${esc(sub)}</span></div>
  `).join('');
}

async function loadOverview() {
  try {
    const [invPage, poPage] = await Promise.all([
      api('/api/v1/invoices?page=0&size=100'),
      api('/api/v1/purchase-orders?page=0&size=20')
    ]);
    const items = (invPage && invPage.content) || [];
    renderStats(items, poPage);
    const recent = items.slice(0, 8);
    $('recentInvoicesBody').innerHTML = recent.map(i => rowInvoice(i, true)).join('') || emptyRow(7, 'No invoices yet. Upload an invoice to start.');
  } catch (e) {
    toast(e.message, 'error');
    $('recentInvoicesBody').innerHTML = emptyRow(7, 'Could not load overview: ' + e.message);
  }
}

function rowInvoice(i, compact = false) {
  const id = i.invoiceId || '';
  const label = i.invoiceNumber || shortId(id);
  return `<tr>
    <td><strong>${esc(label)}</strong><div class="muted small-note">${esc(shortId(id))}</div></td>
    <td>${esc(fmt(i.vendorCode))}</td>
    <td>${esc(fmt(i.poNumber))}</td>
    <td>${statusBadge(i.status)}</td>
    <td>${esc(i.confidencePct == null ? '-' : Number(i.confidencePct).toFixed(2))}</td>
    <td>${esc(money(i.totalAmount, i.currency))}</td>
    ${compact ? '' : `<td>${esc(fmtDate(i.createdAt))}</td>`}
    <td class="align-right"><button class="button button-quiet" onclick="openInvoice('${esc(id)}')">View</button></td>
  </tr>`;
}
function emptyRow(cols, msg) { return `<tr><td colspan="${cols}"><div class="empty-state" style="padding:20px 0;"><strong>${esc(msg)}</strong></div></td></tr>`; }

async function loadInvoices() {
  try {
    const params = new URLSearchParams();
    params.set('page', String(state.invoicePage));
    params.set('size', '20');
    const status = $('filterStatus').value; if (status) params.set('status', status);
    const vendor = $('filterVendor').value.trim(); if (vendor) params.set('vendorCode', vendor);
    const minC = $('filterMinConfidence').value; if (minC !== '') params.set('minConfidence', minC);
    const from = $('filterFromDate').value.trim(); if (from) params.set('fromDate', from);
    const to = $('filterToDate').value.trim(); if (to) params.set('toDate', to);
    const data = await api('/api/v1/invoices?' + params.toString());
    const items = (data && data.content) || [];
    $('invoicesTableBody').innerHTML = items.map(i => rowInvoice(i, false)).join('') || emptyRow(8, 'No invoices found.');
    const pageNo = (data && typeof data.number === 'number') ? data.number + 1 : 1;
    const totalPages = Math.max((data && data.totalPages) || 1, 1);
    const total = (data && data.totalElements) || items.length;
    $('invoicesPagination').innerHTML = `
      <span>Page ${pageNo} of ${totalPages} · ${total} total</span>
      <span style="margin-left:auto; display:flex; gap:8px;">
        <button class="button button-quiet" ${data && data.first ? 'disabled' : ''} onclick="changeInvoicePage(-1)">Prev</button>
        <button class="button button-quiet" ${data && data.last ? 'disabled' : ''} onclick="changeInvoicePage(1)">Next</button>
      </span>`;
  } catch (e) {
    toast(e.message, 'error');
    $('invoicesTableBody').innerHTML = emptyRow(8, 'Could not load invoices: ' + e.message);
  }
}
function changeInvoicePage(delta) { state.invoicePage = Math.max(0, state.invoicePage + delta); loadInvoices(); }

async function openInvoice(id) {
  if (!id) return;
  state.selectedInvoiceId = id;
  showSection('invoiceDetail');
  $('invoiceDetailContent').innerHTML = '<div class="table-card panel"><div class="muted">Loading invoice...</div></div>';
  try {
    const inv = await api(`/api/v1/invoices/${encodeURIComponent(id)}`);
    renderInvoiceDetail(inv);
  } catch (e) {
    $('invoiceDetailContent').innerHTML = `<div class="form-error">${esc(e.message)}</div>`;
  }
}

function normalizeList(v) {
  if (!v) return [];
  if (Array.isArray(v)) return v;
  return [v];
}

function renderInvoiceDetail(inv) {
  const meta = inv.meta || inv.metadata || {};
  const warnings = normalizeList(inv.warnings).concat(normalizeList(meta.extractionWarnings));
  const reasons = normalizeList(meta.reasonCodes);
  const candidates = normalizeList(meta.candidatePos || inv.candidatePos);
  const lines = inv.lineItems || [];
  const linked = inv.linkedPoItems || [];
  const po = inv.po || null;
  const decision = meta.manualDecision || null;

  $('invoiceDetailContent').innerHTML = `
    <div class="detail-grid">
      <div class="table-card panel">
        <h3>Invoice summary</h3>
        <div class="kv">
          <div class="k">Invoice ID</div><div class="v"><strong>${esc(inv.invoiceId || '-')}</strong></div>
          <div class="k">Status</div><div class="v">${statusBadge(inv.status)}</div>
          <div class="k">Confidence</div><div class="v">${esc(inv.confidencePct == null ? '-' : Number(inv.confidencePct).toFixed(2) + '%')}</div>
          <div class="k">Invoice number</div><div class="v">${esc(fmt(inv.invoiceNumber))}</div>
          <div class="k">Invoice date</div><div class="v">${esc(fmt(inv.invoiceDate))}</div>
          <div class="k">Vendor</div><div class="v">${esc(fmt(inv.vendorCode))}${inv.vendorGstin ? ` <span class="muted">(${esc(inv.vendorGstin)})</span>` : ''}</div>
          <div class="k">PO number</div><div class="v">${esc(fmt(inv.poNumber))}</div>
          <div class="k">Currency</div><div class="v">${esc(fmt(inv.currency))}</div>
          <div class="k">Subtotal / Tax / Total</div><div class="v">${esc(fmt(inv.subtotalAmount))} / ${esc(fmt(inv.taxAmount))} / <strong>${esc(fmt(inv.totalAmount))}</strong></div>
          <div class="k">Source file</div><div class="v">${esc(fmt(inv.sourceFileName))}</div>
          <div class="k">Created</div><div class="v">${esc(fmtDate(inv.createdAt))}</div>
          <div class="k">Error</div><div class="v" style="color:#b45353;">${esc(fmt(inv.errorMessage))}</div>
        </div>
      </div>

      <div class="table-card panel">
        <h3>Validation / decision</h3>
        <div style="margin-bottom:12px;">
          <div class="muted small-note" style="margin-bottom:8px;">Reason codes</div>
          <div>${reasons.length ? reasons.map(r => `<span class="chip reason-chip" style="margin:2px;">${esc(typeof r === 'string' ? r : JSON.stringify(r))}</span>`).join('') : '<span class="muted">No reason codes</span>'}</div>
        </div>
        <div style="margin-bottom:12px;">
          <div class="muted small-note" style="margin-bottom:8px;">Warnings</div>
          ${warnings.length ? `<ul class="plain-list">${warnings.map(w => `<li>${esc(typeof w === 'string' ? w : JSON.stringify(w))}</li>`).join('')}</ul>` : '<span class="muted">No warnings</span>'}
        </div>
        <div style="margin-bottom:12px;">
          <div class="muted small-note" style="margin-bottom:8px;">Candidate POs</div>
          <div>${candidates.length ? candidates.map(c => `<span class="chip" style="margin:2px;">${esc(typeof c === 'string' ? c : JSON.stringify(c))}</span>`).join('') : '<span class="muted">None</span>'}</div>
        </div>
        ${decision ? `<div style="margin-bottom:12px;"><div class="muted small-note" style="margin-bottom:8px;">Manual decision</div><pre class="json">${esc(JSON.stringify(decision, null, 2))}</pre></div>` : ''}
        ${String(inv.status).toUpperCase() === 'MANUAL_LOOKUP' ? `
        <div style="margin-top:16px; border-top:1px solid #eee; padding-top:12px;">
          <h4 style="margin:0 0 10px;">Manual review action</h4>
          <div class="stack">
            <label class="field"><span>Reviewer</span><input id="decisionReviewer" placeholder="ap.reviewer"></label>
            <label class="field"><span>Notes / reason</span><input id="decisionNotes" placeholder="Reason for decision"></label>
            <div style="display:flex; gap:8px; flex-wrap:wrap;">
              <button class="button button-primary" onclick="submitDecision('APPROVE')">Approve</button>
              <button class="button button-danger" onclick="submitDecision('REJECT')">Reject</button>
            </div>
          </div>
        </div>` : ''}
      </div>
    </div>

    <div class="table-card" style="margin-top:16px;">
      <div class="panel" style="box-shadow:none;border:0;border-radius:0;padding-bottom:0;"><h3 style="margin:0;">Line items</h3></div>
      <div class="table-scroll"><table>
        <thead><tr><th>#</th><th>Product</th><th>Description</th><th>PO</th><th>Qty</th><th>Unit</th><th>Amount</th><th>Tax</th><th>Total</th><th>Allocated qty</th></tr></thead>
        <tbody>${lines.map(l => `<tr>
          <td>${esc(fmt(l.lineNo))}</td><td>${esc(fmt(l.productCode))}</td><td>${esc(fmt(l.description))}</td><td>${esc(fmt(l.poNumber))}</td>
          <td>${esc(fmt(l.qty))}</td><td>${esc(fmt(l.unitPrice))}</td><td>${esc(fmt(l.amount))}</td><td>${esc(fmt(l.taxAmount))}</td><td>${esc(fmt(l.totalAmount))}</td><td>${esc(fmt(l.allocatedQty))}</td>
        </tr>`).join('') || emptyRow(10, 'No line items')}</tbody>
      </table></div>
    </div>

    ${po ? `
    <div class="table-card" style="margin-top:16px;">
      <div class="panel" style="box-shadow:none;border:0;border-radius:0;padding-bottom:0;"><h3 style="margin:0;">Linked PO</h3><p class="muted small-note">PO ${esc(po.poNumber || '-') } · ${esc(po.vendorCode || '-')} · ${statusBadge(po.status)}</p></div>
      <div class="table-scroll"><table>
        <thead><tr><th>Product</th><th>Description</th><th>Qty</th><th>Remaining</th><th>Unit</th><th>Amount</th><th>Tax</th><th>Total</th></tr></thead>
        <tbody>${(po.items || []).map(i => `<tr><td>${esc(fmt(i.productCode))}</td><td>${esc(fmt(i.description))}</td><td>${esc(fmt(i.qty))}</td><td>${esc(fmt(i.remainingQty))}</td><td>${esc(fmt(i.unitPrice))}</td><td>${esc(fmt(i.amount))}</td><td>${esc(fmt(i.taxAmount))}</td><td>${esc(fmt(i.totalAmount))}</td></tr>`).join('') || emptyRow(8,'No PO items')}</tbody>
      </table></div>
    </div>` : ''}

    ${linked.length ? `
    <div class="table-card" style="margin-top:16px;">
      <div class="panel" style="box-shadow:none;border:0;border-radius:0;padding-bottom:0;"><h3 style="margin:0;">Linked PO line allocations</h3></div>
      <div class="table-scroll"><table>
        <thead><tr><th>Invoice line</th><th>PO item</th><th>Product</th><th>Description</th><th>Qty</th><th>Remaining qty</th><th>Unit</th><th>Total</th></tr></thead>
        <tbody>${linked.map(i => `<tr><td>${esc(fmt(i.invoiceLineItemId))}</td><td>${esc(fmt(i.poItemId))}</td><td>${esc(fmt(i.productCode))}</td><td>${esc(fmt(i.description))}</td><td>${esc(fmt(i.qty))}</td><td>${esc(fmt(i.remainingQty))}</td><td>${esc(fmt(i.unitPrice))}</td><td>${esc(fmt(i.totalAmount))}</td></tr>`).join('')}</tbody>
      </table></div>
    </div>` : ''}

    <div class="table-card" style="margin-top:16px;">
      <div class="panel" style="box-shadow:none;border:0;border-radius:0;padding-bottom:0;"><h3 style="margin:0;">Raw metadata</h3></div>
      <div style="padding:0 22px 22px 22px;"><pre class="json">${esc(JSON.stringify(meta, null, 2))}</pre></div>
    </div>`;
}

async function submitDecision(decision) {
  try {
    const body = {
      decision,
      reviewer: ($('decisionReviewer').value || 'demo.user').trim(),
      notes: ($('decisionNotes').value || '').trim()
    };
    const res = await api(`/api/v1/invoices/${encodeURIComponent(state.selectedInvoiceId)}/decision`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body)
    });
    toast(`Invoice ${decision.toLowerCase()}d`, 'success');
    renderInvoiceDetail(res);
    loadOverview();
  } catch (e) {
    toast(e.message, 'error');
  }
}

async function handleUpload(e) {
  e.preventDefault();
  const file = $('invoiceFile').files[0];
  if (!file) return;
  const btn = $('uploadButton');
  btn.disabled = true;
  $('uploadStatus').textContent = 'Processing... (synchronous; may take a few seconds)';
  $('uploadResult').innerHTML = '';
  try {
    const fd = new FormData();
    fd.append('file', file);
    const tenantId = $('uploadTenantId').value.trim();
    const path = tenantId ? `/api/v1/invoices/upload?tenantId=${encodeURIComponent(tenantId)}` : '/api/v1/invoices/upload';
    const res = await api(path, { method: 'POST', body: fd });
    $('uploadStatus').textContent = res.message || 'Done';
    renderUploadResult(res);
    toast('Invoice processed', 'success');
    loadOverview();
  } catch (e) {
    $('uploadStatus').textContent = 'Error: ' + e.message;
    toast(e.message, 'error');
  } finally {
    btn.disabled = false;
  }
}

function renderUploadResult(res) {
  const inv = (res && res.invoices && res.invoices[0]) || res || {};
  const invoiceId = inv.invoiceId || '';
  $('uploadResult').innerHTML = `
    <div class="table-card panel">
      <h3>Result</h3>
      <div class="kv">
        <div class="k">Message</div><div class="v">${esc(res.message || '-')}</div>
        <div class="k">Status</div><div class="v">${statusBadge(inv.status)}</div>
        <div class="k">Invoice ID</div><div class="v">${esc(invoiceId || '-')} ${invoiceId ? `<button class="button button-quiet" style="margin-left:8px;" onclick="openInvoice('${esc(invoiceId)}')">Open detail</button>` : ''}</div>
        <div class="k">Confidence</div><div class="v">${esc(inv.confidencePct == null ? '-' : Number(inv.confidencePct).toFixed(2) + '%')}</div>
        <div class="k">PO / Vendor</div><div class="v">${esc(fmt(inv.poNumber))} / ${esc(fmt(inv.vendorCode))}</div>
        <div class="k">Total</div><div class="v">${esc(money(inv.totalAmount, inv.currency))}</div>
        <div class="k">Error</div><div class="v" style="color:#b45353;">${esc(fmt(inv.errorMessage))}</div>
      </div>
      <details style="margin-top:14px;">
        <summary class="muted" style="cursor:pointer;">Raw response</summary>
        <pre class="json" style="margin-top:10px;">${esc(JSON.stringify(res, null, 2))}</pre>
      </details>
    </div>`;
}

async function loadPos() {
  try {
    const params = new URLSearchParams();
    params.set('page', String(state.poPage));
    params.set('size', '20');
    const poNumber = $('poFilterNumber').value.trim(); if (poNumber) params.set('poNumber', poNumber);
    const vendor = $('poFilterVendor').value.trim(); if (vendor) params.set('vendorCode', vendor);
    const status = $('poFilterStatus').value; if (status) params.set('status', status);
    const data = await api('/api/v1/purchase-orders?' + params.toString());
    const items = (data && data.content) || [];
    $('posTableBody').innerHTML = items.map(po => {
      const total = Number(po.totalAmount || 0);
      const allocated = Number(po.allocatedAmount || 0);
      const remaining = total - allocated;
      return `<tr>
        <td><strong>${esc(fmt(po.poNumber))}</strong><div class="muted small-note">${esc(shortId(po.poId))}</div></td>
        <td>${esc(fmt(po.vendorCode))}</td>
        <td>${esc(money(po.totalAmount, po.currency))}</td>
        <td>${esc(money(po.allocatedAmount, po.currency))}</td>
        <td>${esc(money(remaining, po.currency))}</td>
        <td>${statusBadge(po.status)}</td>
        <td>${(po.items || []).length} line(s)</td>
        <td class="align-right"><button class="button button-quiet" onclick='showPoDetail(${JSON.stringify(JSON.stringify(po))})'>View</button></td>
      </tr>`;
    }).join('') || emptyRow(8, 'No purchase orders found.');
    const pageNo = (data && typeof data.number === 'number') ? data.number + 1 : 1;
    const totalPages = Math.max((data && data.totalPages) || 1, 1);
    const total = (data && data.totalElements) || items.length;
    $('posPagination').innerHTML = `
      <span>Page ${pageNo} of ${totalPages} · ${total} total</span>
      <span style="margin-left:auto; display:flex; gap:8px;">
        <button class="button button-quiet" ${data && data.first ? 'disabled' : ''} onclick="changePoPage(-1)">Prev</button>
        <button class="button button-quiet" ${data && data.last ? 'disabled' : ''} onclick="changePoPage(1)">Next</button>
      </span>`;
  } catch (e) {
    toast(e.message, 'error');
    $('posTableBody').innerHTML = emptyRow(8, 'Could not load purchase orders: ' + e.message);
  }
}
function changePoPage(d) { state.poPage = Math.max(0, state.poPage + d); loadPos(); }
function showPoDetail(jsonStr) {
  const po = JSON.parse(jsonStr);
  const items = po.items || [];
  const total = Number(po.totalAmount || 0);
  const allocated = Number(po.allocatedAmount || 0);
  $('poDetail').innerHTML = `
    <div class="table-card panel">
      <div class="section-heading" style="margin-bottom:10px;">
        <div>
          <h3 style="margin:0;">PO ${esc(fmt(po.poNumber))}</h3>
          <p class="muted small-note">Vendor ${esc(fmt(po.vendorCode))} · ${statusBadge(po.status)}</p>
        </div>
      </div>
      <div class="kv" style="margin-bottom:14px;">
        <div class="k">PO ID</div><div class="v">${esc(fmt(po.poId))}</div>
        <div class="k">Total / Allocated / Remaining</div><div class="v">${esc(money(po.totalAmount, po.currency))} / ${esc(money(po.allocatedAmount, po.currency))} / <strong>${esc(money(total - allocated, po.currency))}</strong></div>
        <div class="k">Tolerance</div><div class="v">${esc(fmt(po.tolerancePct))}% / cap ${esc(fmt(po.toleranceAbsCap))}</div>
      </div>
      <div class="table-scroll"><table>
        <thead><tr><th>Product</th><th>Description</th><th>Qty</th><th>Remaining</th><th>Unit</th><th>Amount</th><th>Tax</th><th>Total</th></tr></thead>
        <tbody>${items.map(i => `<tr><td>${esc(fmt(i.productCode))}</td><td>${esc(fmt(i.description))}</td><td>${esc(fmt(i.qty))}</td><td>${esc(fmt(i.remainingQty))}</td><td>${esc(fmt(i.unitPrice))}</td><td>${esc(fmt(i.amount))}</td><td>${esc(fmt(i.taxAmount))}</td><td>${esc(fmt(i.totalAmount))}</td></tr>`).join('') || emptyRow(8, 'No items')}</tbody>
      </table></div>
      <details style="margin-top:14px;">
        <summary class="muted" style="cursor:pointer;">Raw PO JSON</summary>
        <pre class="json" style="margin-top:10px;">${esc(JSON.stringify(po, null, 2))}</pre>
      </details>
    </div>`;
}

async function handleManualPo(e) {
  e.preventDefault();
  try {
    const raw = $('poJsonInput').value.trim();
    if (!raw) throw new Error('PO JSON is required');
    const body = JSON.parse(raw);
    const res = await api('/api/v1/purchase-orders', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
    $('manualPoStatus').textContent = 'Saved PO ' + (res.poNumber || '');
    toast('PO saved', 'success');
    $('poDetail').innerHTML = '';
    loadPos();
  } catch (e) {
    $('manualPoStatus').textContent = 'Error: ' + e.message;
    toast(e.message, 'error');
  }
}

async function handlePoUpload(e) {
  e.preventDefault();
  const file = $('poFile').files[0];
  if (!file) return;
  const btn = $('poUploadButton');
  btn.disabled = true;
  $('poUploadStatus').textContent = 'Extracting...';
  $('poUploadResult').innerHTML = '';
  try {
    const fd = new FormData();
    fd.append('file', file);
    const tenantId = $('poTenantId').value.trim();
    const path = tenantId ? `/api/v1/purchase-orders/upload?tenantId=${encodeURIComponent(tenantId)}` : '/api/v1/purchase-orders/upload';
    const res = await api(path, { method: 'POST', body: fd });
    $('poUploadStatus').textContent = 'Saved PO ' + (res.poNumber || '');
    $('poUploadResult').innerHTML = `<pre class="json">${esc(JSON.stringify(res, null, 2))}</pre>`;
    toast('PO extracted and saved', 'success');
    loadPos();
  } catch (e) {
    $('poUploadStatus').textContent = 'Error: ' + e.message;
    toast(e.message, 'error');
  } finally {
    btn.disabled = false;
  }
}

function fillSamplePo() {
  const sample = {
    poNumber: "PO-2001",
    vendorCode: "VEND-001",
    currency: "INR",
    totalAmount: 1000,
    tolerancePct: 2.0,
    toleranceAbsCap: 1000,
    status: "OPEN",
    items: [
      { productCode: "ITEM-1", description: "Sample item", qty: 1, remainingQty: 1, unitPrice: 847.46, amount: 847.46, taxAmount: 152.54, totalAmount: 1000 }
    ]
  };
  $('poJsonInput').value = JSON.stringify(sample, null, 2);
}

async function resetAndSeedPos() {
  const ok = window.confirm('This will DELETE all invoices and purchase orders, then create 100 fresh purchase orders. Continue?');
  if (!ok) return;
  const btn = $('resetSeedPosButton');
  const status = $('resetSeedPosStatus');
  btn.disabled = true;
  status.textContent = 'Resetting database and seeding purchase orders...';
  try {
    const res = await api('/api/v1/purchase-orders/reset-and-seed', { method: 'POST' });
    status.textContent = `Done: ${res.purchaseOrdersCreated} POs, ${res.lineItemsCreated} line items created.`;
    toast(`Reset complete: ${res.purchaseOrdersCreated} POs seeded`, 'success');
    state.poPage = 0;
    $('poDetail').innerHTML = '';
    await Promise.all([loadPos(), loadOverview()]);
  } catch (e) {
    status.textContent = 'Error: ' + e.message;
    toast(e.message, 'error');
  } finally {
    btn.disabled = false;
  }
}

function clearInvoiceFilters() {
  $('filterStatus').value = '';
  $('filterVendor').value = '';
  $('filterMinConfidence').value = '';
  $('filterFromDate').value = '';
  $('filterToDate').value = '';
  state.invoicePage = 0;
  loadInvoices();
}

function bind() {
  document.querySelectorAll('.nav-item[data-section]').forEach(btn => btn.addEventListener('click', () => showSection(btn.dataset.section)));
  $('uploadForm').addEventListener('submit', handleUpload);
  $('refreshOverviewButton').addEventListener('click', loadOverview);
  $('refreshInvoicesButton').addEventListener('click', () => { state.invoicePage = 0; loadInvoices(); });
  $('applyInvoiceFilters').addEventListener('click', () => { state.invoicePage = 0; loadInvoices(); });
  $('clearInvoiceFilters').addEventListener('click', clearInvoiceFilters);
  $('backToInvoicesButton').addEventListener('click', () => showSection('invoices'));
  $('refreshPosButton').addEventListener('click', () => { state.poPage = 0; loadPos(); });
  $('applyPoFilters').addEventListener('click', () => { state.poPage = 0; loadPos(); });
  $('manualPoForm').addEventListener('submit', handleManualPo);
  $('poUploadForm').addEventListener('submit', handlePoUpload);
  $('fillSamplePoButton').addEventListener('click', fillSamplePo);
  $('resetSeedPosButton').addEventListener('click', resetAndSeedPos);
}

window.showSection = showSection;
window.openInvoice = openInvoice;
window.changeInvoicePage = changeInvoicePage;
window.changePoPage = changePoPage;
window.showPoDetail = showPoDetail;
window.submitDecision = submitDecision;

bind();
showSection('overview');
