package com.project.ingestion.configs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
public class StartupConfigLogger {
    private static final Logger log = LoggerFactory.getLogger(StartupConfigLogger.class);

    @Value("${server.port:}")
    private String serverPort;

    @Value("${spring.datasource.url:}")
    private String dbUrl;

    @Value("${spring.datasource.username:}")
    private String dbUsername;

    @Value("${spring.datasource.password:}")
    private String dbPassword;

    @Value("${app.llm.active:}")
    private String llmActive;

    @Value("${app.llm.gemini.api-key:}")
    private String geminiApiKey;

    @Value("${app.llm.gemini.model:}")
    private String geminiModel;

    @Value("${app.llm.opencode.base-url:}")
    private String opencodeBaseUrl;

    @Value("${app.llm.opencode.provider-id:}")
    private String opencodeProviderId;

    @Value("${app.llm.opencode.model-id:}")
    private String opencodeModelId;

    @Value("${app.llm.opencode.username:}")
    private String opencodeUsername;

    @Value("${app.llm.opencode.password:}")
    private String opencodePassword;

    @Value("${app.storage.local.base-path:}")
    private String storageLocalBasePath;

    @Value("${app.confidence.threshold:}")
    private String confidenceThreshold;

    @Value("${app.tolerance.percent:}")
    private String tolerancePercent;

    @Value("${app.tolerance.abs-cap-inr:}")
    private String toleranceAbsCapInr;

    @Value("${app.po.close-remaining-inr-lte:}")
    private String poCloseRemainingInrLte;

    @EventListener(ApplicationReadyEvent.class)
    public void logConfig() {
        log.info("=== Application configuration check ===");
        logConfigValue("server.port", serverPort, false);
        logConfigValue("spring.datasource.url", dbUrl, false);
        logConfigValue("spring.datasource.username", dbUsername, false);
        logConfigValue("spring.datasource.password", dbPassword, true);

        logConfigValue("app.llm.active", llmActive, false);
        logConfigValue("app.llm.gemini.api-key", geminiApiKey, true);
        logConfigValue("app.llm.gemini.model", geminiModel, false);
        logConfigValue("app.llm.opencode.base-url", opencodeBaseUrl, false);
        logConfigValue("app.llm.opencode.provider-id", opencodeProviderId, false);
        logConfigValue("app.llm.opencode.model-id", opencodeModelId, false);
        logConfigValue("app.llm.opencode.username", opencodeUsername, false);
        logConfigValue("app.llm.opencode.password", opencodePassword, true);

        logConfigValue("app.storage.local.base-path", storageLocalBasePath, false);
        logConfigValue("app.confidence.threshold", confidenceThreshold, false);
        logConfigValue("app.tolerance.percent", tolerancePercent, false);
        logConfigValue("app.tolerance.abs-cap-inr", toleranceAbsCapInr, false);
        logConfigValue("app.po.close-remaining-inr-lte", poCloseRemainingInrLte, false);
        log.info("=== End configuration check ===");
    }

    private void logConfigValue(String name, String value, boolean secret) {
        if (value == null || value.isBlank()) {
            log.warn("Config {} = (NOT SET)", name);
            return;
        }
        String display = secret ? mask(value) : value;
        log.info("Config {} = {}", name, display);
    }

    private String mask(String value) {
        if (value == null || value.isBlank()) return "(NOT SET)";
        String trimmed = value.trim();
        if (trimmed.length() <= 6) {
            return "****";
        }
        int keep = Math.min(4, trimmed.length() / 4);
        String start = trimmed.substring(0, keep);
        String end = trimmed.substring(trimmed.length() - keep);
        return start + "****" + end + " (len=" + trimmed.length() + ")";
    }
}
