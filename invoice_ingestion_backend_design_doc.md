# Invoice Ingestion & PO Verification Backend — Design Doc

## 1. Overview
**Problem:** Process vendor invoice files (PDF/image/DOC/DOCX), extract data, validate against Purchase Orders (PO), and return a clear decision with reasons.  
**Type:** College project / case-study backend (runnable locally, free/open-source stack).

**Stack**
- Java + Spring Boot (REST, synchronous processing)
- Spring AI (OpenAI-compatible starter) with OpenRouter free model (`openrouter/free`)
- PostgreSQL 16 (`JSONB` for flexible fields)
- Local filesystem storage behind `ObjectStoragePort` (swappable to S3/GCS later)
- Docker Compose (Postgres + app)
- Swagger/OpenAPI via `springdoc-openapi`

---

## 2. Goals / Non-Goals
### Goals
- Upload invoice, extract fields via LLM, validate deterministically against PO, return decision in same API call.
- Persist state/audit in DB (`INITIATED -> APPROVED/MANUAL_LOOKUP/FAILED`).
- Handle messy invoices, duplicates, split invoices, multi-PO invoices, and manual review cases with reasons.

### Non-Goals
- ERP/accounting write-back, email inbox polling, vendor onboarding/KYC.
- Async queue/messaging (no Kafka/Redis/async workers).
- Auth/RBAC (can be added later), multi-region HA.
- GST type validation (GSTIN is stored only).

---

## 3. Locked Business Rules

### 3.1 Processing Flow (Synchronous)
`POST /upload` does: preflight + store file -> dedup check -> create `INITIATED` row -> guardrail -> LLM extraction -> deterministic validation -> final status + DB update -> response.

### 3.2 Deduplication
- **Layer 1 (file hash, pre-LLM):** same `tenant_id + source_file_sha256` in active record (`INITIATED/APPROVED/MANUAL_LOOKUP`) => return existing record with `duplicateOfId` and message `Duplicate invoice already exists in DB` (no LLM call, no new row).
- **Layer 2 (business fingerprint, post-extraction):** fingerprint = normalized `vendor_code|invoice_no|currency|total_amount|invoice_date`. On active collision => mark/return duplicate-exists (no confusing second approved record).
- **Layer 3 (near-duplicate soft flag):** same vendor+PO+total within configurable window (default 30 days) => flag in `warnings_json`; route to `MANUAL_LOOKUP` when review is needed.

### 3.3 Extraction & Guardrails
- Guardrails (deterministic + LLM): corrupt/password-protected/non-invoice => `FAILED`; hidden prompt-injection/instruction text => `FAILED` with reason (e.g. `PROMPT_INJECTION_DETECTED`).
- LLM returns strict JSON (mapped to typed DTO/record): header + line items + overall `confidence_pct` (0-100).
- Missing critical fields (invoice no/date/total/PO reference etc.) => `MANUAL_LOOKUP` with reason.

### 3.4 Decision Rules
- **Confidence:** overall only, threshold `95%` (configurable). `< 95%` => `MANUAL_LOOKUP`.
- **Amount tolerance:** `allowed = min(2% of validated base amount, INR 1000 equivalent)`.  
  - within tolerance => `APPROVED` with warning (e.g. `AMOUNT_WITHIN_TOLERANCE`)  
  - above tolerance (over allowed/remaining) => `FAILED`
- **Quantity:** strict (no qty tolerance).
- **Qty/Amount matrix**
  - Qty matches + amount within tolerance => `APPROVED` (warning if needed)
  - Qty matches + amount above tolerance => `FAILED`
  - Qty mismatch + amount matches => `FAILED`
  - Qty mismatch + amount mismatch, both less than PO/remaining and unit price matches PO => `APPROVED` (partial)
  - Qty mismatch + amount mismatch, both greater beyond tolerance => `FAILED`
  - Unit price mismatch but total less => `MANUAL_LOOKUP`
  - Billed qty > PO remaining qty => `MANUAL_LOOKUP`
