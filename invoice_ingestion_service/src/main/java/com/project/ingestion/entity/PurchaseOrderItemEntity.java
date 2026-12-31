package com.project.ingestion.entity;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "purchase_order_items")
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class PurchaseOrderItemEntity {
    @Id
    private UUID poItemId;
    @Column(nullable = false)
    private UUID poId;
    @Column(nullable = false)
    private String productCode;
    private String description;
    @Column(nullable = false)
    private BigDecimal qty;
    @Column(nullable = false)
    private BigDecimal remainingQty;
    private BigDecimal unitPrice;
    @Column(nullable = false)
    private BigDecimal amount;
    @Column(nullable = false)
    private BigDecimal taxAmount;
    @Column(nullable = false)
    private BigDecimal totalAmount;

    @PrePersist
    void prePersist() {
        if (poItemId == null) poItemId = UUID.randomUUID();
        if (remainingQty == null) remainingQty = qty;
        if (taxAmount == null) taxAmount = BigDecimal.ZERO;
    }
}
