package com.softstream.n2f.agent.ai;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ToolMatchingTest {

  @Test
  void exactNameMatches() {
    assertTrue(AxelorToolCallbacks.matches("search_expenses", "search_expenses"));
  }

  @Test
  void mcpConnectionPrefixIsIgnored() {
    assertTrue(AxelorToolCallbacks.matches("search_*", "spring_ai_mcp_client_axelor_search_expenses"));
  }

  @Test
  void writeToolsAreNotMatchedByReadPatterns() {
    assertFalse(AxelorToolCallbacks.matches("search_*", "create_expense"));
    assertFalse(AxelorToolCallbacks.matches("get_*", "delete_expense"));
  }

  @Test
  void partialNamesDoNotMatch() {
    assertFalse(AxelorToolCallbacks.matches("search_expenses", "research_expenses"));
  }

  @Test
  void blockedWildcardMatchesAnywhere() {
    assertTrue(AxelorToolCallbacks.matches("*delete*", "axelor_delete_expense"));
  }
}