- **Extra charges (freight etc.):** within tolerance => `APPROVED` with warning; outside tolerance => `FAILED`.
- **PO cases:** no PO reference or multiple plausible POs => `MANUAL_LOOKUP` with candidate POs listed. One invoice across multiple POs => allocate by line; any unmapped/ambiguous line => whole invoice `MANUAL_LOOKUP`.
- **PO remaining/close:** track `remaining_qty` on PO items (strict). On reserve/commit decrement; on release/reject restore. If remaining allocatable amount <= INR 99 equivalent (configurable) => mark PO `CLOSED`.
- **Corrected invoice:** store `document_type`, `replaces_invoice_id`, `correction_ref`. If earlier related invoice failed and PO still open => approve corrected invoice. If earlier approved / PO closed or fully paid => duplicate-exists.
- **Manual decision:** only for `MANUAL_LOOKUP`. `APPROVE` => `APPROVED` + commit reserved amount/qty. `REJECT` => `FAILED` with `REJECTED_BY_REVIEWER: <reason>` + release reserved amount/qty.
- **Every non-approved case must include a reason** (`error_message`/`warnings_json`/`meta_json`).

---

## 4. API Design (Swagger)

Swagger UI: `/swagger-ui/index.html`  
OpenAPI JSON: `/v3/api-docs`

### 4.1 Invoice APIs
#### `POST /api/v1/invoices/upload` (multipart/form-data)
Uploads invoice file (`file`, optional `tenantId`), processes synchronously, returns decision.

**Response (200)**
```json
{
  "sourceFileId": "f4b8...",
  "duplicateOfId": null,
  "message": "Invoice processed",
  "invoices": [
    {
      "invoiceId": "7d1a4b20-9e3c-4f11-8a22-1c2d3e4f5a6b",
      "status": "APPROVED",
      "confidencePct": 97.4,
      "errorMessage": null,
      "warnings": [],
      "reasonCodes": ["WITHIN_TOLERANCE"]
    }
  ]
}
```
Duplicate file response returns existing record with `message: "Duplicate invoice already exists in DB"`.

#### `GET /api/v1/invoices/{invoiceId}`
Returns invoice details, extracted fields, line items, warnings, candidate POs, allocation/validation metadata.

#### `GET /api/v1/invoices`
Paginated list with filters: `status`, `vendorCode`, `minConfidence`, `fromDate`, `toDate`.

#### `POST /api/v1/invoices/{invoiceId}/decision`
Manual review action for `MANUAL_LOOKUP` only.
```json
{ "decision": "APPROVE|REJECT", "reviewer": "ap.reviewer", "notes": "reason" }
```

### 4.2 PO APIs
#### `POST /api/v1/purchase-orders` (application/json)
Frontend sends exact structured PO JSON; backend validates and saves directly (no LLM).
```json
{
  "tenantId": "default",
  "poNumber": "PO-90042",
  "vendorCode": "VEND-102",
  "currency": "INR",
  "totalAmount": 1180.00,
  "tolerancePct": 2.0,
  "status": "OPEN",
  "items": [
    {
      "productCode": "SKU-441",
      "description": "Widget A",
      "qty": 10.0,
      "remainingQty": 10.0,
      "unitPrice": 100.0,
      "amount": 1000.00,
      "taxAmount": 180.00,
      "totalAmount": 1180.00
    }
  ]
}
```

#### `POST /api/v1/purchase-orders/upload` (multipart/form-data)
Uploads PO PDF (`file`, optional `tenantId`); backend extracts PO via LLM, validates, saves, returns saved PO + extraction metadata.

#### `GET /api/v1/purchase-orders`
Lists POs for demo/testing.

---

## 5. Data Model (PostgreSQL, 4 Tables)

### Tables
1. **`invoices`** (parent, one row per detected invoice)  
   Key fields: `invoice_id`, `tenant_id`, `source_file_sha256`, `file_sha256`, `invoice_fingerprint`, `vendor_code`, `vendor_gstin`, `invoice_number`, `invoice_date`, `po_number`, `document_type`, `replaces_invoice_id`, `correction_ref`, `currency`, `subtotal/tax/total_amount`, `confidence_pct`, `status`, `error_message`, `warnings_json`, `duplicate_of_id`, `meta_json`, timestamps.
2. **`invoice_line_items`** (child)  
   Key fields: `line_item_id`, `invoice_id`, `line_no`, `product_code`, `description`, `po_number`, `po_item_id`, `qty`, `allocated_qty`, `unit_price`, `amount`, `allocated_amount`, `tax_amount`, `total_amount`, `extra_json`.
3. **`purchase_orders`**  
   Key fields: `po_id`, `tenant_id`, `po_number`, `vendor_code`, `currency`, `total_amount`, `allocated_amount`, `tolerance_pct`, `tolerance_abs_cap`, `status`, `meta_json`.
4. **`purchase_order_items`**  
   Key fields: `po_item_id`, `po_id`, `product_code`, `description`, `qty`, `remaining_qty`, `unit_price`, `amount`, `tax_amount`, `total_amount`.

