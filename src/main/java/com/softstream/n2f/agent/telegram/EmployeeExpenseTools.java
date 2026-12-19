package com.softstream.n2f.agent.telegram;

import com.softstream.n2f.agent.config.AgentProperties;
import com.softstream.n2f.agent.service.ReferenceDataService;
import com.softstream.n2f.agent.telegram.ExpenseReportGateway.ExpenseLineSummary;
import com.softstream.n2f.agent.telegram.ExpenseReportGateway.ExpenseSummary;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Outils du bot Telegram. L'identite de l'employe et le chat sont lus dans le ToolContext, rempli par le serveur :
 * le modele ne peut ni les voir ni les modifier, et aucun outil n'accepte un identifiant d'employe en parametre.
 */
@Component
@TelegramEnabled
public class EmployeeExpenseTools {

  public static final String EMPLOYEE_ID = "employeeId";
  public static final String CHAT_ID = "chatId";

  private static final Logger LOG = LoggerFactory.getLogger(EmployeeExpenseTools.class);
  private static final DateTimeFormatter FR = DateTimeFormatter.ofPattern("dd/MM/yyyy");
  private static final int MAX_LIST = 25;
  private static final int MAX_PDFS = 10;
  private static final String NOT_AVAILABLE = "Cette fonction n'est pas encore disponible.";
  private static final String AXELOR_ERROR =
      "Impossible de recuperer ces informations depuis Axelor pour le moment. Veuillez reessayer plus tard.";

  private final ObjectProvider<ExpenseReportGateway> gateway;
  private final ReferenceDataService references;
  private final AgentProperties props;
  private final TelegramClient telegram;

  public EmployeeExpenseTools(
      ObjectProvider<ExpenseReportGateway> gateway,
      ReferenceDataService references,
      AgentProperties props,
      TelegramClient telegram) {
    this.gateway = gateway;
    this.references = references;
    this.props = props;
    this.telegram = telegram;
  }

  @Tool(description = "Liste les types de depense (categories de frais) disponibles dans Axelor.")
  public String listExpenseTypes() {
    List<String> names = null;
    try {
      names = references.expenseProductNames();
    } catch (RuntimeException e) {
      LOG.warn("Types de depense Axelor indisponibles : {}", e.toString());
    }
    if (names == null || names.isEmpty()) {
      names = props.expense().categories();
    }
    return "Types de depense : " + String.join(", ", names);
  }

  @Tool(
      description =
          "Liste les notes de frais de l'employe connecte (jamais celles d'un autre) dont la date est dans la periode."
              + " Renvoie pour chacune : id, reference, date, statut, montant.")
  public String listMyExpenses(
      @ToolParam(description = "Date de debut au format AAAA-MM-JJ") String from,
      @ToolParam(description = "Date de fin incluse au format AAAA-MM-JJ") String to,
      ToolContext toolContext) {
    try {
      ExpenseReportGateway gw = gateway.getIfAvailable();
      if (gw == null) {
        return NOT_AVAILABLE;
      }
      LocalDate[] range = range(from, to);
      List<ExpenseSummary> expenses = gw.findExpenses(ctx(toolContext, EMPLOYEE_ID), range[0], range[1]);
      if (expenses.isEmpty()) {
        return "Aucune note de frais trouvee sur cette periode.";
      }
      StringBuilder sb = new StringBuilder(expenses.size() + " note(s) de frais :\n");
      expenses.stream().limit(MAX_LIST).forEach(e -> sb.append(line(e)).append('\n'));
      if (expenses.size() > MAX_LIST) {
        sb.append("... et ").append(expenses.size() - MAX_LIST).append(" autre(s) non affichee(s).");
      }
      return sb.toString();
    } catch (IllegalArgumentException e) {
      return e.getMessage();
    } catch (RuntimeException e) {
      LOG.error("listMyExpenses a echoue", e);
      return AXELOR_ERROR;
    }
  }

  @Tool(
      description =
          "Envoie dans la conversation Telegram le PDF d'UNE note de frais de l'employe connecte. L'id vient de"
              + " listMyExpenses. Echoue si la note n'appartient pas a l'employe.")
  public String sendMyExpensePdf(
      @ToolParam(description = "Identifiant de la note de frais (champ id de listMyExpenses)") Long expenseId,
      ToolContext toolContext) {
    try {
      ExpenseReportGateway gw = gateway.getIfAvailable();
      if (gw == null) {
        return NOT_AVAILABLE;
      }
      if (expenseId == null) {
        return "Identifiant de note manquant.";
      }
      Optional<ExpenseSummary> expense = gw.findOwnedExpense(ctx(toolContext, EMPLOYEE_ID), expenseId);
      if (expense.isEmpty()) {
        return "Aucune note de frais #" + expenseId + " trouvee pour cet employe.";
      }
      deliver(gw, ctx(toolContext, CHAT_ID), expense.get());
      return "PDF envoye : " + expense.get().reference();
    } catch (RuntimeException e) {
      LOG.error("sendMyExpensePdf a echoue", e);
      return "Le PDF n'a pas pu etre genere ou envoye. Veuillez reessayer plus tard.";
    }
  }

