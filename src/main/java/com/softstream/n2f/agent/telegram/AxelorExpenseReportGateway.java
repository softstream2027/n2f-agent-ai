package com.softstream.n2f.agent.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.softstream.n2f.agent.ai.AxelorToolCallbacks;
import com.softstream.n2f.agent.config.AgentProperties;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Notes de frais d'un employe via le serveur MCP Axelor. search_expenses n'a pas de filtre de date : on cherche les
 * LIGNES de la periode (search_expense_lines), on remonte a leurs notes, puis on relit chaque note (get_expense).
 * Une note est donc retenue si elle a au moins une ligne datee dans la periode.
 */
@Component
@TelegramEnabled
public class AxelorExpenseReportGateway implements ExpenseReportGateway {

  private static final Logger LOG = LoggerFactory.getLogger(AxelorExpenseReportGateway.class);
  private static final int PAGE = 100;
  private static final int MAX_LINE_PAGES = 20;
  private static final int MAX_EXPENSES = 50;

  private final AxelorToolCallbacks tools;
  private final String defaultCurrency;

  public AxelorExpenseReportGateway(AxelorToolCallbacks tools, AgentProperties props) {
    this.tools = tools;
    this.defaultCurrency = props.expense().defaultCurrency();
  }

  @Override
  public List<ExpenseSummary> findExpenses(long employeeId, LocalDate from, LocalDate to) {
    Set<Long> expenseIds = new LinkedHashSet<>();
    int offset = 0;
    for (int page = 0; page < MAX_LINE_PAGES; page++) {
      Map<String, Object> args = new LinkedHashMap<>();
      args.put("employeeId", employeeId);
      args.put("from", from.toString());
      args.put("to", to.toString());
      args.put("limit", PAGE);
      args.put("offset", offset);
      JsonNode root = McpJson.unwrap(tools.callTool("search_expense_lines", args));
      JsonNode data = root.path("data");
      if (!data.isArray() || data.size() == 0) {
        break;
      }
      for (JsonNode line : data) {
        long parent = parentId(line);
        if (parent != 0) {
          expenseIds.add(parent);
        }
      }
      offset += data.size();
      if (data.size() < PAGE || offset >= root.path("total").asInt(offset)) {
        break;
      }
    }
    List<ExpenseSummary> result = new ArrayList<>();
    for (Long id : expenseIds.stream().limit(MAX_EXPENSES).toList()) {
      loadOwned(employeeId, id).ifPresent(result::add);
    }
    if (expenseIds.size() > MAX_EXPENSES) {
      LOG.warn("Employe {} : {} notes sur la periode, seules {} sont lues", employeeId, expenseIds.size(), MAX_EXPENSES);
    }
    result.sort(
        Comparator.comparing(ExpenseSummary::date, Comparator.nullsLast(Comparator.<LocalDate>naturalOrder()))
            .thenComparingLong(ExpenseSummary::id));
    return result;
  }

  @Override
  public Optional<ExpenseSummary> findOwnedExpense(long employeeId, long expenseId) {
    return loadOwned(employeeId, expenseId);
  }

  @Override
  public byte[] renderPdf(long expenseId) {
    JsonNode root = McpJson.unwrap(tools.callTool("print_expense", Map.<String, Object>of("expenseId", expenseId)));
    String b64 = root.path("contentBase64").asText("");
    if (b64.isBlank()) {
      throw new IllegalStateException("PDF absent de la reponse MCP pour la note " + expenseId);
    }
    return Base64.getDecoder().decode(b64);
  }

  /** Relit la note et ne la renvoie que si elle appartient bien a l'employe (controle cote Axelor, pas cote modele). */
  private Optional<JsonNode> loadOwnedRoot(long employeeId, long expenseId) {
    JsonNode root;
    try {
      root = McpJson.unwrap(tools.callTool("get_expense", Map.<String, Object>of("id", expenseId)));
    } catch (RuntimeException e) {
      String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
      if (msg.contains("introuvable")) {
        return Optional.empty();
      }
      throw e;
    }
    JsonNode expense = root.path("expense");
    if (expense.path("employee").path("id").asLong(0) != employeeId) {
      return Optional.empty();
    }
    return Optional.of(root);
  }

  private Optional<ExpenseSummary> loadOwned(long employeeId, long expenseId) {
    return loadOwnedRoot(employeeId, expenseId).map(this::summary);
  }

  @Override
  public Optional<List<ExpenseLineSummary>> findExpenseLines(long employeeId, long expenseId) {
    return loadOwnedRoot(employeeId, expenseId)
        .map(
            root -> {
              List<ExpenseLineSummary> lines = new ArrayList<>();
              for (JsonNode l : root.path("lines")) {
                lines.add(
                    new ExpenseLineSummary(
                        l.path("id").asLong(),
                        parseDate(l.path("expenseDate").asText("")),
                        label(l.path("expenseProduct")),
                        amount(l.path("totalAmount")),
                        amount(l.path("totalTax")),
                        l.path("comments").asText("")));
              }
              lines.sort(
                  Comparator.comparing(
                          ExpenseLineSummary::date, Comparator.nullsLast(Comparator.<LocalDate>naturalOrder()))
                      .thenComparingLong(ExpenseLineSummary::id));
              return lines;
            });
  }

  /** Nom lisible d'une reference Axelor (le champ nom depend du modele : name, fullName ou code). */
  private static String label(JsonNode ref) {
    for (String field : List.of("name", "fullName", "code")) {
      String v = ref.path(field).asText("");
      if (!v.isBlank()) {
        return v;
      }
    }
    long id = ref.path("id").asLong(0);
    return id == 0 ? "-" : "article #" + id;
  }

  private ExpenseSummary summary(JsonNode root) {
    JsonNode e = root.path("expense");
    long id = e.path("id").asLong(root.path("id").asLong());
    String seq = e.path("expenseSeq").asText("");
    LocalDate date = null;
    for (JsonNode line : root.path("lines")) {
      LocalDate d = parseDate(line.path("expenseDate").asText(""));
      if (d != null && (date == null || d.isBefore(date))) {
        date = d;
      }
    }
    JsonNode cur = e.path("currency");
    String currency = cur.path("code").asText(cur.path("name").asText(""));
    return new ExpenseSummary(
        id,
        seq.isBlank() ? "note-" + id : seq,
        date,
        statusLabel(e.path("statusSelect").asInt(0)),
        amount(e.path("inTaxTotal")),
        currency.isBlank() ? defaultCurrency : currency);
  }

  private static long parentId(JsonNode line) {
    for (String field : List.of("expense", "generalExpense", "kilometricExpense")) {
      long id = line.path(field).path("id").asLong(0);
      if (id != 0) {
        return id;
      }
    }
    return 0;
  }

  private static LocalDate parseDate(String s) {
    try {
      return s.isBlank() ? null : LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
    } catch (DateTimeParseException e) {
      return null;
    }
  }

  private static BigDecimal amount(JsonNode n) {
    try {
      return n.isMissingNode() || n.isNull() ? BigDecimal.ZERO : new BigDecimal(n.asText("0"));
    } catch (NumberFormatException e) {
      return BigDecimal.ZERO;
    }
  }

  private static String statusLabel(int s) {
    return switch (s) {
      case 1 -> "Brouillon";
      case 2 -> "Confirmee";
      case 3 -> "Validee";
      case 4 -> "Remboursee";
      case 5 -> "Refusee";
      case 6 -> "Annulee";
      default -> "Statut " + s;
    };
  }
}
