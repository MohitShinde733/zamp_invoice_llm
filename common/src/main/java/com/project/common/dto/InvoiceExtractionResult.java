package com.project.common.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Data
public class InvoiceExtractionResult {
    private String vendorCode;
    private String vendorGstin;
    private String invoiceNumber;
    private String invoiceDate; // ISO yyyy-MM-dd
    private String poNumber;
    private String currency;
    private String documentType; // INVOICE / CORRECTED_INVOICE
    private String correctionRef;
    private BigDecimal subtotalAmount;
    private BigDecimal taxAmount;
    private BigDecimal totalAmount;
    private BigDecimal confidencePct;
    private List<LineItemDto> lineItems = new ArrayList<>();
    private List<String> warnings = new ArrayList<>();
    private Boolean promptInjectionDetected = Boolean.FALSE;
    private String promptInjectionReason;
}