### Constraints / Indexes
- `uq_tenant_po` unique (`tenant_id`, `po_number`)
- `uq_invoice_line` unique (`invoice_id`, `line_no`)
- `idx_invoices_source_file_dedup` on (`tenant_id`, `source_file_sha256`, `created_at desc`)
- `uq_active_invoice_fingerprint` unique partial index on (`tenant_id`, `invoice_fingerprint`) where fingerprint not null and status in (`INITIATED`,`APPROVED`,`MANUAL_LOOKUP`)

### Allocation Rules
- `po.allocated_amount` = total reserved/committed amount for non-failed allocations (released/restored on reject/failure).
- Lock PO row (`SELECT ... FOR UPDATE`) before reserve/commit/release.
- `remaining_qty` is strict; decrement on reserve/commit, increment on release.
- Allocation state follows invoice status (no separate allocation table): `APPROVED`=committed, `MANUAL_LOOKUP`=reserved, `FAILED/REJECTED`=released.

---

## 6. High-Level Flow

```text
Client (UI/Postman/Swagger)
   -> POST /api/v1/invoices/upload (sync)
      -> Store file (ObjectStoragePort)
      -> Layer 1 file dedup (DB)
      -> Create invoice row: INITIATED
      -> Preflight/normalize
      -> Guardrail (LLM + deterministic)
      -> LLM extraction (LlmService -> factory -> provider)
      -> Save line items + fingerprint dedup
      -> PO validation (lock PO rows, qty/amount/tolerance rules)
      -> Persist final status + reasons + allocation updates
   <- 200 OK decision response
```

---

## 7. Module Structure

```text
invoice-ingestion-platform/
├── docker-compose.yml
├── pom.xml
├── README.md
├── common/                                 # DTOs, storage port, utils
│   └── src/main/java/com/project/common/
│       ├── dto/
│       ├── storage/                        # ObjectStoragePort + LocalFilesystemStorageAdapter
│       └── utils/
├── llm_adaptor/                            # LLM boundary (single service for other modules)
│   └── src/main/
│       ├── resources/prompts/
│       │   ├── guardrail_v1.st
│       │   ├── invoice_extract_v1.st
│       │   └── po_extract_v1.st
│       └── java/com/project/llm/
│           ├── api/                        # LlmProvider interface
│           ├── service/                   # LlmService + LlmServiceImpl
│           ├── factory/                    # LlmProviderFactory
│           ├── llm_provider_1/             # OpenRouter provider
│           └── llm_provider_2/             # Future provider placeholder
└── invoice_ingestion_service/              # Main Spring Boot app
    └── src/main/
        ├── resources/
        │   ├── application.yaml
        │   └── db/migration/V1__init.sql
        └── java/com/project/ingestion/
            ├── controller/                 # InvoiceController, PurchaseOrderController
            ├── service/                    # Upload/Processing/PO/Decision services
            ├── entity/ mapper/ model/ enums/ utils/ configs/ exceptions/
            └── config/OpenApiConfig.java   # Swagger config
```

---

## 8. Configuration (minimum)
`application.yaml` keys:
- `app.llm.provider=openrouter`
- `app.confidence.threshold=95.0`
- `app.tolerance.percent=2.0`
- `app.tolerance.abs-cap-inr=1000`
- `app.po.close-remaining-inr-lte=99`
- `app.dedup.near-duplicate-window-days=30`
- `app.storage.type=local` / `app.storage.local.base-path=./uploads`
- DB/OpenRouter env vars: `OPENROUTER_API_KEY`, `SPRING_DATASOURCE_*`

---

## 9. Edge Cases Covered
- Blurry/low-confidence scan => `MANUAL_LOOKUP`
- Multi-page table (all pages processed, totals validated)
- Multiple invoices in one PDF => split into multiple invoice rows (same source file)
- Corrupt/password-protected file => `FAILED`
- Hidden prompt injection text => `FAILED` (`PROMPT_INJECTION_DETECTED`)
- Missing critical fields => `MANUAL_LOOKUP` with reason
- No PO reference / multiple plausible POs / unmapped multi-PO line => `MANUAL_LOOKUP` with candidates
- Amount within tolerance => `APPROVED` with warning; above tolerance => `FAILED`
- Billed qty > remaining qty => `MANUAL_LOOKUP`
- Extra charges outside tolerance => `FAILED`
- Exact duplicate file/fingerprint (already exists) => duplicate-exists response
- Corrected invoice: replaces failed/open case can be approved; approved/closed case treated as duplicate-exists
- GSTIN extracted/stored only (no GST type validation)
