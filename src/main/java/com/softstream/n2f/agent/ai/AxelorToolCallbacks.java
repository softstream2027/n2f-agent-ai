package com.softstream.n2f.agent.ai;

import com.softstream.n2f.agent.config.AgentProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Expose au modele les outils MCP Axelor autorises et permet au scan d'en appeler un outil explicite. */
@Component
public class AxelorToolCallbacks {

  private static final Logger LOG = LoggerFactory.getLogger(AxelorToolCallbacks.class);
  private static final ToolCallback[] NONE = new ToolCallback[0];

  private final ObjectProvider<ToolCallbackProvider> mcp;
  private final ObjectMapper objectMapper;
  private final List<String> allowed;
  private final List<String> blocked;

  public AxelorToolCallbacks(ObjectProvider<ToolCallbackProvider> mcp, AgentProperties props, ObjectMapper objectMapper) {
    this.mcp = mcp;
    this.objectMapper = objectMapper;
    this.allowed = props.mcp().allowedTools();
    this.blocked = props.mcp().blockedTools();
  }

  public ToolCallback[] current() {
    ToolCallbackProvider provider = mcp.getIfAvailable();
    if (provider == null) {
      return NONE;
    }
    try {
      return Arrays.stream(provider.getToolCallbacks())
          .filter(t -> isExposed(t.getToolDefinition().name()))
          .toArray(ToolCallback[]::new);
    } catch (RuntimeException e) {
      LOG.error("Serveur MCP Axelor injoignable : {}", e.toString());
      return NONE;
    }
  }

  public String callTool(String toolName, Map<String, Object> arguments) {
    return invoke(toolName, arguments, null);
  }

  /** Appel interne au nom d'un utilisateur : son id part dans _meta.userId vers le MCP (jamais choisi par le modele). */
  public String callTool(String toolName, Map<String, Object> arguments, long userId) {
    return invoke(toolName, arguments, new ToolContext(Map.<String, Object>of("userId", userId)));
  }

  private String invoke(String toolName, Map<String, Object> arguments, ToolContext toolContext) {
    if (!List.of("create_expense_line", "delete_expense_line", "get_expense", "add_expense_lines",
      "add_expense_line_attachment", "search_currencies", "search_payment_modes",
      "search_expense_products", "search_expense_lines", "print_expense", "list_my_expenses").contains(toolName)) {
      throw new IllegalArgumentException("Appel MCP interne non autorise : " + toolName);
    }
    ToolCallbackProvider provider = mcp.getIfAvailable();
    if (provider == null) {
      throw new IllegalStateException("Serveur MCP Axelor indisponible.");
    }
    try {
      ToolCallback callback = Arrays.stream(provider.getToolCallbacks())
          .filter(t -> matches(toolName, t.getToolDefinition().name()))
          .findFirst()
          .orElseThrow(() -> new IllegalArgumentException("Outil Axelor non autorise : " + toolName));
      String input = objectMapper.writeValueAsString(arguments);
      return toolContext == null ? callback.call(input) : callback.call(input, toolContext);
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("Arguments MCP invalides.", e);
    } catch (RuntimeException e) {
      LOG.error("Appel MCP '{}' echoue : {}", toolName, e.toString());
      throw e;
    }
  }

  /** Outils MCP dont le nom correspond a l'un des motifs (bot Telegram), independamment de agent.mcp. */
  public ToolCallback[] only(List<String> globs) {
    ToolCallbackProvider provider = mcp.getIfAvailable();
    if (provider == null) {
      return NONE;
    }
    try {
      return Arrays.stream(provider.getToolCallbacks())
          .filter(t -> globs.stream().anyMatch(g -> matches(g, t.getToolDefinition().name())))
          .toArray(ToolCallback[]::new);
    } catch (RuntimeException e) {
      LOG.error("Serveur MCP Axelor injoignable : {}", e.toString());
      return NONE;
    }
  }

  boolean isExposed(String toolName) {
    boolean isAllowed = allowed.stream().anyMatch(g -> matches(g, toolName));
    boolean isBlocked = blocked.stream().anyMatch(g -> matches(g, toolName));
    return isAllowed && !isBlocked;
  }

  /** Motif avec * ; le prefixe de connexion MCP (ex. spring_ai_mcp_client_axelor_) est ignore. */
  static boolean matches(String glob, String toolName) {
    String body =
        Arrays.stream(glob.split("\\*", -1)).map(Pattern::quote).collect(Collectors.joining(".*"));
    return Pattern.compile("(^|_)" + body + "$", Pattern.CASE_INSENSITIVE).matcher(toolName).find();
  }

  @EventListener(ApplicationReadyEvent.class)
  void logDiscoveredTools() {
    ToolCallbackProvider provider = mcp.getIfAvailable();
    if (provider == null) {
      LOG.warn("Client MCP desactive : l'agent n'aura pas acces aux donnees Axelor.");
      return;
    }
    try {
      ToolCallback[] all = provider.getToolCallbacks();
      LOG.info("{} outil(s) MCP decouvert(s)", all.length);
      for (ToolCallback t : all) {
        String name = t.getToolDefinition().name();
        LOG.info("  {} {}", isExposed(name) ? "[expose] " : "[masque] ", name);
      }
    } catch (RuntimeException e) {
      LOG.error("Serveur MCP Axelor injoignable au demarrage : {}", e.toString());
    }
  }
}