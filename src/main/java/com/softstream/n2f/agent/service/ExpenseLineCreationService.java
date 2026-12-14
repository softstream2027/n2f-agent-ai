package com.softstream.n2f.agent.service;

import com.softstream.n2f.agent.ai.AxelorToolCallbacks;
import com.softstream.n2f.agent.model.ExpenseCreation;
import com.softstream.n2f.agent.model.ExpenseDraft;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class ExpenseLineCreationService {

  private static final Pattern EXPENSE_LINE_ID =
      Pattern.compile("(?is)expenseLineId.{0,20}?[:=]\\s*(\\d+)");
  private static final Pattern NUMBER =
      Pattern.compile("(?i)\"?id\"?\\s*[:=]\\s*(\\d+)");
  private static final Pattern VERSION =
      Pattern.compile("(?is)\"version\"\\s*:\\s*(\\d+)");

  private final AxelorToolCallbacks axelorTools;

  public ExpenseLineCreationService(AxelorToolCallbacks axelorTools) {
    this.axelorTools = axelorTools;
  }

  public ExpenseCreation create(
      ExpenseDraft draft,
      boolean confirm,
      Long employeeId,
      Long expenseProductId,
      Long companyId,
      Long currencyId,
      Long expenseId) {
    return create(draft, confirm, employeeId, expenseProductId, companyId, currencyId, expenseId, null);
  }

  public ExpenseCreation create(
      ExpenseDraft draft,
      boolean confirm,
      Long employeeId,
      Long expenseProductId,
      Long companyId,
      Long currencyId,
      Long expenseId,
      MultipartFile file) {

    List<String> missing = new ArrayList<>();
    if (employeeId == null) missing.add("employeeId");
    if (expenseProductId == null) missing.add("expenseProductId");
    if (draft.expenseDate() == null) missing.add("expenseDate");
    if (draft.totalAmount() == null) missing.add("totalAmount");
    if (confirm && expenseId == null) missing.add("expenseId");
    if (!missing.isEmpty()) {
      return new ExpenseCreation(true, confirm, false, null, expenseId, "missing_parameters",
          "Paramètres indispensables ou justificatif incomplet.", missing);
    }

    Map<String, Object> args = new LinkedHashMap<>();
    args.put("expenseLineType", "general");
    args.put("employeeId", employeeId);
    args.put("expenseDate", draft.expenseDate());
    args.put("expenseProductId", expenseProductId);
    args.put("totalAmount", draft.totalAmount());
    if (draft.taxAmount() != null) args.put("totalTax", draft.taxAmount());
    if (draft.description() != null) args.put("comments", draft.description());
    args.put("confirm", confirm);
    if (companyId != null) args.put("companyId", companyId);

    Long resolvedCurrencyId = currencyId;
    if (resolvedCurrencyId == null && draft.currency() != null) {
      String result = axelorTools.callTool("search_currencies", Map.of("code", draft.currency()));
      resolvedCurrencyId = extractReferenceId(result);
    }
    if (resolvedCurrencyId != null) args.put("currencyId", resolvedCurrencyId);

    if (draft.paymentMethod() != null && !draft.paymentMethod().isBlank()) {
      String result = axelorTools.callTool("search_payment_modes", Map.of("name", draft.paymentMethod()));
      Long paymentModeId = extractReferenceId(result);
      if (paymentModeId != null) args.put("paymentModeId", paymentModeId);
    }

    String previewOrResult = axelorTools.callTool("create_expense_line", args);
    if (!confirm) {
      return new ExpenseCreation(true, false, false, null, expenseId, "preview",
          previewOrResult, List.of());
    }

    Long lineId = extractId(previewOrResult);
    if (lineId == null) {
      return new ExpenseCreation(true, true, false, null, expenseId, "tool_error",
          previewOrResult, List.of());
    }

    if (expenseId != null) {
      String expense = axelorTools.callTool("get_expense", Map.of("id", expenseId));
      Long version = extractVersion(expense);
      if (version == null) {
        return new ExpenseCreation(true, true, true, lineId, expenseId, "created_unattached",
            "Ligne créée, mais la note n'a pas pu être chargée pour l'attacher (version introuvable).", List.of());
      }
      String attachResult;
      try {
        attachResult = axelorTools.callTool("add_expense_lines", Map.of(
            "id", expenseId,
            "expenseLineIdList", List.of(lineId),
            "confirm", true,
            "version", version));
      } catch (RuntimeException e) {
        return new ExpenseCreation(true, true, true, lineId, expenseId, "attachment_failed",
            "Ligne créée, mais l'attachement à la note a échoué : " + e.getMessage(), List.of());
      }
      if (file != null && !file.isEmpty()) {
        try {
          Map<String, Object> attachmentArgs = new LinkedHashMap<>();
          attachmentArgs.put("expenseLineId", lineId);
          attachmentArgs.put("fileName", file.getOriginalFilename());
          attachmentArgs.put("contentBase64", Base64.getEncoder().encodeToString(file.getBytes()));
          String attachmentResult = axelorTools.callTool("add_expense_line_attachment", attachmentArgs);
          return new ExpenseCreation(true, true, true, lineId, expenseId, "attached",
              attachResult + "\nJustificatif attaché : " + attachmentResult, List.of());
        } catch (Exception e) {
          return new ExpenseCreation(true, true, true, lineId, expenseId, "attached_without_receipt",
              attachResult + "\nÉchec pièce jointe : " + e.getMessage(), List.of());
        }
      }
      return new ExpenseCreation(true, true, true, lineId, expenseId, "attached", attachResult, List.of());
    }

    return new ExpenseCreation(true, true, true, lineId, null, "created_unattached",
        previewOrResult, List.of());
  }

  private Long extractId(String text) {
    String source = text == null ? "" : text;
    Matcher expenseLineMatcher = EXPENSE_LINE_ID.matcher(source);
    if (expenseLineMatcher.find()) {
      return Long.valueOf(expenseLineMatcher.group(1));
    }
    Matcher m = NUMBER.matcher(source);
    return m.find() ? Long.valueOf(m.group(1)) : null;
  }

  private Long extractVersion(String text) {
    String source = text == null ? "" : text.replace("\\\"", "\"");
    Matcher m = VERSION.matcher(source);
    return m.find() ? Long.valueOf(m.group(1)) : null;
  }

  private Long extractReferenceId(String text) {
    String source = text == null ? "" : text.replace("\\\"", "\"");
    Matcher m = NUMBER.matcher(source);
    return m.find() ? Long.valueOf(m.group(1)) : null;
  }
}
