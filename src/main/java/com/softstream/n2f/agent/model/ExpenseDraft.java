package com.softstream.n2f.agent.model;

import java.math.BigDecimal;
import java.util.List;

/**
 * Brouillon de ligne de note de frais renvoye aux clients (Axelor, application mobile). L'agent ne cree jamais rien
 * dans Axelor : l'utilisateur relit, corrige puis valide dans l'ecran de saisie.
 *
 * <p>Les champs {@code expenseProductId}, {@code paymentModeId} et {@code currencyId} sont les identifiants Axelor deja
 * resolus par l'agent (null si non reconnus) : les clients n'ont aucun rapprochement a faire.
 */
public record ExpenseDraft(
    String expenseDate,
    String merchantName,
    String merchantCity,
    String category,
    String currency,
    BigDecimal totalAmount,
    BigDecimal taxAmount,
    BigDecimal untaxedAmount,
    BigDecimal taxRate,
    String paymentMethod,
    String invoiceNumber,
    String description,
    Double confidence,
    List<String> missingFields,
    List<String> validationWarnings,
    List<String> policyWarnings,
    Long expenseProductId,
    String expenseProductName,
    Long paymentModeId,
    String paymentModeName,
    Long currencyId) {

  /** Constructeur historique : sans references Axelor. */
  public ExpenseDraft(
      String expenseDate,
      String merchantName,
      String merchantCity,
      String category,
      String currency,
      BigDecimal totalAmount,
      BigDecimal taxAmount,
      BigDecimal untaxedAmount,
      BigDecimal taxRate,
      String paymentMethod,
      String invoiceNumber,
      String description,
      Double confidence,
      List<String> missingFields,
      List<String> validationWarnings,
      List<String> policyWarnings) {
    this(expenseDate, merchantName, merchantCity, category, currency, totalAmount, taxAmount, untaxedAmount, taxRate,
        paymentMethod, invoiceNumber, description, confidence, missingFields, validationWarnings, policyWarnings,
        null, null, null, null, null);
  }

  /** Copie avec les references Axelor resolues et la liste d'avertissements complétée. */
  public ExpenseDraft withReferences(
      Long productId, String productName, Long paymentId, String paymentName, Long currencyId, List<String> warnings) {
    return new ExpenseDraft(expenseDate, merchantName, merchantCity, category, currency, totalAmount, taxAmount,
        untaxedAmount, taxRate, paymentMethod, invoiceNumber, description, confidence, missingFields, warnings,
        policyWarnings, productId, productName, paymentId, paymentName, currencyId);
  }
}