package com.softstream.n2f.agent.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.softstream.n2f.agent.ai.AxelorToolCallbacks;
import com.softstream.n2f.agent.model.ExpenseCreation;
import com.softstream.n2f.agent.model.ExpenseDraft;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

class ExpenseLineCreationServiceTest {

  @Test
  void missingDraftFieldsBlockCreation() {
    AxelorToolCallbacks tools = mock(AxelorToolCallbacks.class);
    ExpenseLineCreationService service = new ExpenseLineCreationService(tools);

    ExpenseDraft draft = new ExpenseDraft(null, null, null, null, "EUR", null, null, null, null,
        null, null, null, null, List.of(), List.of(), List.of());

    ExpenseCreation result = service.create(draft, true, 10L, 20L, null, null, null);

    assertFalse(result.created());
    assertTrue(result.missingParameters().contains("expenseDate"));
    assertTrue(result.missingParameters().contains("totalAmount"));
    verify(tools, never()).callTool(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap());
  }

  @Test
  void unconfirmedCallReturnsPreview() {
    AxelorToolCallbacks tools = mock(AxelorToolCallbacks.class);
    ExpenseLineCreationService service = new ExpenseLineCreationService(tools);
    when(tools.callTool(ArgumentMatchers.eq("create_expense_line"), ArgumentMatchers.anyMap()))
        .thenReturn("Preview expense line");

    ExpenseDraft draft = new ExpenseDraft("2026-12-14", "Amavita", "Montreux", "Restaurant", "CHF",
        new BigDecimal("93.85"), new BigDecimal("7.03"), new BigDecimal("86.82"), new BigDecimal("8.1"),
        "Visa", null, "Restaurant", 0.95, List.of(), List.of(), List.of());

    ExpenseCreation result = service.create(draft, false, 10L, 20L, null, null, null);

    assertFalse(result.confirmed());
    assertFalse(result.created());
    assertEquals("preview", result.status());
  }

  @Test
  void parsesExpenseLineIdFromMcpJsonEnvelope() {
    AxelorToolCallbacks tools = mock(AxelorToolCallbacks.class);
    ExpenseLineCreationService service = new ExpenseLineCreationService(tools);
    when(tools.callTool(ArgumentMatchers.eq("create_expense_line"), ArgumentMatchers.anyMap()))
        .thenReturn("[{\"text\":\"✅ L'objet ExpenseLine 4 a bien été créé\\n\\n{\\\"version\\\":0,\\\"expenseLineId\\\":4}\"}]");
    when(tools.callTool(ArgumentMatchers.eq("get_expense"), ArgumentMatchers.anyMap()))
        .thenReturn("[{\"text\":\"{\\\"expense\\\":{\\\"id\\\":7,\\\"version\\\":3},\\\"lines\\\":[]}\"}]");
    when(tools.callTool(ArgumentMatchers.eq("add_expense_lines"), ArgumentMatchers.anyMap()))
        .thenReturn("Expense lines attached");

    ExpenseDraft draft = new ExpenseDraft("2026-07-28", "Amavita", "Montreux", "Autre", "CHF",
        new BigDecimal("93.85"), new BigDecimal("7.03"), new BigDecimal("86.82"), new BigDecimal("8.1"),
        "Visa", null, "Vichy", 0.95, List.of(), List.of(), List.of());

    ExpenseCreation result = service.create(draft, true, 19L, 43L, null, null, 7L);

    assertTrue(result.created());
    assertEquals(4L, result.expenseLineId());
    assertEquals(7L, result.expenseId());
    assertEquals("attached", result.status());
    verify(tools).callTool(ArgumentMatchers.eq("add_expense_lines"),
        ArgumentMatchers.argThat(args -> Long.parseLong(args.get("version").toString()) == 3L));
  }

    @Test
    void deletesCreatedLineWhenAttachingToExpenseFails() {
    AxelorToolCallbacks tools = mock(AxelorToolCallbacks.class);
    ExpenseLineCreationService service = new ExpenseLineCreationService(tools);
    when(tools.callTool(ArgumentMatchers.eq("create_expense_line"), ArgumentMatchers.anyMap()))
      .thenReturn("{\"expenseLineId\":19}");
    when(tools.callTool(ArgumentMatchers.eq("get_expense"), ArgumentMatchers.anyMap()))
      .thenReturn("{\"expense\":{\"id\":1,\"version\":4}}");
    when(tools.callTool(ArgumentMatchers.eq("add_expense_lines"), ArgumentMatchers.anyMap()))
      .thenThrow(new IllegalStateException("No CHF/EUR conversion"));
    when(tools.callTool(ArgumentMatchers.eq("delete_expense_line"), ArgumentMatchers.anyMap()))
      .thenReturn("{\"deletedExpenseLineId\":19}");

    ExpenseDraft draft = new ExpenseDraft("2026-07-28", "Amavita", "Montreux", "Autre", "CHF",
      new BigDecimal("93.85"), new BigDecimal("7.03"), new BigDecimal("86.82"), new BigDecimal("8.1"),
      "Visa", null, "Vichy", 0.95, List.of(), List.of(), List.of());

    ExpenseCreation result = service.create(draft, true, 19L, 43L, null, null, 1L);

    assertFalse(result.created());
    assertEquals("creation_rolled_back", result.status());
    verify(tools).callTool(ArgumentMatchers.eq("delete_expense_line"), ArgumentMatchers.argThat(args ->
      Long.parseLong(args.get("id").toString()) == 19L && Boolean.TRUE.equals(args.get("confirm"))));
    }

  @Test
  void confirmedCreationRequiresExpenseId() {
    AxelorToolCallbacks tools = mock(AxelorToolCallbacks.class);
    ExpenseLineCreationService service = new ExpenseLineCreationService(tools);

    ExpenseDraft draft = new ExpenseDraft("2026-07-28", "Amavita", "Montreux", "Autre", "CHF",
        new BigDecimal("93.85"), new BigDecimal("7.03"), new BigDecimal("86.82"), new BigDecimal("8.1"),
        "Visa", null, "Vichy", 0.95, List.of(), List.of(), List.of());

    ExpenseCreation result = service.create(draft, true, 19L, 43L, null, null, null);

    assertFalse(result.created());
    assertTrue(result.missingParameters().contains("expenseId"));
    verify(tools, never()).callTool(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap());
  }
}
