package com.project.llm.opencode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.common.dto.InvoiceExtractionResult;
import com.project.common.dto.LlmResponse;
import com.project.common.dto.PoExtractionResult;
import com.project.llm.api.LlmProvider;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

@Component
@Slf4j
public class OpencodeLlmProvider implements LlmProvider {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @Value("${app.llm.opencode.base-url:${OPENCODE_BASE_URL:http://localhost:4096}}")
    private String baseUrl;

    @Value("${app.llm.opencode.provider-id:${OPENCODE_PROVIDER_ID:opencode}}")
    private String providerId;

    @Value("${app.llm.opencode.model-id:${OPENCODE_MODEL_ID:iceman-free}}")
    private String modelId;

    @Value("${app.llm.opencode.username:${OPENCODE_USERNAME:opencode}}")
    private String username;

    @Value("${app.llm.opencode.password:${OPENCODE_SERVER_PASSWORD:}}")
    private String password;

    private String invoicePrompt;
    private String poPrompt;

    @PostConstruct
    void init() {
        this.invoicePrompt = load("prompts/invoice_extract_v1.st");
        this.poPrompt = load("prompts/po_extract_v1.st");
        log.info("OpenCode LLM provider initialized baseUrl={} providerID={} modelID={}", baseUrl, providerId, modelId);
    }

    @Override
    public String providerName() {
        return "opencode";
    }

    @Override
    public LlmResponse<InvoiceExtractionResult> extractInvoice(String documentText) {
        long t0 = System.currentTimeMillis();
        log.info("llm.extract_invoice.start provider={} providerID={} modelID={} inputChars={}", providerName(), providerId, modelId, documentText == null ? 0 : documentText.length());
        try {
            String prompt = invoicePrompt + "\n\nDOCUMENT CONTENT:\n" + documentText;
            log.info("llm.extract_invoice.request provider={} model={}/{} userDocument={}", providerName(), providerId, modelId, documentText);
            String content = callGenerateText(prompt);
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
        log.info("llm.extract_po.start provider={} providerID={} modelID={} inputChars={}", providerName(), providerId, modelId, documentText == null ? 0 : documentText.length());
        try {
            String prompt = poPrompt + "\n\nDOCUMENT CONTENT:\n" + documentText;
            log.info("llm.extract_po.request provider={} model={}/{} userDocument={}", providerName(), providerId, modelId, documentText);
            String content = callGenerateText(prompt);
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

    private String callGenerateText(String prompt) throws Exception {
        String url = baseUrl.replaceAll("/$", "") + "/api/experimental/generate/text";
        Map<String, Object> body = Map.of(
                "prompt", prompt,
                "model", Map.of("providerID", providerId, "id", modelId)
        );
        String json = objectMapper.writeValueAsString(body);
        java.net.http.HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(120))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (password != null && !password.isBlank()) {
            String auth = java.util.Base64.getEncoder().encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
            b.header("Authorization", "Basic " + auth);
        }
        HttpRequest req = b.build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() / 100 != 2) {
            throw new RuntimeException("OpenCode API " + res.statusCode() + ": " + res.body());
        }
        JsonNode root = objectMapper.readTree(res.body());
        JsonNode text = root.path("data").path("text");
        if (text.isMissingNode() || text.isNull()) {
            throw new RuntimeException("OpenCode API response missing data.text: " + res.body());
        }
        return text.asText();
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