  @Tool(
      description =
          "Envoie dans la conversation Telegram un PDF par note de frais de l'employe connecte sur la periode"
              + " (10 maximum par demande).")
  public String sendMyExpensePdfs(
      @ToolParam(description = "Date de debut au format AAAA-MM-JJ") String from,
      @ToolParam(description = "Date de fin incluse au format AAAA-MM-JJ") String to,
      ToolContext toolContext) {
    try {
      ExpenseReportGateway gw = gateway.getIfAvailable();
      if (gw == null) {
        return NOT_AVAILABLE;
      }
      LocalDate[] range = range(from, to);
      List<ExpenseSummary> expenses = gw.findExpenses(ctx(toolContext, EMPLOYEE_ID), range[0], range[1]);
      if (expenses.isEmpty()) {
        return "Aucune note de frais trouvee sur cette periode.";
      }
      long chatId = ctx(toolContext, CHAT_ID);
      int sent = 0;
      int failed = 0;
      for (ExpenseSummary e : expenses.stream().limit(MAX_PDFS).toList()) {
        try {
          deliver(gw, chatId, e);
          sent++;
        } catch (RuntimeException ex) {
          failed++;
          LOG.error("PDF de la note {} non envoye", e.id(), ex);
        }
      }
      StringBuilder sb = new StringBuilder(sent + " PDF envoye(s) sur " + expenses.size() + " note(s).");
      if (failed > 0) {
        sb.append(' ').append(failed).append(" en echec.");
      }
      if (expenses.size() > MAX_PDFS) {
        sb.append(" Limite de ").append(MAX_PDFS).append(" par demande : preciser une periode plus courte pour le reste.");
      }
      return sb.toString();
    } catch (IllegalArgumentException e) {
      return e.getMessage();
    } catch (RuntimeException e) {
      LOG.error("sendMyExpensePdfs a echoue", e);
      return AXELOR_ERROR;
    }
  }

  @Tool(
      description =
          "Detail des lignes (articles, depenses) d'UNE note de frais de l'employe connecte : date, type de depense,"
              + " montant TTC, TVA, commentaire. L'id vient de listMyExpenses. Echoue si la note n'appartient pas a"
              + " l'employe.")
  public String getMyExpenseLines(
      @ToolParam(description = "Identifiant de la note de frais (champ id de listMyExpenses)") Long expenseId,
      ToolContext toolContext) {
    try {
      ExpenseReportGateway gw = gateway.getIfAvailable();
      if (gw == null) {
        return NOT_AVAILABLE;
      }
      if (expenseId == null) {
        return "Identifiant de note manquant.";
      }
      Optional<List<ExpenseLineSummary>> found = gw.findExpenseLines(ctx(toolContext, EMPLOYEE_ID), expenseId);
      if (found.isEmpty()) {
        return "Aucune note de frais #" + expenseId + " trouvee pour cet employe.";
      }
      List<ExpenseLineSummary> lines = found.get();
      if (lines.isEmpty()) {
        return "Cette note ne contient aucune ligne.";
      }
      StringBuilder sb = new StringBuilder("Note #" + expenseId + " : " + lines.size() + " ligne(s) :\n");
      lines.stream().limit(MAX_LIST).forEach(l -> sb.append(lineDetail(l)).append('\n'));
      if (lines.size() > MAX_LIST) {
        sb.append("... et ").append(lines.size() - MAX_LIST).append(" autre(s) non affichee(s).");
      }
      return sb.toString();
    } catch (RuntimeException e) {
      LOG.error("getMyExpenseLines a echoue", e);
      return AXELOR_ERROR;
    }
  }

  private static String lineDetail(ExpenseLineSummary l) {
    String comment = l.comments() == null || l.comments().isBlank() ? "" : " | " + abbreviate(l.comments(), 200);
    return "%s | %s | TTC %s | TVA %s%s"
        .formatted(
            l.date() == null ? "-" : l.date().format(FR),
            Objects.toString(l.product(), "-"),
            l.totalAmount() == null ? "-" : l.totalAmount().toPlainString(),
            l.taxAmount() == null ? "-" : l.taxAmount().toPlainString(),
            comment);
  }

  private static String abbreviate(String s, int max) {
    String t = s.strip().replaceAll("\\s+", " ");
    return t.length() > max ? t.substring(0, max) + "..." : t;
  }

  private void deliver(ExpenseReportGateway gw, long chatId, ExpenseSummary e) {
    byte[] pdf = gw.renderPdf(e.id());
    String ref = Objects.toString(e.reference(), String.valueOf(e.id())).replaceAll("^#+", "");
    String name = "note-de-frais-" + ref + ".pdf";
    telegram.sendDocument(chatId, name.replaceAll("[^A-Za-z0-9._-]", "_"), pdf, line(e));
  }

  private static String line(ExpenseSummary e) {
    return "#%d | %s | %s | %s | %s %s"
        .formatted(
            e.id(),
            Objects.toString(e.reference(), "-"),
            e.date() == null ? "-" : e.date().format(FR),
            Objects.toString(e.status(), "-"),
            e.totalAmount() == null ? "-" : e.totalAmount().toPlainString(),
            Objects.toString(e.currency(), ""));
  }

  private static LocalDate[] range(String from, String to) {
    LocalDate f;
    LocalDate t;
    try {
      f = LocalDate.parse(from.trim());
      t = LocalDate.parse(to.trim());
    } catch (RuntimeException e) {
      throw new IllegalArgumentException("Dates invalides : utiliser le format AAAA-MM-JJ.");
    }
    if (t.isBefore(f)) {
      throw new IllegalArgumentException("La date de fin precede la date de debut.");
    }
    if (ChronoUnit.DAYS.between(f, t) > 366) {
      throw new IllegalArgumentException("Periode trop longue (366 jours maximum).");
    }
    return new LocalDate[] {f, t};
  }

  private static long ctx(ToolContext toolContext, String key) {
    Object v = toolContext == null ? null : toolContext.getContext().get(key);
    if (v instanceof Number n) {
      return n.longValue();
    }
    throw new IllegalStateException("Contexte d'appel incomplet : " + key);
  }
}
