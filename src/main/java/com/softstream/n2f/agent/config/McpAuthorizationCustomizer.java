package com.softstream.n2f.agent.config;

import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import io.modelcontextprotocol.common.McpTransportContext;
import java.net.URI;
import java.net.http.HttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Ajoute au serveur MCP le jeton Bearer configure pour l'acces Axelor. */
@Component
public class McpAuthorizationCustomizer implements McpSyncHttpClientRequestCustomizer {

  private final String apiKey;

  public McpAuthorizationCustomizer(AgentProperties properties) {
    this.apiKey = properties.mcp().apiKey();
  }

  @Override
  public void customize(HttpRequest.Builder builder, String method, URI uri,
      String endpoint, McpTransportContext context) {
    if (StringUtils.hasText(apiKey)) {
      builder.header("Authorization", "Bearer " + apiKey.trim());
    }
  }
}
