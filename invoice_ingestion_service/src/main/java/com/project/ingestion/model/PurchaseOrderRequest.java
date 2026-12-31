package com.project.ingestion.model;

import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

@Data
public class PurchaseOrderRequest {
    private String tenantId;
    private String poNumber;
    private String vendorCode;
    private String currency;
    private BigDecimal totalAmount;
    private BigDecimal tolerancePct;
    private BigDecimal toleranceAbsCap;
    private String status;
    private List<Item> items;

    @Data
    public static class Item {
        private String productCode;
        private String description;
        private BigDecimal qty;
        private BigDecimal remainingQty;
        private BigDecimal unitPrice;
        private BigDecimal amount;
        private BigDecimal taxAmount;
        private BigDecimal totalAmount;
    }
}
