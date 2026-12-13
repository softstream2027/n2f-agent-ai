package com.softstream.n2f.agent.ai;

import com.softstream.n2f.agent.config.AgentProperties;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Expose au modele uniquement les outils MCP Axelor autorises (liste blanche + liste noire, motifs avec *).
 * Les outils sont relus a chaque requete : si le serveur MCP est indisponible, l'agent reste en ligne et degrade.
 */
@Component
public class AxelorToolCallbacks {

  private static final Logger LOG = LoggerFactory.getLogger(AxelorToolCallbacks.class);
  private static final ToolCallback[] NONE = new ToolCallback[0];

  private final ObjectProvider<ToolCallbackProvider> mcp;
  private final List<String> allowed;
  private final List<String> blocked;

  public AxelorToolCallbacks(ObjectProvider<ToolCallbackProvider> mcp, AgentProperties props) {
    this.mcp = mcp;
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
