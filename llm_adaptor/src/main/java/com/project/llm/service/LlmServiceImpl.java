package com.project.llm.service;

import com.project.common.dto.InvoiceExtractionResult;
import com.project.common.dto.LlmResponse;
import com.project.common.dto.PoExtractionResult;
import com.project.llm.factory.LlmProviderFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class LlmServiceImpl implements LlmService {
    private final LlmProviderFactory factory;

    @Override
    public LlmResponse<InvoiceExtractionResult> extractInvoice(String documentText) {
        try {
            return factory.getProvider().extractInvoice(documentText);
        } catch (Exception e) {
            return LlmResponse.error("LLM_PROVIDER_ERROR", e.getMessage(), "unknown");
        }
    }

    @Override
    public LlmResponse<PoExtractionResult> extractPo(String documentText) {
        try {
            return factory.getProvider().extractPo(documentText);
        } catch (Exception e) {
            return LlmResponse.error("LLM_PROVIDER_ERROR", e.getMessage(), "unknown");
        }
    }

    @Override
    public LlmResponse<Boolean> isPromptInjection(String documentText) {
        try {
            return factory.getProvider().isPromptInjection(documentText);
        } catch (Exception e) {
            return LlmResponse.error("LLM_PROVIDER_ERROR", e.getMessage(), "unknown");
        }
    }
}
