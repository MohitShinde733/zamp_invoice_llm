package com.project.ingestion.repository;

import com.project.ingestion.entity.PurchaseOrderEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrderEntity, UUID> {
    Optional<PurchaseOrderEntity> findByTenantIdAndPoNumber(String tenantId, String poNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PurchaseOrderEntity p WHERE p.tenantId = :tenantId AND p.poNumber = :poNumber")
    Optional<PurchaseOrderEntity> findForUpdate(@Param("tenantId") String tenantId, @Param("poNumber") String poNumber);

    List<PurchaseOrderEntity> findByTenantIdAndVendorCode(String tenantId, String vendorCode);

    @Query("SELECT p FROM PurchaseOrderEntity p WHERE (:tenantId IS NULL OR p.tenantId = :tenantId) " +
            "AND (:vendorCode IS NULL OR p.vendorCode = :vendorCode) " +
            "AND (:poNumber IS NULL OR p.poNumber = :poNumber) " +
            "AND (:status IS NULL OR p.status = :status)")
    org.springframework.data.domain.Page<PurchaseOrderEntity> search(@Param("tenantId") String tenantId,
                               @Param("vendorCode") String vendorCode,
                               @Param("poNumber") String poNumber,
                               @Param("status") com.project.ingestion.enums.PoStatus status,
                               org.springframework.data.domain.Pageable pageable);
}
