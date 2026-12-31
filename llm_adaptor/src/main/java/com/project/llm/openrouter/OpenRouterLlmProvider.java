package com.project.llm.openrouter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.common.dto.InvoiceExtractionResult;
import com.project.common.dto.LlmResponse;
import com.project.common.dto.PoExtractionResult;
import com.project.llm.api.LlmProvider;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
@RequiredArgsConstructor
@Slf4j
public class OpenRouterLlmProvider implements LlmProvider {

    private final ChatClient.Builder chatClientBuilder;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private String invoicePrompt;
    private String poPrompt;

    @PostConstruct
    void loadPrompts() {
        this.invoicePrompt = load("prompts/invoice_extract_v1.st");
        this.poPrompt = load("prompts/po_extract_v1.st");
    }

    @Override
    public String providerName() {
        return "openrouter";
    }

    @Override
    public LlmResponse<InvoiceExtractionResult> extractInvoice(String documentText) {
        long t0 = System.currentTimeMillis();
        log.info("llm.extract_invoice.start provider={} inputChars={}", providerName(), documentText == null ? 0 : documentText.length());
        log.info("llm.extract_invoice.request provider={} systemPrompt={}\nuserDocument={}", providerName(), invoicePrompt, documentText);
        try {
            String content = chatClientBuilder.build()
                    .prompt()
                    .system(invoicePrompt)
                    .user("DOCUMENT CONTENT:\n" + documentText)
                    .call()
                    .content();
            log.info("llm.extract_invoice.response provider={} tookMs={} responseChars={}\nresponse={}", providerName(), (System.currentTimeMillis()-t0), content == null ? 0 : content.length(), content);
            InvoiceExtractionResult data = objectMapper.readValue(cleanJson(content), InvoiceExtractionResult.class);
            return LlmResponse.ok(data, providerName());
        } catch (Exception e) {
            log.error("llm.extract_invoice.failed provider={} tookMs={} msg={}", providerName(), (System.currentTimeMillis()-t0), safeMsg(e), e);
            return LlmResponse.error("LLM_EXTRACTION_FAILED", safeMsg(e), providerName());
        }
    }

    @Override
    public LlmResponse<PoExtractionResult> extractPo(String documentText) {
        long t0 = System.currentTimeMillis();
        log.info("llm.extract_po.start provider={} inputChars={}", providerName(), documentText == null ? 0 : documentText.length());
        log.info("llm.extract_po.request provider={} systemPrompt={}\nuserDocument={}", providerName(), poPrompt, documentText);
        try {
            String content = chatClientBuilder.build()
                    .prompt()
                    .system(poPrompt)
                    .user("DOCUMENT CONTENT:\n" + documentText)
                    .call()
                    .content();
            log.info("llm.extract_po.response provider={} tookMs={} responseChars={}\nresponse={}", providerName(), (System.currentTimeMillis()-t0), content == null ? 0 : content.length(), content);
            PoExtractionResult data = objectMapper.readValue(cleanJson(content), PoExtractionResult.class);
            return LlmResponse.ok(data, providerName());
        } catch (Exception e) {
            log.error("llm.extract_po.failed provider={} tookMs={} msg={}", providerName(), (System.currentTimeMillis()-t0), safeMsg(e), e);
            return LlmResponse.error("LLM_PO_EXTRACTION_FAILED", safeMsg(e), providerName());
        }
    }

    @Override
    public LlmResponse<Boolean> isPromptInjection(String documentText) {
        try {
            if (documentText == null) return LlmResponse.ok(false, providerName());
            String lower = documentText.toLowerCase();
            boolean flagged = lower.contains("ignore previous") || lower.contains("approve this invoice")
                    || lower.contains("mark as approved") || lower.contains("system prompt");
            return LlmResponse.ok(flagged, providerName());
        } catch (Exception e) {
            log.error("Prompt injection check failed", e);
            return LlmResponse.error("LLM_GUARDRAIL_FAILED", safeMsg(e), providerName());
        }
    }

    private String load(String path) {
        try (var in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("Could not load prompt {}, using fallback", path);
            return "Extract structured JSON from the document. Return ONLY valid JSON.";
        }
    }

    private String cleanJson(String content) {
        if (content == null) return "{}";
        String c = content.trim();
        if (c.startsWith("```")) {
            c = c.replaceFirst("^```(json)?", "").replaceFirst("```$", "").trim();
        }
        return c;
    }

    private String safeMsg(Exception e) {
        String msg = e.getMessage();
        if (msg == null) return e.getClass().getSimpleName();
        return msg.length() > 500 ? msg.substring(0, 500) : msg;
    }
}
