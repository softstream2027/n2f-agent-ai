package com.softstream.n2f.agent.service;

import com.softstream.n2f.agent.config.AgentProperties;
import com.softstream.n2f.agent.model.ExpenseDraft;
import com.softstream.n2f.agent.model.ReceiptExtraction;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Controles deterministes appliques apres le LLM : on ne fait jamais confiance a la sortie brute. */
@Component
public class ExpenseDraftValidator {

  private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");
  private static final BigDecimal TOLERANCE = new BigDecimal("0.02");

  private final List<String> categories;
  private final String defaultCurrency;

  public ExpenseDraftValidator(AgentProperties props) {
    this.categories = props.expense().categories();
    this.defaultCurrency = props.expense().defaultCurrency();
  }

  public ExpenseDraft validate(ReceiptExtraction in) {
    return validate(in, categories);
  }

  /** @param allowedCategories valeurs autorisees (types de frais Axelor, ou configuration par defaut) */
  public ExpenseDraft validate(ReceiptExtraction in, List<String> allowedCategories) {
    List<String> warnings = new ArrayList<>();
    List<String> missing = new ArrayList<>();

    String date = cleanDate(in.expenseDate(), warnings);
    String category = cleanCategory(in.category(), allowedCategories, warnings);
    String currency = cleanCurrency(in.currency(), warnings);
    BigDecimal total = positive(in.totalAmount());
    BigDecimal tax = nonNegative(in.taxAmount());
    BigDecimal untaxed = nonNegative(in.untaxedAmount());

    if (total != null && tax != null && untaxed != null
        && untaxed.add(tax).subtract(total).abs().compareTo(TOLERANCE) > 0) {
      warnings.add("HT + TVA ne correspond pas au total TTC : verifiez les montants.");
    }
    if (date == null) {
      missing.add("expenseDate");
    }
    if (total == null) {
      missing.add("totalAmount");
    }
    if (!StringUtils.hasText(in.merchantName())) {
      missing.add("merchantName");
    }
    if (category == null) {
      missing.add("category");
    }

    Double confidence = in.confidence() == null ? null : Math.max(0d, Math.min(1d, in.confidence()));
    List<String> policy = in.policyWarnings() == null ? List.of() : in.policyWarnings().stream().filter(StringUtils::hasText).toList();

    return new ExpenseDraft(
        date, trim(in.merchantName()), trim(in.merchantCity()), category, currency, total, tax, untaxed,
        nonNegative(in.taxRate()), trim(in.paymentMethod()), trim(in.invoiceNumber()), trim(in.description()),
        confidence, missing, warnings, policy);
  }

  private String cleanDate(String raw, List<String> warnings) {
    if (!StringUtils.hasText(raw)) {
      return null;
    }
    try {
      LocalDate d = LocalDate.parse(raw.trim());
      if (d.isAfter(LocalDate.now().plusDays(1))) {
        warnings.add("La date lue est dans le futur : verifiez-la.");
        return null;
      }
      return d.toString();
    } catch (DateTimeParseException e) {
      warnings.add("Date illisible : '" + raw + "'.");
      return null;
    }
  }

  private String cleanCategory(String raw, List<String> allowed, List<String> warnings) {
    if (!StringUtils.hasText(raw)) {
      return null;
    }
    String wanted = raw.trim();
    String exact = allowed.stream().filter(c -> c.equalsIgnoreCase(wanted)).findFirst().orElse(null);
    if (exact != null) {
      return exact;
    }
    // Le modele a abrege un nom long (ex. "Hotel" pour "Hotel ( ou autres hebergements)") : rapprochement tolerant.
    String near = ReceiptMatcher.matchCategory(wanted, allowed, c -> c);
    if (near != null) {
      return near;
    }
    warnings.add("Categorie '" + raw + "' inconnue : choisissez-la manuellement.");
    return null;
  }

  private String cleanCurrency(String raw, List<String> warnings) {
    String c = raw == null ? "" : raw.trim().toUpperCase();
    if (CURRENCY.matcher(c).matches()) {
      return c;
    }
    warnings.add("Devise non lisible : " + defaultCurrency + " supposee.");
    return defaultCurrency;
  }

  private static BigDecimal positive(BigDecimal v) {
    return v != null && v.signum() > 0 ? v : null;
  }

  private static BigDecimal nonNegative(BigDecimal v) {
    return v != null && v.signum() >= 0 ? v : null;
  }

  private static String trim(String s) {
    return StringUtils.hasText(s) ? s.trim() : null;
  }
}