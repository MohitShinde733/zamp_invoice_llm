package com.project.llm.gemini;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.project.common.dto.InvoiceExtractionResult;
import com.project.common.dto.LlmResponse;
import com.project.common.dto.PoExtractionResult;
import com.project.llm.api.LlmProvider;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
@Slf4j
public class GeminiLlmProvider implements LlmProvider {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.llm.gemini.api-key:${GEMINI_API_KEY:}}")
    private String apiKey;

    @Value("${app.llm.gemini.model:${GEMINI_MODEL:gemini-2.0-flash}}")
    private String model;

    private Client client;
    private String invoicePrompt;
    private String poPrompt;

    @PostConstruct
    void init() {
        this.invoicePrompt = load("prompts/invoice_extract_v1.st");
        this.poPrompt = load("prompts/po_extract_v1.st");
        if (apiKey != null && !apiKey.isBlank()) {
            this.client = Client.builder().apiKey(apiKey).build();
            log.info("Gemini LLM provider initialized model={}", model);
        } else {
            log.warn("Gemini LLM provider not initialized: GEMINI_API_KEY is missing");
        }
    }

    @Override
    public String providerName() {
        return "gemini";
    }

    @Override
    public LlmResponse<InvoiceExtractionResult> extractInvoice(String documentText) {
        long t0 = System.currentTimeMillis();
        log.info("llm.extract_invoice.start provider={} model={} inputChars={}", providerName(), model, documentText == null ? 0 : documentText.length());
        log.info("llm.extract_invoice.request provider={} model={} systemPrompt={}\nuserDocument={}", providerName(), model, invoicePrompt, documentText);
        try {
            if (client == null) return LlmResponse.error("GEMINI_NOT_CONFIGURED", "GEMINI_API_KEY is missing", providerName());
            String prompt = invoicePrompt + "\n\nDOCUMENT CONTENT:\n" + documentText;
            GenerateContentResponse response = client.models.generateContent(
                    model,
                    prompt,
                    GenerateContentConfig.builder()
                            .temperature(0.0f)
                            .responseMimeType("application/json")
                            .maxOutputTokens(2048)
                            .build()
            );
            String content = response.text();
            log.info("llm.extract_invoice.response provider={} model={} tookMs={} responseChars={}\nresponse={}", providerName(), model, (System.currentTimeMillis()-t0), content == null ? 0 : content.length(), content);
            InvoiceExtractionResult data = objectMapper.readValue(cleanJson(content), InvoiceExtractionResult.class);
            return LlmResponse.ok(data, providerName());
        } catch (Exception e) {
            log.error("llm.extract_invoice.failed provider={} model={} tookMs={} msg={}", providerName(), model, (System.currentTimeMillis()-t0), safeMsg(e), e);
            return LlmResponse.error("LLM_EXTRACTION_FAILED", safeMsg(e), providerName());
        }
    }

    @Override
    public LlmResponse<PoExtractionResult> extractPo(String documentText) {
        long t0 = System.currentTimeMillis();
        log.info("llm.extract_po.start provider={} model={} inputChars={}", providerName(), model, documentText == null ? 0 : documentText.length());
        log.info("llm.extract_po.request provider={} model={} systemPrompt={}\nuserDocument={}", providerName(), model, poPrompt, documentText);
        try {
            if (client == null) return LlmResponse.error("GEMINI_NOT_CONFIGURED", "GEMINI_API_KEY is missing", providerName());
            String prompt = poPrompt + "\n\nDOCUMENT CONTENT:\n" + documentText;
            GenerateContentResponse response = client.models.generateContent(
                    model,
                    prompt,
                    GenerateContentConfig.builder()
                            .temperature(0.0f)
                            .responseMimeType("application/json")
                            .maxOutputTokens(2048)
                            .build()
            );
            String content = response.text();
            log.info("llm.extract_po.response provider={} model={} tookMs={} responseChars={}\nresponse={}", providerName(), model, (System.currentTimeMillis()-t0), content == null ? 0 : content.length(), content);
            PoExtractionResult data = objectMapper.readValue(cleanJson(content), PoExtractionResult.class);
            return LlmResponse.ok(data, providerName());
        } catch (Exception e) {
            log.error("llm.extract_po.failed provider={} model={} tookMs={} msg={}", providerName(), model, (System.currentTimeMillis()-t0), safeMsg(e), e);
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
