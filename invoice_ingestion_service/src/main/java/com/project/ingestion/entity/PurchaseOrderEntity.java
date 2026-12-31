package com.project.ingestion.entity;

import com.project.ingestion.enums.PoStatus;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "purchase_orders")
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class PurchaseOrderEntity {
    @Id
    private UUID poId;
    @Column(nullable = false)
    private String tenantId;
    @Column(nullable = false)
    private String poNumber;
    @Column(nullable = false)
    private String vendorCode;
    private String currency;
    @Column(nullable = false)
    private BigDecimal totalAmount;
    @Column(nullable = false)
    private BigDecimal allocatedAmount;
    @Column(nullable = false)
    private BigDecimal tolerancePct;
    @Column(nullable = false)
    private BigDecimal toleranceAbsCap;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PoStatus status;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String metaJson;

    @PrePersist
    void prePersist() {
        if (poId == null) poId = UUID.randomUUID();
        if (tenantId == null) tenantId = "default";
        if (allocatedAmount == null) allocatedAmount = BigDecimal.ZERO;
        if (tolerancePct == null) tolerancePct = new BigDecimal("2.00");
        if (toleranceAbsCap == null) toleranceAbsCap = new BigDecimal("1000.00");
        if (status == null) status = PoStatus.OPEN;
        if (metaJson == null) metaJson = "{}";
    }
}
