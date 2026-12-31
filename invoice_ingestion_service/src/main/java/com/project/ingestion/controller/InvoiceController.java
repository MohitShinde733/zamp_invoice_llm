package com.project.ingestion.controller;

import com.project.ingestion.entity.InvoiceEntity;
import com.project.ingestion.enums.InvoiceStatus;
import com.project.ingestion.model.ManualDecisionRequest;
import com.project.ingestion.repository.InvoiceRepository;
import com.project.ingestion.service.InvoiceProcessingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/invoices")
@RequiredArgsConstructor
@Tag(name = "Invoices")
public class InvoiceController {
    private final InvoiceProcessingService invoiceProcessingService;
    private final InvoiceRepository invoiceRepository;

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload invoice and get synchronous decision")
    public Map<String, Object> upload(@RequestPart("file") MultipartFile file,
                                      @RequestParam(required = false) String tenantId) throws Exception {
        return invoiceProcessingService.uploadAndProcess(file, tenantId);
    }

    @GetMapping("/{invoiceId}")
    @Operation(summary = "Get invoice details")
    public Map<String, Object> get(@PathVariable UUID invoiceId) {
        return invoiceProcessingService.getInvoice(invoiceId);
    }

    @GetMapping
    @Operation(summary = "List invoices")
    public Page<InvoiceEntity> list(@RequestParam(required = false) InvoiceStatus status,
                                    @RequestParam(required = false) String vendorCode,
                                    @RequestParam(required = false) BigDecimal minConfidence,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime fromDate,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime toDate,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "20") int size) {
        return invoiceRepository.search(status, vendorCode, minConfidence, fromDate, toDate,
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt")));
    }

    @PostMapping("/{invoiceId}/decision")
    @Operation(summary = "Approve or reject a MANUAL_LOOKUP invoice")
    public Map<String, Object> decide(@PathVariable UUID invoiceId, @Valid @RequestBody ManualDecisionRequest request) {
        return invoiceProcessingService.decide(invoiceId, request);
    }
}
