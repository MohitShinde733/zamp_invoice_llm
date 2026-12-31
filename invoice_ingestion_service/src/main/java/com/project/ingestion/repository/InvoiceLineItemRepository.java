package com.project.ingestion.repository;

import com.project.ingestion.entity.InvoiceLineItemEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface InvoiceLineItemRepository extends JpaRepository<InvoiceLineItemEntity, UUID> {
    List<InvoiceLineItemEntity> findByInvoiceIdOrderByLineNo(UUID invoiceId);
    void deleteByInvoiceId(UUID invoiceId);
}
