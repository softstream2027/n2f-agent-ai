package com.softstream.n2f.config;

import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class McpClientConfig {

  /** Clé interne statique : prouve au serveur MCP que l'appel vient de l'agent. */
  @Bean
  McpSyncHttpClientRequestCustomizer mcpInternalKey(@Value("${mcp.internal-key}") String key) {
    return (builder, method, uri, body, context) -> builder.header("X-Internal-Key", key);
  }
}
