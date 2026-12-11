package com.softstream.expenseai.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** PHASE 3 : au démarrage, liste les outils réellement exposés par le serveur MCP Axelor. */
@Configuration
public class McpConfig {

  private static final Logger LOG = LoggerFactory.getLogger(McpConfig.class);

  @Bean
  ApplicationRunner logMcpTools(ToolCallbackProvider provider) {
    return args -> {
      try {
        ToolCallback[] tools = provider.getToolCallbacks();
        LOG.info("=== {} outil(s) MCP découvert(s) ===", tools.length);
        for (ToolCallback t : tools) {
          var d = t.getToolDefinition();
          LOG.info("OUTIL : {}\n  description : {}\n  inputSchema : {}", d.name(), d.description(), d.inputSchema());
        }
        LOG.info("Renseigne EXPENSE_TOOL_NAME avec un fragment du nom de l'outil 'notes de frais'.");
      } catch (Exception e) {
        LOG.error("Serveur MCP Axelor injoignable au démarrage : {}", e.toString());
      }
    };
  }
}
