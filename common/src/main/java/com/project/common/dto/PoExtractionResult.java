package com.project.common.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Data
public class PoExtractionResult {
    private String poNumber;
    private String vendorCode;
    private String currency;
    private BigDecimal totalAmount;
    private BigDecimal tolerancePct;
    private BigDecimal toleranceAbsCap;
    private String status; // OPEN
    private List<PoLineItemDto> items = new ArrayList<>();
    private List<String> warnings = new ArrayList<>();
}
