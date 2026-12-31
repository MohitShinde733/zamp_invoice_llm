package com.project.llm.factory;

import com.project.llm.api.LlmProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class LlmProviderFactory {
    private final List<LlmProvider> providers;
    private final String configuredProvider;

    public LlmProviderFactory(List<LlmProvider> providers,
                              @Value("${app.llm.active:${app.llm.provider:openrouter}}") String configuredProvider) {
        this.providers = providers;
        this.configuredProvider = configuredProvider;
    }

    public LlmProvider getProvider() {
        return providers.stream()
                .filter(p -> p.providerName().equalsIgnoreCase(configuredProvider))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No LLM provider configured for: " + configuredProvider + ". Available: " + providers.stream().map(LlmProvider::providerName).toList()));
    }
}
