package com.project.ingestion.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "invoice_line_items")
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class InvoiceLineItemEntity {
    @Id
    private UUID lineItemId;
    @Column(nullable = false)
    private UUID invoiceId;
    @Column(nullable = false)
    private Integer lineNo;
    private String productCode;
    @Column(columnDefinition = "text")
    private String description;
    private String poNumber;
    private UUID poItemId;
    private BigDecimal qty;
    private BigDecimal allocatedQty;
    private BigDecimal unitPrice;
    private BigDecimal amount;
    private BigDecimal allocatedAmount;
    private BigDecimal taxAmount;
    private BigDecimal totalAmount;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String extraJson;

    @PrePersist
    void prePersist() {
        if (lineItemId == null) lineItemId = UUID.randomUUID();
        if (extraJson == null) extraJson = "{}";
    }
}
