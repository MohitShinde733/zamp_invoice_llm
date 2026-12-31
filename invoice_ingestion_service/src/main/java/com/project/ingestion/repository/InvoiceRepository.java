package com.project.ingestion.repository;

import com.project.ingestion.entity.InvoiceEntity;
import com.project.ingestion.enums.InvoiceStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InvoiceRepository extends JpaRepository<InvoiceEntity, UUID> {
    Optional<InvoiceEntity> findFirstByTenantIdAndSourceFileSha256AndStatusInOrderByCreatedAtDesc(
            String tenantId, String sourceFileSha256, List<InvoiceStatus> statuses);

    List<InvoiceEntity> findByTenantIdAndSourceFileSha256AndStatusInOrderByCreatedAtDesc(
            String tenantId, String sourceFileSha256, List<InvoiceStatus> statuses);

    Optional<InvoiceEntity> findFirstByTenantIdAndInvoiceFingerprintAndStatusIn(
            String tenantId, String fingerprint, List<InvoiceStatus> statuses);

    List<InvoiceEntity> findByTenantIdAndInvoiceFingerprintAndStatusInOrderByCreatedAtDesc(
            String tenantId, String fingerprint, List<InvoiceStatus> statuses);

    Optional<InvoiceEntity> findFirstByTenantIdAndInvoiceNumberAndStatusOrderByCreatedAtDesc(
            String tenantId, String invoiceNumber, InvoiceStatus status);

    List<InvoiceEntity> findByTenantIdAndInvoiceNumberAndStatusInOrderByCreatedAtDesc(
            String tenantId, String invoiceNumber, List<InvoiceStatus> statuses);

    @Query("SELECT i FROM InvoiceEntity i WHERE (:status IS NULL OR i.status = :status) " +
            "AND (:vendorCode IS NULL OR i.vendorCode = :vendorCode) " +
            "AND (:minConfidence IS NULL OR i.confidencePct >= :minConfidence) " +
            "AND (cast(:fromDate as timestamp) IS NULL OR i.createdAt >= :fromDate) " +
            "AND (cast(:toDate as timestamp) IS NULL OR i.createdAt <= :toDate)")
    Page<InvoiceEntity> search(@Param("status") InvoiceStatus status,
                               @Param("vendorCode") String vendorCode,
                               @Param("minConfidence") BigDecimal minConfidence,
                               @Param("fromDate") OffsetDateTime fromDate,
                               @Param("toDate") OffsetDateTime toDate,
                               Pageable pageable);
}
