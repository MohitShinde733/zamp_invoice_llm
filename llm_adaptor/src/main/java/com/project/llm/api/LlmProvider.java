package com.project.llm.api;

import com.project.common.dto.InvoiceExtractionResult;
import com.project.common.dto.LlmResponse;
import com.project.common.dto.PoExtractionResult;

public interface LlmProvider {
    String providerName();
    LlmResponse<InvoiceExtractionResult> extractInvoice(String documentText);
    LlmResponse<PoExtractionResult> extractPo(String documentText);
    LlmResponse<Boolean> isPromptInjection(String documentText);
}
