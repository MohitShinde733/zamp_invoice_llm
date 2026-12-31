package com.project.common.dto;

import lombok.Data;
import java.math.BigDecimal;

@Data
public class PoLineItemDto {
    private String productCode;
    private String description;
    private BigDecimal qty;
    private BigDecimal remainingQty;
    private BigDecimal unitPrice;
    private BigDecimal amount;
    private BigDecimal taxAmount;
    private BigDecimal totalAmount;
}
