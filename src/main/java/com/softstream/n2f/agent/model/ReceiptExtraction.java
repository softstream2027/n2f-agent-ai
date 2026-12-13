package com.softstream.n2f.agent.model;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.math.BigDecimal;
import java.util.List;

/** Sortie brute du modele de vision (schema JSON impose via la sortie structuree). */
public record ReceiptExtraction(
    @JsonPropertyDescription("Date du justificatif au format AAAA-MM-JJ, ou null") String expenseDate,
    @JsonPropertyDescription("Nom du commercant ou fournisseur, ou null") String merchantName,
    @JsonPropertyDescription("Ville du commercant, ou null") String merchantCity,
    @JsonPropertyDescription("Categorie, exactement une des valeurs autorisees, ou null") String category,
    @JsonPropertyDescription("Code devise ISO 4217, ou null si illisible") String currency,
    @JsonPropertyDescription("Montant total TTC paye, ou null") BigDecimal totalAmount,
    @JsonPropertyDescription("Montant total de TVA, ou null") BigDecimal taxAmount,
    @JsonPropertyDescription("Montant HT, ou null") BigDecimal untaxedAmount,
    @JsonPropertyDescription("Taux de TVA en pourcentage, ou null") BigDecimal taxRate,
    @JsonPropertyDescription("Moyen de paiement lu sur le justificatif, ou null") String paymentMethod,
    @JsonPropertyDescription("Numero de facture ou de ticket, ou null") String invoiceNumber,
    @JsonPropertyDescription("Description courte de la depense, ou null") String description,
    @JsonPropertyDescription("Confiance globale entre 0 et 1") Double confidence,
    @JsonPropertyDescription("Ecarts avec la politique fournie, liste vide sinon") List<String> policyWarnings) {}
