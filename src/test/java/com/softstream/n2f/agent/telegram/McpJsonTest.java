package com.softstream.n2f.agent.telegram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class McpJsonTest {

  @Test
  void enveloppeMcp() throws Exception {
    String inner = "{\"id\":5,\"expense\":{\"id\":5,\"employee\":{\"id\":19}}}";
    String raw = new ObjectMapper().writeValueAsString(List.of(Map.of("text", inner)));
    assertEquals(19, McpJson.unwrap(raw).path("expense").path("employee").path("id").asInt());
  }

  @Test
  void objetDirect() {
    assertEquals(0, McpJson.unwrap("{\"status\":0,\"data\":[]}").path("status").asInt());
  }

  @Test
  void reponseIllisible() {
    assertThrows(IllegalStateException.class, () -> McpJson.unwrap("erreur"));
  }
}
