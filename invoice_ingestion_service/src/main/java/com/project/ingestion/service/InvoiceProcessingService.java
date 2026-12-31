package com.project.ingestion.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.common.dto.InvoiceExtractionResult;
import com.project.common.dto.LineItemDto;
import com.project.common.storage.ObjectStoragePort;
import com.project.common.utils.FileTypeUtils;
import com.project.common.utils.HashUtils;
import com.project.ingestion.entity.InvoiceEntity;
import com.project.ingestion.entity.InvoiceLineItemEntity;
import com.project.ingestion.entity.PurchaseOrderEntity;
import com.project.ingestion.entity.PurchaseOrderItemEntity;
import com.project.ingestion.enums.InvoiceStatus;
import com.project.ingestion.enums.PoStatus;
import com.project.ingestion.exceptions.exceptions.BaseApplicationException;
import com.project.ingestion.exceptions.exceptions.ResourceNotFoundException;
import com.project.ingestion.model.ManualDecisionRequest;
import com.project.ingestion.repository.InvoiceLineItemRepository;
import com.project.ingestion.repository.InvoiceRepository;
import com.project.ingestion.repository.PurchaseOrderItemRepository;
import com.project.ingestion.repository.PurchaseOrderRepository;
import com.project.ingestion.utils.DocumentTextExtractor;
import com.project.llm.service.LlmService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class InvoiceProcessingService {
    private final InvoiceRepository invoiceRepo;
    private final InvoiceLineItemRepository lineRepo;
    private final PurchaseOrderRepository poRepo;
    private final PurchaseOrderItemRepository poItemRepo;
    private final ObjectStoragePort storagePort;
    private final DocumentTextExtractor textExtractor;
    private final LlmService llmService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.confidence.threshold:95.0}") private BigDecimal confidenceThreshold;
    @Value("${app.tolerance.percent:2.0}") private BigDecimal defaultTolerancePct;
    @Value("${app.tolerance.abs-cap-inr:1000.0}") private BigDecimal defaultAbsCapInr;
    @Value("${app.po.close-remaining-inr-lte:99.0}") private BigDecimal closeRemainingLte;

    @Transactional
    public Map<String, Object> uploadAndProcess(MultipartFile file, String tenantId) throws Exception {
        long t0 = System.currentTimeMillis();
        String name = file == null ? null : file.getOriginalFilename();
        long size = file == null ? -1 : file.getSize();
        log.info("invoice.upload.start filename={} sizeBytes={} tenantId={}", name, size, tenantId);
        if (file == null || file.isEmpty()) throw new BaseApplicationException("File is required");
        if (!FileTypeUtils.isAllowed(file.getOriginalFilename())) {
            log.warn("invoice.upload.rejected reason=unsupported_file_type filename={}", name);
            throw new BaseApplicationException("Unsupported file type");
        }
        String tenant = (tenantId == null || tenantId.isBlank()) ? "default" : tenantId;
        byte[] bytes = file.getBytes();
        String sourceSha = HashUtils.sha256(new ByteArrayInputStream(bytes));

        // No file-hash dedup. Dedup is based on invoice number (business invoice_id) after extraction.

        String stored = storagePort.store(file.getOriginalFilename(), new ByteArrayInputStream(bytes), bytes.length);
        log.info("invoice.upload.stored filename={} sha256={} storageUri={} tookMs={}", name, sourceSha, stored, (System.currentTimeMillis()-t0));
        InvoiceEntity invoice = newInvoice(tenant, sourceSha, stored, file.getOriginalFilename());
        invoiceRepo.save(invoice);

        try {
            processInvoice(invoice, stored, file.getOriginalFilename());
        } catch (Exception e) {
            log.error("invoice.process.error invoiceId={} filename={} msg={}", invoice.getInvoiceId(), name, e.getMessage(), e);
            fail(invoice, "PROCESSING_ERROR: " + e.getMessage());
            invoiceRepo.save(invoice);
        }
        List<InvoiceLineItemEntity> lines = lineRepo.findByInvoiceIdOrderByLineNo(invoice.getInvoiceId());
        log.info("invoice.upload.done invoiceId={} status={} confidence={} poNumber={} totalTookMs={}", invoice.getInvoiceId(), invoice.getStatus(), invoice.getConfidencePct(), invoice.getPoNumber(), (System.currentTimeMillis()-t0));
        return response(sourceSha, null, "Invoice processed", List.of(detail(invoice, lines)));
    }

    @Transactional
    public Map<String, Object> getInvoice(UUID invoiceId) {
        InvoiceEntity inv = invoiceRepo.findById(invoiceId).orElseThrow(() -> new ResourceNotFoundException("Invoice not found"));
        List<InvoiceLineItemEntity> lines = lineRepo.findByInvoiceIdOrderByLineNo(invoiceId);
        return detail(inv, lines);
    }

    @Transactional
    public Map<String, Object> decide(UUID invoiceId, ManualDecisionRequest req) {
        InvoiceEntity inv = invoiceRepo.findById(invoiceId).orElseThrow(() -> new ResourceNotFoundException("Invoice not found"));
        if (inv.getStatus() != InvoiceStatus.MANUAL_LOOKUP) {
            throw new BaseApplicationException("Only MANUAL_LOOKUP invoices can be decided");
        }
        String decision = req.getDecision() == null ? "" : req.getDecision().trim().toUpperCase();
        List<InvoiceLineItemEntity> lines = lineRepo.findByInvoiceIdOrderByLineNo(invoiceId);
        if ("APPROVE".equals(decision)) {
            applyAllocation(lines, true);
            inv.setStatus(InvoiceStatus.APPROVED);
            appendMeta(inv, "manualDecision", Map.of("decision", "APPROVE", "reviewer", req.getReviewer(), "notes", req.getNotes()));
        } else if ("REJECT".equals(decision)) {
            applyAllocation(lines, false);
            inv.setStatus(InvoiceStatus.FAILED);
            inv.setErrorMessage("REJECTED_BY_REVIEWER: " + (req.getNotes() == null ? "" : req.getNotes()));
            appendMeta(inv, "manualDecision", Map.of("decision", "REJECT", "reviewer", req.getReviewer(), "notes", req.getNotes()));
        } else {
            throw new BaseApplicationException("decision must be APPROVE or REJECT");
        }
        invoiceRepo.save(inv);
        return detail(inv, lines);
    }

    private void processInvoice(InvoiceEntity invoice, String stored, String filename) {
        long t0 = System.currentTimeMillis();
        log.info("invoice.process.start invoiceId={} filename={}", invoice.getInvoiceId(), filename);
        String text = textExtractor.extract(stored, filename);
        log.info("invoice.process.text_extracted invoiceId={} chars={} tookMs={}", invoice.getInvoiceId(), text == null ? 0 : text.length(), (System.currentTimeMillis()-t0));
        if (text.contains("[EXTRACTION_ERROR]")) {
            log.error("invoice.process.extraction_error invoiceId={} filename={} preview={}", invoice.getInvoiceId(), filename, safePreview(text));
            fail(invoice, "CORRUPT_OR_UNREADABLE_FILE");
            invoiceRepo.save(invoice);
            return;
        }

        // Guardrail
        long tg = System.currentTimeMillis();
        var guardrailResp = llmService.isPromptInjection(text);
        log.info("invoice.process.guardrail invoiceId={} success={} flagged={} tookMs={}", invoice.getInvoiceId(), guardrailResp.isSuccess(), guardrailResp.getData(), (System.currentTimeMillis()-tg));
        if (guardrailResp.isSuccess() && Boolean.TRUE.equals(guardrailResp.getData())) {
            log.warn("invoice.process.prompt_injection_detected invoiceId={}", invoice.getInvoiceId());
            fail(invoice, "PROMPT_INJECTION_DETECTED");
            invoiceRepo.save(invoice);
            return;
        }
        if (!guardrailResp.isSuccess()) {
            log.warn("invoice.process.guardrail_failed invoiceId={} code={} msg={}", invoice.getInvoiceId(), guardrailResp.getErrorCode(), guardrailResp.getErrorMessage());
            invoice.setMetaJson(mergeJson(invoice.getMetaJson(), Map.of("guardrailWarning", guardrailResp.getErrorCode() + ": " + guardrailResp.getErrorMessage())));
        }

        long tl = System.currentTimeMillis();
        var extractionResp = llmService.extractInvoice(text);
        log.info("invoice.process.llm_extract invoiceId={} success={} tookMs={}", invoice.getInvoiceId(), extractionResp.isSuccess(), (System.currentTimeMillis()-tl));
        if (!extractionResp.isSuccess()) {
            log.error("invoice.process.llm_extract_failed invoiceId={} code={} msg={}", invoice.getInvoiceId(), extractionResp.getErrorCode(), extractionResp.getErrorMessage());
            fail(invoice, "LLM_EXTRACTION_FAILED: " + extractionResp.getErrorCode() + " - " + extractionResp.getErrorMessage());
            appendMeta(invoice, "llmError", Map.of("code", extractionResp.getErrorCode(), "message", extractionResp.getErrorMessage(), "provider", extractionResp.getProvider()));
            invoiceRepo.save(invoice);
            return;
        }

        InvoiceExtractionResult ex = extractionResp.getData();
        if (ex == null) {
            log.error("invoice.process.llm_extract_empty invoiceId={}", invoice.getInvoiceId());
            fail(invoice, "LLM_EXTRACTION_FAILED: EMPTY_RESPONSE");
            invoiceRepo.save(invoice);
            return;
        }
        applyExtraction(invoice, ex);
        invoiceRepo.save(invoice);

        // Save line items
        List<InvoiceLineItemEntity> lines = saveLines(invoice.getInvoiceId(), ex.getLineItems());
        invoice.setMetaJson(mergeJson(invoice.getMetaJson(), Map.of("extractionWarnings", safeList(ex.getWarnings()))));
        log.info("invoice.process.extracted invoiceId={} invoiceNo={} poNumber={} confidence={} lineCount={} totalTookMs={}", invoice.getInvoiceId(), invoice.getInvoiceNumber(), invoice.getPoNumber(), invoice.getConfidencePct(), lines.size(), (System.currentTimeMillis()-t0));

        // Guardrail result from LLM
        if (Boolean.TRUE.equals(ex.getPromptInjectionDetected())) {
            fail(invoice, ex.getPromptInjectionReason() == null ? "PROMPT_INJECTION_DETECTED" : "PROMPT_INJECTION_DETECTED: " + ex.getPromptInjectionReason());
            invoiceRepo.save(invoice);
            return;
        }

        // Dedup by business invoice number (invoice_id): only APPROVED is duplicate. Non-approved previous entries are discarded.
        String fingerprint = fingerprint(ex);
        invoice.setInvoiceFingerprint(fingerprint);
        String businessInvoiceNo = normalize(invoice.getInvoiceNumber());
        if (businessInvoiceNo != null) {
            Optional<InvoiceEntity> approvedDup = invoiceRepo.findFirstByTenantIdAndInvoiceNumberAndStatusOrderByCreatedAtDesc(
                    invoice.getTenantId(), invoice.getInvoiceNumber(), InvoiceStatus.APPROVED);
            if (approvedDup.isPresent() && !approvedDup.get().getInvoiceId().equals(invoice.getInvoiceId())) {
                invoice.setDuplicateOfId(approvedDup.get().getInvoiceId());
                log.warn("invoice.process.duplicate_approved_invoice_number currentInvoiceId={} duplicateOf={} invoiceNumber={}", invoice.getInvoiceId(), approvedDup.get().getInvoiceId(), invoice.getInvoiceNumber());
                fail(invoice, "DUPLICATE_INVOICE_ALREADY_EXISTS");
                invoiceRepo.save(invoice);
                return;
            }
            List<InvoiceEntity> oldOnes = invoiceRepo.findByTenantIdAndInvoiceNumberAndStatusInOrderByCreatedAtDesc(
                    invoice.getTenantId(), invoice.getInvoiceNumber(), List.of(InvoiceStatus.INITIATED, InvoiceStatus.MANUAL_LOOKUP, InvoiceStatus.FAILED));
            for (InvoiceEntity oldInv : oldOnes) {
                if (!oldInv.getInvoiceId().equals(invoice.getInvoiceId())) {
                    log.warn("invoice.process.discard_previous_invoice_number currentInvoiceId={} discardedInvoiceId={} oldStatus={} invoiceNumber={}", invoice.getInvoiceId(), oldInv.getInvoiceId(), oldInv.getStatus(), invoice.getInvoiceNumber());
                    lineRepo.deleteByInvoiceId(oldInv.getInvoiceId());
                    invoiceRepo.delete(oldInv);
                }
            }
        }

        // Basic missing critical fields
        List<String> reasons = new ArrayList<>();
        if (isBlank(invoice.getPoNumber())) reasons.add("MISSING_PO_REFERENCE"); // mandatory
        if (isBlank(invoice.getInvoiceNumber())) reasons.add("MISSING_INVOICE_NUMBER");
        if (invoice.getInvoiceDate() == null) reasons.add("MISSING_INVOICE_DATE");
        if (invoice.getTotalAmount() == null) reasons.add("MISSING_TOTAL_AMOUNT");
        // vendorCode/productCode/documentType are optional when PO reference is present (can be mapped from PO)

        BigDecimal conf = invoice.getConfidencePct() == null ? BigDecimal.ZERO : invoice.getConfidencePct();
        if (conf.compareTo(confidenceThreshold) < 0) {
            reasons.add("LOW_CONFIDENCE (expected>=" + confidenceThreshold + ", got=" + conf + ")");
        }

        // PO matching/validation
        PoValidationResult validation = validateAgainstPo(invoice, lines);
        reasons.addAll(validation.reasons);
        invoice.setWarningsJson(toJson(validation.warnings));

        if (validation.hardFail) {
            fail(invoice, String.join("; ", reasons.isEmpty() ? List.of("VALIDATION_FAILED") : reasons));
            invoiceRepo.save(invoice);
            return;
        }

        if (conf.compareTo(confidenceThreshold) < 0 || !reasons.isEmpty() || validation.manualReview) {
            // reserve allocation for manual review when PO matched
            if (validation.matchedPo != null) {
                reserveAllocation(validation.matchedPo, lines, validation.invoiceAllocAmount);
            }
            invoice.setStatus(InvoiceStatus.MANUAL_LOOKUP);
            if (invoice.getErrorMessage() == null && !reasons.isEmpty()) {
                invoice.setErrorMessage(String.join("; ", reasons));
            }
            appendMeta(invoice, "candidatePos", validation.candidatePos);
            appendMeta(invoice, "reasonCodes", reasons);
            invoiceRepo.save(invoice);
            return;
        }

        // Approve
        if (validation.matchedPo != null) {
            commitAllocation(validation.matchedPo, lines, validation.invoiceAllocAmount);
        }
        invoice.setStatus(InvoiceStatus.APPROVED);
        invoice.setErrorMessage(null);
        appendMeta(invoice, "reasonCodes", validation.warnings.isEmpty() ? List.of("MATCHED") : List.of("APPROVED_WITH_WARNINGS"));
        appendMeta(invoice, "candidatePos", validation.candidatePos);
        invoiceRepo.save(invoice);
    }

    private void applyExtraction(InvoiceEntity invoice, InvoiceExtractionResult ex) {
        if (ex == null) return;
        invoice.setVendorCode(ex.getVendorCode());
        invoice.setVendorGstin(ex.getVendorGstin());
        invoice.setInvoiceNumber(ex.getInvoiceNumber());
        invoice.setInvoiceDate(parseDate(ex.getInvoiceDate()));
        invoice.setPoNumber(ex.getPoNumber());
        invoice.setCurrency(ex.getCurrency());
        invoice.setDocumentType(ex.getDocumentType() == null ? "INVOICE" : ex.getDocumentType());
        invoice.setCorrectionRef(ex.getCorrectionRef());
        invoice.setSubtotalAmount(ex.getSubtotalAmount());
        invoice.setTaxAmount(ex.getTaxAmount());
        invoice.setTotalAmount(ex.getTotalAmount());
        invoice.setConfidencePct(ex.getConfidencePct());
        if (ex.getWarnings() != null && !ex.getWarnings().isEmpty()) {
            invoice.setWarningsJson(toJson(ex.getWarnings()));
        }
    }

    private List<InvoiceLineItemEntity> saveLines(UUID invoiceId, List<LineItemDto> items) {
        List<InvoiceLineItemEntity> out = new ArrayList<>();
        if (items == null) return out;
        int i = 1;
        for (LineItemDto dto : items) {
            InvoiceLineItemEntity e = InvoiceLineItemEntity.builder()
                    .lineItemId(UUID.randomUUID())
                    .invoiceId(invoiceId)
                    .lineNo(dto.getLineNo() == null ? i : dto.getLineNo())
                    .productCode(dto.getProductCode())
                    .description(dto.getDescription())
                    .poNumber(dto.getPoNumber())
                    .qty(dto.getQty())
                    .unitPrice(dto.getUnitPrice())
                    .amount(dto.getAmount())
                    .taxAmount(dto.getTaxAmount())
                    .totalAmount(dto.getTotalAmount())
                    .extraJson(toJson(dto.getExtra() == null ? Map.of() : dto.getExtra()))
                    .build();
            out.add(e);
            i++;
        }
        if (!out.isEmpty()) lineRepo.saveAll(out);
        return out;
    }

    private PoValidationResult validateAgainstPo(InvoiceEntity invoice, List<InvoiceLineItemEntity> lines) {
        PoValidationResult r = new PoValidationResult();
        String tenant = invoice.getTenantId();
        String poNumber = invoice.getPoNumber();
        List<PurchaseOrderEntity> candidates = new ArrayList<>();
        if (isBlank(poNumber)) {
            r.hardFail = true;
            r.reasons.add("MISSING_PO_REFERENCE (invoice must contain PO reference)");
            return r;
        }
        poRepo.findByTenantIdAndPoNumber(tenant, poNumber).ifPresent(candidates::add);

        r.candidatePos = candidates.stream().map(PurchaseOrderEntity::getPoNumber).toList();
        if (candidates.isEmpty()) {
            r.manualReview = true;
            r.reasons.add("PO_NOT_FOUND (poNumber=" + poNumber + " not found in DB)");
            return r;
        }
        if (candidates.size() > 1 && isBlank(poNumber)) {
            r.manualReview = true;
            r.reasons.add("MULTIPLE_PLAUSIBLE_POS");
            return r;
        }

        PurchaseOrderEntity po = candidates.get(0);
        r.matchedPo = po;
        // Enrich optional fields from PO
        if (isBlank(invoice.getVendorCode())) invoice.setVendorCode(po.getVendorCode());
        if (isBlank(invoice.getCurrency())) invoice.setCurrency(po.getCurrency());
        if (invoice.getCurrency() != null && po.getCurrency() != null && !invoice.getCurrency().equalsIgnoreCase(po.getCurrency())) {
            r.manualReview = true;
            r.reasons.add("CURRENCY_MISMATCH (expected=" + po.getCurrency() + " from PO, got=" + invoice.getCurrency() + ")");
        }

        BigDecimal invoiceTotal = invoice.getTotalAmount() == null ? BigDecimal.ZERO : invoice.getTotalAmount();
        r.invoiceAllocAmount = invoiceTotal;
        BigDecimal remainingAmount = po.getTotalAmount().subtract(po.getAllocatedAmount() == null ? BigDecimal.ZERO : po.getAllocatedAmount());
        BigDecimal tolerancePct = po.getTolerancePct() == null ? defaultTolerancePct : po.getTolerancePct();
        BigDecimal absCap = po.getToleranceAbsCap() == null ? defaultAbsCapInr : po.getToleranceAbsCap();
        BigDecimal allowed = min(remainingAmount.abs().multiply(tolerancePct).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP), absCap);
        BigDecimal diff = invoiceTotal.subtract(remainingAmount);

        if (diff.compareTo(allowed) > 0) {
            r.hardFail = true;
            r.reasons.add("AMOUNT_ABOVE_TOLERANCE (expectedRemaining=" + remainingAmount + " allowedDiff=" + allowed + " gotInvoiceTotal=" + invoiceTotal + " diff=" + diff + " currency=" + po.getCurrency() + ")");
            return r;
        }
        if (diff.abs().compareTo(BigDecimal.ZERO) > 0 && diff.compareTo(allowed) <= 0) {
            r.warnings.add("AMOUNT_WITHIN_TOLERANCE");
        }

        // Line-level checks (simple)
        List<PurchaseOrderItemEntity> poItems = poItemRepo.findByPoId(po.getPoId());
        boolean qtyMismatch = false;
        boolean amountMatches = diff.abs().compareTo(new BigDecimal("0.01")) <= 0;
        List<String> qtyMismatchDetails = new ArrayList<>();
        for (InvoiceLineItemEntity line : lines) {
            PurchaseOrderItemEntity matched = matchPoItem(line, poItems);
            if (matched == null) {
                r.manualReview = true;
                r.reasons.add("LINE_NOT_MAPPED_TO_PO (invoiceLine=" + line.getLineNo() + " product=" + line.getProductCode() + " desc=" + line.getDescription() + ")");
                continue;
            }
            line.setPoNumber(po.getPoNumber());
            line.setPoItemId(matched.getPoItemId());
            if (isBlank(line.getProductCode())) line.setProductCode(matched.getProductCode());
            if (isBlank(line.getDescription())) line.setDescription(matched.getDescription());
            BigDecimal lineQty = line.getQty() == null ? BigDecimal.ZERO : line.getQty();
            BigDecimal remQty = matched.getRemainingQty() == null ? BigDecimal.ZERO : matched.getRemainingQty();
            if (lineQty.compareTo(remQty) > 0) {
                qtyMismatch = true;
                r.manualReview = true;
                r.reasons.add("BILLED_QTY_EXCEEDS_REMAINING_QTY (product=" + matched.getProductCode() + " expectedRemainingQty=" + remQty + " gotQty=" + lineQty + " po=" + po.getPoNumber() + ")");
            } else if (lineQty.compareTo(remQty) != 0) {
                qtyMismatch = true;
                String qd = "product=" + matched.getProductCode() + " expectedRemainingQty=" + remQty + " gotQty=" + lineQty;
                qtyMismatchDetails.add(qd);
                r.warnings.add("QTY_DIFFERS_FROM_REMAINING (" + qd + " po=" + po.getPoNumber() + ")");
            }
            // unit price check
            if (matched.getUnitPrice() != null && line.getUnitPrice() != null
                    && matched.getUnitPrice().compareTo(line.getUnitPrice()) != 0) {
                String detail = " (product=" + matched.getProductCode() + " expectedUnitPrice=" + matched.getUnitPrice() + " gotUnitPrice=" + line.getUnitPrice() + " po=" + po.getPoNumber() + ")";
                if (invoiceTotal.compareTo(remainingAmount) <= 0) {
                    r.manualReview = true;
                    r.reasons.add("UNIT_PRICE_MISMATCH_TOTAL_LESS" + detail);
                } else {
                    r.hardFail = true;
                    r.reasons.add("UNIT_PRICE_MISMATCH_ABOVE_TOLERANCE" + detail);
                }
            }
            line.setAllocatedQty(lineQty);
            line.setAllocatedAmount(line.getTotalAmount() == null ? line.getAmount() : line.getTotalAmount());
        }

        if (qtyMismatch && amountMatches) {
            r.hardFail = true;
            String detail = qtyMismatchDetails.isEmpty() ? "" : " " + String.join("; ", qtyMismatchDetails);
            r.reasons.add("QTY_MISMATCH_AMOUNT_MATCHES (invoiceTotal=" + invoiceTotal + " poRemainingAmount=" + remainingAmount + " po=" + po.getPoNumber() + detail + ")");
        } else if (!qtyMismatch && diff.compareTo(allowed) > 0) {
            r.hardFail = true;
            r.reasons.add("AMOUNT_ABOVE_TOLERANCE");
        } else if (qtyMismatch && diff.compareTo(BigDecimal.ZERO) < 0) {
            // partial invoice: both less and unit price matched checked above
            r.warnings.add("PARTIAL_INVOICE");
        } else if (qtyMismatch && diff.compareTo(allowed) > 0) {
            r.hardFail = true;
            r.reasons.add("QTY_AND_AMOUNT_EXCEED_PO");
        }

        // corrected invoice basic handling
        if ("CORRECTED_INVOICE".equalsIgnoreCase(invoice.getDocumentType())) {
            // simple: if replacing failed invoice and PO still open, allow; if earlier approved exists, treat duplicate
            if (invoice.getReplacesInvoiceId() != null) {
                invoiceRepo.findById(invoice.getReplacesInvoiceId()).ifPresent(old -> {
                    if (old.getStatus() == InvoiceStatus.APPROVED) {
                        r.hardFail = true;
                        r.reasons.add("DUPLICATE_CORRECTED_INVOICE_ALREADY_APPROVED");
                    }
                });
            }
        }

        // remove duplicate reason strings
        r.reasons = new ArrayList<>(new LinkedHashSet<>(r.reasons));
        r.warnings = new ArrayList<>(new LinkedHashSet<>(r.warnings));
        lineRepo.saveAll(lines);
        return r;
    }

    private PurchaseOrderItemEntity matchPoItem(InvoiceLineItemEntity line, List<PurchaseOrderItemEntity> poItems) {
        if (line.getProductCode() != null) {
            for (PurchaseOrderItemEntity p : poItems) {
                if (p.getProductCode() != null && p.getProductCode().equalsIgnoreCase(line.getProductCode())) return p;
            }
        }
        // fuzzy by description contains
        if (line.getDescription() != null) {
            String d = line.getDescription().toLowerCase();
            for (PurchaseOrderItemEntity p : poItems) {
                if (p.getDescription() != null) {
                    String pd = p.getDescription().toLowerCase();
                    if (pd.contains(d) || d.contains(pd)) return p;
                }
            }
        }
        return poItems.size() == 1 ? poItems.get(0) : null;
    }

    private void reserveAllocation(PurchaseOrderEntity po, List<InvoiceLineItemEntity> lines, BigDecimal amount) {
        applyPoDelta(po, lines, amount, true, false);
    }

    private void commitAllocation(PurchaseOrderEntity po, List<InvoiceLineItemEntity> lines, BigDecimal amount) {
        applyPoDelta(po, lines, amount, true, true);
    }

    private void applyAllocation(List<InvoiceLineItemEntity> lines, boolean commit) {
        // For manual decision after reserve: commit means keep reserved; reject means release.
        // We need PO numbers from lines.
        Map<String, List<InvoiceLineItemEntity>> byPo = new HashMap<>();
        for (InvoiceLineItemEntity l : lines) {
            if (!isBlank(l.getPoNumber())) byPo.computeIfAbsent(l.getPoNumber(), k -> new ArrayList<>()).add(l);
        }
        for (var entry : byPo.entrySet()) {
            PurchaseOrderEntity po = poRepo.findByTenantIdAndPoNumber("default", entry.getKey()).orElse(null);
            if (po == null) continue;
            BigDecimal amount = entry.getValue().stream()
                    .map(l -> l.getAllocatedAmount() == null ? BigDecimal.ZERO : l.getAllocatedAmount())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (commit) {
                // already reserved: no qty/amount delta change, just ensure status
                updatePoStatus(po);
                poRepo.save(po);
            } else {
                // release
                po.setAllocatedAmount(safe(po.getAllocatedAmount()).subtract(amount).max(BigDecimal.ZERO));
                for (InvoiceLineItemEntity line : entry.getValue()) {
                    if (line.getPoItemId() == null) continue;
                    PurchaseOrderItemEntity item = poItemRepo.findById(line.getPoItemId()).orElse(null);
                    if (item == null) continue;
                    item.setRemainingQty(safe(item.getRemainingQty()).add(safe(line.getAllocatedQty())));
                    poItemRepo.save(item);
                }
                updatePoStatus(po);
                poRepo.save(po);
            }
        }
    }

    private void applyPoDelta(PurchaseOrderEntity po, List<InvoiceLineItemEntity> lines, BigDecimal amount, boolean reserveOrCommit, boolean commitOnly) {
        PurchaseOrderEntity locked = poRepo.findForUpdate(po.getTenantId(), po.getPoNumber()).orElseThrow();
        locked.setAllocatedAmount(safe(locked.getAllocatedAmount()).add(amount == null ? BigDecimal.ZERO : amount));
        for (InvoiceLineItemEntity line : lines) {
            if (line.getPoItemId() == null) continue;
            PurchaseOrderItemEntity item = poItemRepo.findById(line.getPoItemId()).orElse(null);
            if (item == null) continue;
            BigDecimal qty = line.getAllocatedQty() == null ? BigDecimal.ZERO : line.getAllocatedQty();
            item.setRemainingQty(safe(item.getRemainingQty()).subtract(qty));
            poItemRepo.save(item);
        }
        updatePoStatus(locked);
        poRepo.save(locked);
    }

    private void updatePoStatus(PurchaseOrderEntity po) {
        BigDecimal remaining = safe(po.getTotalAmount()).subtract(safe(po.getAllocatedAmount()));
        if (remaining.compareTo(closeRemainingLte) <= 0) {
            po.setStatus(PoStatus.CLOSED);
        } else if (safe(po.getAllocatedAmount()).compareTo(BigDecimal.ZERO) > 0) {
            po.setStatus(PoStatus.PARTIALLY_BILLED);
        } else {
            po.setStatus(PoStatus.OPEN);
        }
    }

    private InvoiceEntity newInvoice(String tenant, String sourceSha, String stored, String filename) {
        return InvoiceEntity.builder()
                .invoiceId(UUID.randomUUID())
                .tenantId(tenant)
                .sourceFileSha256(sourceSha)
                .sourceStorageUri(stored)
                .storageUri(stored)
                .fileSha256(sourceSha)
                .documentType("INVOICE")
                .status(InvoiceStatus.INITIATED)
                .warningsJson("[]")
                .metaJson(toJson(Map.of("filename", filename == null ? "" : filename)))
                .build();
    }

    private void fail(InvoiceEntity inv, String msg) {
        inv.setStatus(InvoiceStatus.FAILED);
        inv.setErrorMessage(msg);
    }

    private String fingerprint(InvoiceExtractionResult ex) {
        if (ex.getVendorCode() == null || ex.getInvoiceNumber() == null || ex.getTotalAmount() == null) return null;
        String date = ex.getInvoiceDate() == null ? "" : ex.getInvoiceDate();
        String raw = norm(ex.getVendorCode()) + "|" + norm(ex.getInvoiceNumber()) + "|" + norm(ex.getCurrency()) + "|" + ex.getTotalAmount().stripTrailingZeros().toPlainString() + "|" + date;
        try {
            return HashUtils.sha256(new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return raw;
        }
    }

    private String norm(String s) { return s == null ? "" : s.trim().toUpperCase().replaceAll("\\s+", ""); }
    private boolean isBlank(String s) { return s == null || s.isBlank(); }
    private BigDecimal safe(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
    private BigDecimal min(BigDecimal a, BigDecimal b) { return a.compareTo(b) <= 0 ? a : b; }
    private <T> List<T> safeList(List<T> l) { return l == null ? List.of() : l; }

    private LocalDate parseDate(String s) {
        try { return s == null || s.isBlank() ? null : LocalDate.parse(s); } catch (Exception e) { return null; }
    }

    private String toJson(Object o) {
        try { return objectMapper.writeValueAsString(o); } catch (JsonProcessingException e) { return "{}"; }
    }

    private String mergeJson(String existing, Map<String, Object> add) {
        try {
            Map<String, Object> map = new LinkedHashMap<>();
            if (existing != null && !existing.isBlank()) {
                map.putAll(objectMapper.readValue(existing, Map.class));
            }
            map.putAll(add);
            return objectMapper.writeValueAsString(map);
        } catch (Exception e) { return existing == null ? "{}" : existing; }
    }

    private void appendMeta(InvoiceEntity inv, String key, Object value) {
        inv.setMetaJson(mergeJson(inv.getMetaJson(), Map.of(key, value)));
    }

    private Map<String, Object> summary(InvoiceEntity inv) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("invoiceId", inv.getInvoiceId());
        m.put("status", inv.getStatus());
        m.put("confidencePct", inv.getConfidencePct());
        m.put("errorMessage", inv.getErrorMessage());
        m.put("duplicateOfId", inv.getDuplicateOfId());
        return m;
    }

    private Map<String, Object> detail(InvoiceEntity inv, List<InvoiceLineItemEntity> lines) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("invoiceId", inv.getInvoiceId());
        m.put("status", inv.getStatus());
        m.put("documentType", inv.getDocumentType());
        m.put("replacesInvoiceId", inv.getReplacesInvoiceId());
        m.put("confidencePct", inv.getConfidencePct());
        m.put("vendorCode", inv.getVendorCode());
        m.put("vendorGstin", inv.getVendorGstin());
        m.put("invoiceNumber", inv.getInvoiceNumber());
        m.put("invoiceDate", inv.getInvoiceDate());
        m.put("poNumber", inv.getPoNumber());
        m.put("currency", inv.getCurrency());
        m.put("subtotalAmount", inv.getSubtotalAmount());
        m.put("taxAmount", inv.getTaxAmount());
        m.put("totalAmount", inv.getTotalAmount());
        m.put("errorMessage", inv.getErrorMessage());
        m.put("warnings", readJson(inv.getWarningsJson()));
        m.put("meta", readJson(inv.getMetaJson()));
        List<Map<String, Object>> lineMaps = new ArrayList<>();
        for (InvoiceLineItemEntity l : lines) {
            Map<String, Object> lm = new LinkedHashMap<>();
            lm.put("lineNo", l.getLineNo());
            lm.put("productCode", l.getProductCode());
            lm.put("description", l.getDescription());
            lm.put("poNumber", l.getPoNumber());
            lm.put("qty", l.getQty());
            lm.put("unitPrice", l.getUnitPrice());
            lm.put("amount", l.getAmount());
            lm.put("taxAmount", l.getTaxAmount());
            lm.put("totalAmount", l.getTotalAmount());
            lm.put("allocatedQty", l.getAllocatedQty());
            lm.put("allocatedAmount", l.getAllocatedAmount());
            lineMaps.add(lm);
        }
        m.put("lineItems", lineMaps);
        return m;
    }

    private Object readJson(String json) {
        try { return objectMapper.readValue(json == null ? "{}" : json, Object.class); } catch (Exception e) { return json; }
    }

    private String safePreview(String text) {
        if (text == null) return null;
        String s = text.replaceAll("\\s+", " ").trim();
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    private String normalize(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private Map<String, Object> response(String sourceFileId, UUID duplicateOfId, String message, List<Map<String, Object>> invoices) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sourceFileId", sourceFileId);
        m.put("duplicateOfId", duplicateOfId);
        m.put("message", message);
        m.put("invoices", invoices);
        return m;
    }

    static class PoValidationResult {
        PurchaseOrderEntity matchedPo;
        List<String> candidatePos = new ArrayList<>();
        List<String> reasons = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        boolean manualReview;
        boolean hardFail;
        BigDecimal invoiceAllocAmount = BigDecimal.ZERO;
    }
}
