package com.project.ingestion.entity;

import com.project.ingestion.enums.InvoiceStatus;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "invoices")
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class InvoiceEntity {
    @Id
    private UUID invoiceId;
    @Column(nullable = false)
    private String tenantId;
    @Column(nullable = false)
    private String sourceFileSha256;
    @Column(nullable = false)
    private String sourceStorageUri;
    @Column(nullable = false)
    private String storageUri;
    @Column(nullable = false)
    private String fileSha256;
    private String invoiceFingerprint;
    private String vendorCode;
    private String vendorGstin;
    private String invoiceNumber;
    private LocalDate invoiceDate;
    private String poNumber;
    private String documentType;
    private UUID replacesInvoiceId;
    private String correctionRef;
    private String currency;
    private BigDecimal subtotalAmount;
    private BigDecimal taxAmount;
    private BigDecimal totalAmount;
    private BigDecimal confidencePct;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private InvoiceStatus status;
    @Column(columnDefinition = "text")
    private String errorMessage;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String warningsJson;
    private UUID duplicateOfId;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String metaJson;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    @PrePersist
    void prePersist() {
        if (invoiceId == null) invoiceId = UUID.randomUUID();
        if (tenantId == null) tenantId = "default";
        if (documentType == null) documentType = "INVOICE";
        if (warningsJson == null) warningsJson = "[]";
        if (metaJson == null) metaJson = "{}";
        createdAt = OffsetDateTime.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void preUpdate() { updatedAt = OffsetDateTime.now(); }
}
