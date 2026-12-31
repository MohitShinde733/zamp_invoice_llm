package com.project.ingestion.controller;

import com.project.ingestion.entity.PurchaseOrderEntity;
import com.project.ingestion.entity.PurchaseOrderItemEntity;
import com.project.ingestion.enums.PoStatus;
import com.project.ingestion.repository.PurchaseOrderItemRepository;
import com.project.ingestion.repository.PurchaseOrderRepository;
import com.project.ingestion.service.PurchaseOrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.*;

@RestController
@RequestMapping("/api/v1/purchase-orders")
@RequiredArgsConstructor
@Tag(name = "Purchase Orders")
public class PurchaseOrderController {
    private final PurchaseOrderService purchaseOrderService;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderItemRepository purchaseOrderItemRepository;

    @PostMapping
    @Operation(summary = "Create PO from structured JSON")
    public Map<String, Object> create(@RequestBody Map<String, Object> request) {
        return purchaseOrderService.createFromJsonMap(request);
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload PO PDF and extract/save via LLM")
    public Map<String, Object> upload(@RequestPart("file") MultipartFile file,
                                      @RequestParam(required = false) String tenantId) throws Exception {
        return purchaseOrderService.createFromPdf(file, tenantId);
    }

    @PostMapping("/reset-and-seed")
    @Operation(summary = "Truncate all data and seed 100 purchase orders with line items")
    public Map<String, Object> resetAndSeed() {
        return purchaseOrderService.resetAndSeedPurchaseOrders();
    }

    @GetMapping
    @Operation(summary = "List purchase orders (paginated, filterable) with line items")
    public Page<Map<String, Object>> list(@RequestParam(required = false) String tenantId,
                                          @RequestParam(required = false) String vendorCode,
                                          @RequestParam(required = false) String poNumber,
                                          @RequestParam(required = false) PoStatus status,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        Page<PurchaseOrderEntity> poPage = purchaseOrderRepository.search(tenantId, vendorCode, poNumber, status,
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "poNumber")));
        return poPage.map(po -> {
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
            m.put("metaJson", po.getMetaJson());
            List<Map<String, Object>> items = new ArrayList<>();
            for (PurchaseOrderItemEntity i : purchaseOrderItemRepository.findByPoId(po.getPoId())) {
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
                items.add(im);
            }
            m.put("items", items);
            return m;
        });
    }
}
