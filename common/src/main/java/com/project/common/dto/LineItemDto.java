package com.project.common.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.util.Map;

@Data
public class LineItemDto {
    private Integer lineNo;
    private String productCode;
    private String description;
    private String poNumber;
    private BigDecimal qty;
    private BigDecimal unitPrice;
    private BigDecimal amount;
    private BigDecimal taxAmount;
    private BigDecimal totalAmount;
    private Map<String, Object> extra;
}
