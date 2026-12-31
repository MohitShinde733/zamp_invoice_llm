CREATE TABLE IF NOT EXISTS invoices (
    invoice_id          UUID PRIMARY KEY,
    tenant_id           VARCHAR(64) NOT NULL DEFAULT 'default',
    source_file_sha256  CHAR(64) NOT NULL,
    source_storage_uri  TEXT NOT NULL,
    storage_uri         TEXT NOT NULL,
    file_sha256         CHAR(64) NOT NULL,
    invoice_fingerprint VARCHAR(128),
    vendor_code         VARCHAR(64),
    vendor_gstin        VARCHAR(32),
    invoice_number      VARCHAR(128),
    invoice_date        DATE,
    po_number           VARCHAR(64),
    document_type       VARCHAR(32) NOT NULL DEFAULT 'INVOICE',
    replaces_invoice_id UUID REFERENCES invoices(invoice_id),
    correction_ref      VARCHAR(128),
    currency            VARCHAR(8),
    subtotal_amount     NUMERIC(14,2),
    tax_amount          NUMERIC(14,2),
    total_amount        NUMERIC(14,2),
    confidence_pct      NUMERIC(5,2),
    status              VARCHAR(24) NOT NULL,
    error_message       TEXT,
    warnings_json       JSONB NOT NULL DEFAULT '[]'::jsonb,
    duplicate_of_id     UUID REFERENCES invoices(invoice_id),
    meta_json           JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS invoice_line_items (
    line_item_id        UUID PRIMARY KEY,
    invoice_id          UUID NOT NULL REFERENCES invoices(invoice_id) ON DELETE CASCADE,
    line_no             SMALLINT NOT NULL,
    product_code        VARCHAR(128),
    description         TEXT,
    po_number           VARCHAR(64),
    po_item_id          UUID,
    qty                 NUMERIC(14,4),
    allocated_qty       NUMERIC(14,4),
    unit_price          NUMERIC(14,4),
    amount              NUMERIC(14,2),
    allocated_amount    NUMERIC(14,2),
    tax_amount          NUMERIC(14,2),
    total_amount        NUMERIC(14,2),
    extra_json          JSONB NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT uq_invoice_line UNIQUE (invoice_id, line_no)
);

CREATE TABLE IF NOT EXISTS purchase_orders (
    po_id               UUID PRIMARY KEY,
    tenant_id           VARCHAR(64) NOT NULL DEFAULT 'default',
    po_number           VARCHAR(64) NOT NULL,
    vendor_code         VARCHAR(64) NOT NULL,
    currency            VARCHAR(8),
    total_amount        NUMERIC(14,2) NOT NULL,
    allocated_amount    NUMERIC(14,2) NOT NULL DEFAULT 0.00,
    tolerance_pct       NUMERIC(5,2) NOT NULL DEFAULT 2.00,
    tolerance_abs_cap   NUMERIC(14,2) NOT NULL DEFAULT 1000.00,
    status              VARCHAR(24) NOT NULL,
    meta_json           JSONB NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT uq_tenant_po UNIQUE (tenant_id, po_number)
);

CREATE TABLE IF NOT EXISTS purchase_order_items (
    po_item_id          UUID PRIMARY KEY,
    po_id               UUID NOT NULL REFERENCES purchase_orders(po_id) ON DELETE CASCADE,
    product_code        VARCHAR(128) NOT NULL,
    description         TEXT,
    qty                 NUMERIC(14,4) NOT NULL,
    remaining_qty       NUMERIC(14,4) NOT NULL,
    unit_price          NUMERIC(14,4),
    amount              NUMERIC(14,2) NOT NULL,
    tax_amount          NUMERIC(14,2) NOT NULL DEFAULT 0.00,
    total_amount        NUMERIC(14,2) NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_invoices_source_file_dedup
ON invoices (tenant_id, source_file_sha256, created_at DESC);

CREATE UNIQUE INDEX IF NOT EXISTS uq_active_invoice_fingerprint
ON invoices (tenant_id, invoice_fingerprint)
WHERE invoice_fingerprint IS NOT NULL
  AND status IN ('INITIATED', 'APPROVED', 'MANUAL_LOOKUP');
