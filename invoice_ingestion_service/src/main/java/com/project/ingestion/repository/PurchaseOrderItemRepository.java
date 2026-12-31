package com.project.ingestion.repository;

import com.project.ingestion.entity.PurchaseOrderItemEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface PurchaseOrderItemRepository extends JpaRepository<PurchaseOrderItemEntity, UUID> {
    List<PurchaseOrderItemEntity> findByPoId(UUID poId);
}
