package com.softstream.n2f.agent.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;

/** Deballe la reponse texte d'un outil MCP : [{"text":"{...}"}] -> le JSON du resultat. */
final class McpJson {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private McpJson() {}

  static JsonNode unwrap(String raw) {
    JsonNode n = read(raw);
    for (int i = 0; i < 3 && n != null; i++) {
      if (n.isTextual()) {
        n = read(n.asText());
      } else if (n.isArray() && n.size() > 0 && n.get(0).isObject() && n.get(0).has("text")) {
        n = read(n.get(0).path("text").asText());
      } else if (n.isObject() && !n.has("data") && n.path("text").isTextual()) {
        n = read(n.path("text").asText());
      } else {
        break;
      }
    }
    if (n == null || n.isMissingNode()) {
      throw new IllegalStateException("Reponse MCP illisible.");
    }
    return n;
  }

  private static JsonNode read(String s) {
    try {
      return s == null ? null : MAPPER.readTree(s);
    } catch (IOException e) {
      return null;
    }
  }
}
