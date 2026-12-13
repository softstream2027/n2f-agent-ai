package com.softstream.n2f.agent.model;

import java.math.BigDecimal;
import java.util.List;

/**
 * Brouillon de ligne de note de frais renvoye a l'application mobile. L'agent ne cree jamais rien dans Axelor :
 * l'utilisateur relit, corrige puis valide dans l'ecran de saisie.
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
    List<String> policyWarnings) {}
