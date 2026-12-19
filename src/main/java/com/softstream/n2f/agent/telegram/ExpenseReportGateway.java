package com.softstream.n2f.agent.telegram;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Point d'integration avec Axelor pour les notes de frais d'UN employe et leur PDF BIRT.
 *
 * <p>Contrat de securite : {@code employeeId} vient toujours du serveur (table telegram_link), jamais du modele. Les
 * implementations doivent filtrer sur cet employe cote Axelor ; {@link #findOwnedExpense} doit renvoyer vide si la
 * note n'appartient pas a l'employe, car c'est la verification qui precede toute generation de PDF.
 */
public interface ExpenseReportGateway {

  record ExpenseSummary(
      long id, String reference, LocalDate date, String status, BigDecimal totalAmount, String currency) {}

  record ExpenseLineSummary(
      long id, LocalDate date, String product, BigDecimal totalAmount, BigDecimal taxAmount, String comments) {}

  /** Notes de l'employe dont la date est comprise (bornes incluses) entre from et to. */
  List<ExpenseSummary> findExpenses(long employeeId, LocalDate from, LocalDate to);

  /** La note, uniquement si elle appartient a cet employe. */
  Optional<ExpenseSummary> findOwnedExpense(long employeeId, long expenseId);

  /** Lignes (articles) de la note, uniquement si elle appartient a cet employe ; vide sinon. */
  Optional<List<ExpenseLineSummary>> findExpenseLines(long employeeId, long expenseId);

  /** PDF BIRT genere par Axelor (meme modele que l'application mobile). Appeler apres findOwnedExpense. */
  byte[] renderPdf(long expenseId);
}
