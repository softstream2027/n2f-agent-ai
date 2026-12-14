package com.softstream.n2f.agent.config;

import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/** Configuration typee de l'agent (prefixe "agent"). */
@ConfigurationProperties(prefix = "agent")
public record AgentProperties(
    String defaultProvider,
    Map<String, Provider> providers,
    Mcp mcp,
    Memory memory,
    Expense expense,
    Axelor axelor,
    Security security) {

  public AgentProperties {
    providers = providers == null ? Map.of() : providers;
    mcp = mcp == null ? new Mcp(null, null, null) : mcp;
    memory = memory == null ? new Memory(null) : memory;
    expense = expense == null ? new Expense(null, null, null, null, null, null) : expense;
    axelor = axelor == null ? new Axelor(null, null, null) : axelor;
    security = security == null ? new Security(null, null, null) : security;
  }

  /** Fournisseur LLM expose par un endpoint compatible OpenAI. */
  public record Provider(
      String baseUrl,
      String apiKey,
      String model,
      Double temperature,
      Integer maxTokens,
      String completionsPath,
      Boolean vision) {

    public Provider {
      completionsPath = StringUtils.hasText(completionsPath) ? completionsPath : "/v1/chat/completions";
    }

    public boolean supportsVision() {
      return Boolean.TRUE.equals(vision);
    }

    public boolean isUsable() {
      return StringUtils.hasText(baseUrl) && StringUtils.hasText(apiKey) && StringUtils.hasText(model);
    }
  }

  /** Filtrage des outils MCP exposes au modele (motifs avec *). */
  public record Mcp(List<String> allowedTools, List<String> blockedTools, String apiKey) {
    public Mcp {
      allowedTools = clean(allowedTools);
      blockedTools = clean(blockedTools);
    }
  }

  public record Memory(Integer maxMessages) {
    public Memory {
      maxMessages = maxMessages == null || maxMessages < 2 ? 20 : maxMessages;
    }
  }

  public record Expense(
      String visionProvider,
      List<String> categories,
      String defaultCurrency,
      Integer maxPages,
      Integer pdfTextMinChars,
      Integer maxImageEdge) {
    public Expense {
      categories = categories == null || categories.isEmpty() ? List.of("Autre") : clean(categories);
      defaultCurrency = StringUtils.hasText(defaultCurrency) ? defaultCurrency.trim().toUpperCase() : "EUR";
      maxPages = maxPages == null ? 3 : maxPages;
      pdfTextMinChars = pdfTextMinChars == null ? 80 : pdfTextMinChars;
      maxImageEdge = maxImageEdge == null ? 2000 : maxImageEdge;
    }
  }

  public record Axelor(String baseUrl, String username, String password) {}

  public record Security(Boolean enabled, String apiKey, String adminApiKey) {
    public boolean isEnabled() {
      return enabled == null || enabled;
    }
  }

  private static List<String> clean(List<String> values) {
    if (values == null) {
      return List.of();
    }
    return values.stream().filter(StringUtils::hasText).map(String::trim).toList();
  }
}
