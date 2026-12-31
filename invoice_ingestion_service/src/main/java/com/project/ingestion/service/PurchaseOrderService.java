package com.project.ingestion.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.common.dto.PoExtractionResult;
import com.project.common.storage.ObjectStoragePort;
import com.project.ingestion.entity.PurchaseOrderEntity;
import com.project.ingestion.entity.PurchaseOrderItemEntity;
import com.project.ingestion.enums.PoStatus;
import com.project.ingestion.exceptions.exceptions.BaseApplicationException;
import com.project.ingestion.model.PurchaseOrderRequest;
import com.project.ingestion.repository.InvoiceLineItemRepository;
import com.project.ingestion.repository.InvoiceRepository;
import com.project.ingestion.repository.PurchaseOrderItemRepository;
import com.project.ingestion.repository.PurchaseOrderRepository;
import com.project.ingestion.utils.DocumentTextExtractor;
import com.project.llm.service.LlmService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

@Service
@RequiredArgsConstructor
public class PurchaseOrderService {
    private final PurchaseOrderRepository poRepo;
    private final PurchaseOrderItemRepository itemRepo;
    private final InvoiceLineItemRepository invoiceLineItemRepo;
    private final InvoiceRepository invoiceRepo;
    private final ObjectStoragePort storagePort;
    private final DocumentTextExtractor textExtractor;
    private final LlmService llmService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Transactional
    public Map<String, Object> createFromJsonMap(Map<String, Object> body) {
        PurchaseOrderRequest req = new PurchaseOrderRequest();
        req.setTenantId((String) body.getOrDefault("tenantId", "default"));
        req.setPoNumber(str(body.get("poNumber"), body.get("po_number")));
        // vendor can be string or object
        Object vendor = body.get("vendor");
        if (vendor instanceof Map<?,?> vm) {
            req.setVendorCode(str(vm.get("id"), vm.get("vendorCode"), body.get("vendorCode"), body.get("vendor_code")));
            if (req.getCurrency() == null) req.setCurrency(str(body.get("currency")));
        } else {
            req.setVendorCode(str(body.get("vendorCode"), body.get("vendor_code"), vendor));
        }
        req.setCurrency(str(body.get("currency")));
        req.setTotalAmount(num(body.get("totalAmount"), body.get("total_amount")));
        req.setTolerancePct(num(body.get("tolerancePct"), body.get("tolerance_pct")));
        req.setToleranceAbsCap(num(body.get("toleranceAbsCap"), body.get("tolerance_abs_cap")));
        req.setStatus(str(body.get("status")));
        List<PurchaseOrderRequest.Item> items = new ArrayList<>();
        Object itemsObj = body.get("items") != null ? body.get("items") : body.get("line_items");
        if (itemsObj instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?,?> m)) continue;
                PurchaseOrderRequest.Item item = new PurchaseOrderRequest.Item();
                item.setProductCode(str(m.get("productCode"), m.get("product_code"), m.get("sku")));
                item.setDescription(str(m.get("description"), m.get("name")));
                item.setQty(num(m.get("qty"), m.get("quantity"), m.get("quantity_ordered")));
                item.setRemainingQty(num(m.get("remainingQty"), m.get("remaining_qty"), m.get("quantity_received"), m.get("qty"), m.get("quantity_ordered")));
                item.setUnitPrice(num(m.get("unitPrice"), m.get("unit_price")));
                item.setAmount(num(m.get("amount"), m.get("line_amount")));
                item.setTaxAmount(num(m.get("taxAmount"), m.get("tax_amount")));
                item.setTotalAmount(num(m.get("totalAmount"), m.get("total_amount")));
                if (item.getTotalAmount() == null && item.getAmount() != null) {
                    item.setTotalAmount(item.getAmount().add(item.getTaxAmount() == null ? java.math.BigDecimal.ZERO : item.getTaxAmount()));
                }
                // if remaining not explicitly provided, default to qty
                if (m.get("remainingQty") == null && m.get("remaining_qty") == null) {
                    item.setRemainingQty(item.getQty());
                }
                items.add(item);
            }
        }
        req.setItems(items);
        // store extra vendor meta
        Map<String,Object> res = createFromJson(req);
        return res;
    }

    private String str(Object... vals) {
        for (Object v : vals) { if (v != null && !String.valueOf(v).isBlank()) return String.valueOf(v); }
        return null;
    }
    private java.math.BigDecimal num(Object... vals) {
        for (Object v : vals) {
            if (v == null) continue;
            try { return new java.math.BigDecimal(String.valueOf(v)); } catch (Exception ignored) {}
        }
        return null;
    }

    @Transactional
    public Map<String, Object> createFromJson(PurchaseOrderRequest req) {
        validate(req.getPoNumber(), req.getVendorCode(), req.getTotalAmount());
        PurchaseOrderEntity po = PurchaseOrderEntity.builder()
                .poId(UUID.randomUUID())
                .tenantId(req.getTenantId() == null ? "default" : req.getTenantId())
                .poNumber(req.getPoNumber())
                .vendorCode(req.getVendorCode())
                .currency(req.getCurrency())
                .totalAmount(req.getTotalAmount())
                .allocatedAmount(BigDecimal.ZERO)
                .tolerancePct(req.getTolerancePct() == null ? new BigDecimal("2.00") : req.getTolerancePct())
                .toleranceAbsCap(req.getToleranceAbsCap() == null ? new BigDecimal("1000.00") : req.getToleranceAbsCap())
                .status(req.getStatus() == null ? PoStatus.OPEN : PoStatus.valueOf(req.getStatus()))
                .metaJson("{}")
                .build();
        poRepo.save(po);
        List<PurchaseOrderItemEntity> items = new ArrayList<>();
        if (req.getItems() != null) {
            for (PurchaseOrderRequest.Item i : req.getItems()) {
                items.add(PurchaseOrderItemEntity.builder()
                        .poItemId(UUID.randomUUID())
                        .poId(po.getPoId())
                        .productCode(i.getProductCode())
                        .description(i.getDescription())
                        .qty(i.getQty())
                        .remainingQty(i.getRemainingQty() == null ? i.getQty() : i.getRemainingQty())
                        .unitPrice(i.getUnitPrice())
                        .amount(i.getAmount())
                        .taxAmount(i.getTaxAmount() == null ? BigDecimal.ZERO : i.getTaxAmount())
                        .totalAmount(i.getTotalAmount())
                        .build());
            }
            itemRepo.saveAll(items);
        }
        return toResponse(po, items, null);
    }

    @Transactional
    public Map<String, Object> createFromPdf(MultipartFile file, String tenantId) throws Exception {
        String stored = storagePort.store(file.getOriginalFilename(), file.getInputStream(), file.getSize());
        String text = textExtractor.extract(stored, file.getOriginalFilename());
        var poResp = llmService.extractPo(text);
        if (!poResp.isSuccess()) {
            throw new BaseApplicationException("LLM_PO_EXTRACTION_FAILED: " + poResp.getErrorCode() + " - " + poResp.getErrorMessage());
        }
        PoExtractionResult extracted = poResp.getData();
        if (extracted == null || extracted.getPoNumber() == null || extracted.getVendorCode() == null || extracted.getTotalAmount() == null) {
            throw new BaseApplicationException("Extracted PO is missing required fields (poNumber/vendorCode/totalAmount)");
        }
        PurchaseOrderRequest req = new PurchaseOrderRequest();
        req.setTenantId(tenantId);
        req.setPoNumber(extracted.getPoNumber());
        req.setVendorCode(extracted.getVendorCode());
        req.setCurrency(extracted.getCurrency());
        req.setTotalAmount(extracted.getTotalAmount());
        req.setTolerancePct(extracted.getTolerancePct());
        req.setToleranceAbsCap(extracted.getToleranceAbsCap());
        req.setStatus(extracted.getStatus() == null ? "OPEN" : extracted.getStatus());
        List<PurchaseOrderRequest.Item> items = new ArrayList<>();
        if (extracted.getItems() != null) {
            for (var it : extracted.getItems()) {
                PurchaseOrderRequest.Item item = new PurchaseOrderRequest.Item();
                item.setProductCode(it.getProductCode());
                item.setDescription(it.getDescription());
                item.setQty(it.getQty());
                item.setRemainingQty(it.getRemainingQty());
                item.setUnitPrice(it.getUnitPrice());
                item.setAmount(it.getAmount());
                item.setTaxAmount(it.getTaxAmount());
                item.setTotalAmount(it.getTotalAmount());
                items.add(item);
            }
        }
        req.setItems(items);
        Map<String, Object> res = createFromJson(req);
        res.put("extractionWarnings", extracted.getWarnings());
        res.put("sourceStorageUri", stored);
        return res;
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (PurchaseOrderEntity po : poRepo.findAll()) {
            out.add(toResponse(po, itemRepo.findByPoId(po.getPoId()), null));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> resetAndSeedPurchaseOrders() {
        // delete all data (clear self-refs first, then tables in FK-safe order)
        jdbcTemplate.update("UPDATE invoices SET duplicate_of_id = NULL, replaces_invoice_id = NULL");
        invoiceLineItemRepo.deleteAllInBatch();
        invoiceRepo.deleteAllInBatch();
        itemRepo.deleteAllInBatch();
        poRepo.deleteAllInBatch();

        String[] vendors = {"VEND-001","VEND-002","VEND-003","VEND-004","VEND-005","VEND-006","VEND-007","VEND-008","VEND-009","VEND-010"};
        String[] products = {"ITEM-001","ITEM-002","ITEM-003","ITEM-004","ITEM-005","ITEM-006","ITEM-007","ITEM-008","ITEM-009","ITEM-010","ITEM-011","ITEM-012"};
        String[] descriptions = {
                "Office chairs", "Laptop stand", "USB-C cable", "Monitor 24-inch", "Keyboard mechanical",
                "Wireless mouse", "Printer paper A4", "Desk lamp", "Ethernet switch", "Webcam HD",
                "Headset", "SSD 1TB"
        };
        BigDecimal[] taxRates = {
                new BigDecimal("0.05"), new BigDecimal("0.12"), new BigDecimal("0.18")
        };

        int totalItems = 0;
        List<PurchaseOrderEntity> pos = new ArrayList<>();
        List<PurchaseOrderItemEntity> allItems = new ArrayList<>();

        for (int i = 1; i <= 100; i++) {
            String poNumber = String.format("PO-%04d", 1000 + i);
            String vendorCode = vendors[(i - 1) % vendors.length];
            int lineCount = 2 + (i % 4); // 2..5
            UUID poId = UUID.randomUUID();

            BigDecimal poTotal = BigDecimal.ZERO;
            for (int j = 1; j <= lineCount; j++) {
                int productIdx = ((i - 1) + (j - 1)) % products.length;
                BigDecimal qty = BigDecimal.valueOf(1 + ((i + j) % 20));
                BigDecimal unitPrice = new BigDecimal(100 + ((i * 37 + j * 13) % 9900)).setScale(2, RoundingMode.HALF_UP);
                BigDecimal amount = unitPrice.multiply(qty).setScale(2, RoundingMode.HALF_UP);
                BigDecimal taxRate = taxRates[(i + j) % taxRates.length];
                BigDecimal taxAmount = amount.multiply(taxRate).setScale(2, RoundingMode.HALF_UP);
                BigDecimal lineTotal = amount.add(taxAmount).setScale(2, RoundingMode.HALF_UP);
                poTotal = poTotal.add(lineTotal);

                allItems.add(PurchaseOrderItemEntity.builder()
                        .poItemId(UUID.randomUUID())
                        .poId(poId)
                        .productCode(products[productIdx])
                        .description(descriptions[productIdx])
                        .qty(qty)
                        .remainingQty(qty)
                        .unitPrice(unitPrice)
                        .amount(amount)
                        .taxAmount(taxAmount)
                        .totalAmount(lineTotal)
                        .build());
                totalItems++;
            }

            pos.add(PurchaseOrderEntity.builder()
                    .poId(poId)
                    .tenantId("default")
                    .poNumber(poNumber)
                    .vendorCode(vendorCode)
                    .currency("INR")
                    .totalAmount(poTotal.setScale(2, RoundingMode.HALF_UP))
                    .allocatedAmount(BigDecimal.ZERO)
                    .tolerancePct(new BigDecimal("2.00"))
                    .toleranceAbsCap(new BigDecimal("1000.00"))
                    .status(PoStatus.OPEN)
                    .metaJson("{}")
                    .build());
        }

        poRepo.saveAll(pos);
        itemRepo.saveAll(allItems);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("message", "Database reset and purchase orders seeded");
        res.put("purchaseOrdersCreated", pos.size());
        res.put("lineItemsCreated", totalItems);
        return res;
    }

    private void validate(String poNumber, String vendorCode, BigDecimal totalAmount) {
        if (poNumber == null || poNumber.isBlank()) throw new BaseApplicationException("poNumber is required");
        if (vendorCode == null || vendorCode.isBlank()) throw new BaseApplicationException("vendorCode is required");
        if (totalAmount == null) throw new BaseApplicationException("totalAmount is required");
    }

    private Map<String, Object> toResponse(PurchaseOrderEntity po, List<PurchaseOrderItemEntity> items, List<String> warnings) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("poId", po.getPoId());
        m.put("tenantId", po.getTenantId());
        m.put("poNumber", po.getPoNumber());
        m.put("vendorCode", po.getVendorCode());
        m.put("currency", po.getCurrency());
        m.put("totalAmount", po.getTotalAmount());
        m.put("allocatedAmount", po.getAllocatedAmount());
        m.put("tolerancePct", po.getTolerancePct());
        m.put("toleranceAbsCap", po.getToleranceAbsCap());
        m.put("status", po.getStatus());
        List<Map<String, Object>> itemMaps = new ArrayList<>();
        for (PurchaseOrderItemEntity i : items) {
            Map<String, Object> im = new LinkedHashMap<>();
            im.put("poItemId", i.getPoItemId());
            im.put("productCode", i.getProductCode());
            im.put("description", i.getDescription());
            im.put("qty", i.getQty());
            im.put("remainingQty", i.getRemainingQty());
            im.put("unitPrice", i.getUnitPrice());
            im.put("amount", i.getAmount());
            im.put("taxAmount", i.getTaxAmount());
            im.put("totalAmount", i.getTotalAmount());
            itemMaps.add(im);
        }
        m.put("items", itemMaps);
        if (warnings != null) m.put("warnings", warnings);
        return m;
    }
}
