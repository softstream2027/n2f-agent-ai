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
    Security security,
    Auth auth) {

  public AgentProperties {
    providers = providers == null ? Map.of() : providers;
    mcp = mcp == null ? new Mcp(null, null) : mcp;
    memory = memory == null ? new Memory(null) : memory;
    expense = expense == null ? new Expense(null, null, null, null, null, null) : expense;
    security = security == null ? new Security(null) : security;
    auth = auth == null ? new Auth(null, null, null, null, null, null) : auth;
  }

  /** Fournisseur LLM expose par un endpoint compatible OpenAI. */
  public record Provider(
      String baseUrl,
      String apiKey,
      String model,
      Double temperature,
      Integer maxTokens,
      String completionsPath,
      Boolean vision,
      String reasoningEffort) {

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

  /**
   * userTools : outils MCP visibles du modele pour un utilisateur connecte (motifs avec *). Par defaut uniquement les
   * outils "mes ..." du serveur MCP, qui lisent l'identite dans _meta.userId, et les referentiels.
   */
  public record Mcp(List<String> userTools, String apiKey) {
    public Mcp {
      userTools = userTools == null || userTools.isEmpty()
          ? List.of("list_my_*", "get_my_*", "search_expense_products")
          : clean(userTools);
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

  /** Cle d'administration (base documentaire, liaisons Telegram). Les utilisateurs s'authentifient par JWT. */
  public record Security(String adminApiKey) {}

  /**
   * Authentification des utilisateurs : l'utilisateur se connecte a Axelor, puis echange sa session contre un JWT
   * court signe par l'agent. axelorBaseUrl est fixe par la configuration (jamais fourni par le client).
   */
  public record Auth(
      String axelorBaseUrl,
      String sessionCookie,
      String jwtSecret,
      Integer ttlMinutes,
      String issuer,
      String audience) {
    public Auth {
      sessionCookie = StringUtils.hasText(sessionCookie) ? sessionCookie.trim() : "JSESSIONID";
      ttlMinutes = ttlMinutes == null ? 15 : Math.max(1, Math.min(ttlMinutes, 60));
      issuer = StringUtils.hasText(issuer) ? issuer.trim() : "n2f-agent";
      audience = StringUtils.hasText(audience) ? audience.trim() : "n2f-agent-api";
    }
  }

  private static List<String> clean(List<String> values) {
    return values.stream().filter(StringUtils::hasText).map(String::trim).toList();
  }
}
