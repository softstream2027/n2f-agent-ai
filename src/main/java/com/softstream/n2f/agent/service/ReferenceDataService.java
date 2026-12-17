package com.softstream.n2f.agent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.softstream.n2f.agent.ai.AxelorToolCallbacks;
import com.softstream.n2f.agent.model.ExpenseDraft;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Source unique des references Axelor (types de frais, modes de paiement, devises) : lues via les outils MCP, mises en
 * cache quelques minutes. Sert a (1) donner au modele la vraie liste des types de frais et (2) renvoyer aux clients
 * des identifiants deja resolus : Axelor et le mobile n'ont plus de rapprochement a faire.
 */
@Service
public class ReferenceDataService {

  public record Ref(Long id, String code, String name) {}

  private record Cached(List<Ref> refs, Instant loadedAt) {}

  private static final Logger LOG = LoggerFactory.getLogger(ReferenceDataService.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final Duration TTL = Duration.ofMinutes(5);
  private static final int LIMIT = 200;

  private final AxelorToolCallbacks axelorTools;
  private final Map<String, Cached> cache = new ConcurrentHashMap<>();
  private final Map<String, Long> currencyIds = new ConcurrentHashMap<>();

  public ReferenceDataService(AxelorToolCallbacks axelorTools) {
    this.axelorTools = axelorTools;
  }

  public List<Ref> expenseProducts() {
    return cached("search_expense_products");
  }

  public List<Ref> paymentModes() {
    return cached("search_payment_modes");
  }

  /** Noms des types de frais Axelor ; liste vide si Axelor est injoignable (le code retombe sur la configuration). */
  public List<String> expenseProductNames() {
    return expenseProducts().stream().map(Ref::name).filter(StringUtils::hasText).distinct().toList();
  }

  /** Ajoute au brouillon les identifiants Axelor (type de frais, mode de paiement, devise) et les avertissements. */
  public ExpenseDraft enrich(ExpenseDraft draft) {
    List<String> warnings = new ArrayList<>(draft.validationWarnings() == null ? List.of() : draft.validationWarnings());

    Ref product = null;
    if (StringUtils.hasText(draft.category())) {
      product = resolve(draft.category(), expenseProducts(), true);
      if (product == null && !expenseProducts().isEmpty()) {
        warnings.add("Type de frais '" + draft.category() + "' introuvable dans Axelor : choisissez-le manuellement.");
      }
    }

    Ref payment = null;
    if (StringUtils.hasText(draft.paymentMethod())) {
      payment = resolve(draft.paymentMethod(), paymentModes(), false);
      if (payment == null && !paymentModes().isEmpty()) {
        warnings.add("Mode de paiement '" + draft.paymentMethod() + "' introuvable dans Axelor : choisissez-le manuellement.");
      }
    }

    return draft.withReferences(
        product == null ? null : product.id(),
        product == null ? null : product.name(),
        payment == null ? null : payment.id(),
        payment == null ? null : payment.name(),
        currencyId(draft.currency()),
        warnings);
  }

  // ------------------------------------------------------------------

  /** Egalite exacte (nom ou code) d'abord, puis rapprochement tolerant (accents, synonymes, mots entiers). */
  private Ref resolve(String wanted, List<Ref> refs, boolean category) {
    String w = wanted.trim();
    for (Ref r : refs) {
      if (w.equalsIgnoreCase(r.name()) || w.equalsIgnoreCase(r.code())) {
        return r;
      }
    }
    Function<Ref, String> label = r -> r.name() + " " + r.code();
    return category
        ? ReceiptMatcher.matchCategory(w, refs, label)
        : ReceiptMatcher.matchPayment(w, refs, label);
  }

  private Long currencyId(String code) {
    if (!StringUtils.hasText(code)) {
      return null;
    }
    String key = code.trim().toUpperCase();
    Long known = currencyIds.get(key);
    if (known != null) {
      return known;
    }
    try {
      List<Ref> found = parse(axelorTools.callTool("search_currencies", Map.<String, Object>of("code", key)));
      Long id =
          found.stream().filter(r -> key.equalsIgnoreCase(r.code())).map(Ref::id).findFirst()
              .orElse(found.isEmpty() ? null : found.get(0).id());
      if (id != null) {
        currencyIds.put(key, id);
      }
      return id;
    } catch (RuntimeException e) {
      LOG.warn("Devise {} : recherche MCP impossible : {}", key, e.toString());
      return null;
    }
  }

  private List<Ref> cached(String tool) {
    Cached current = cache.get(tool);
    if (current != null && current.loadedAt().plus(TTL).isAfter(Instant.now())) {
      return current.refs();
    }
    try {
      String raw = axelorTools.callTool(tool, Map.<String, Object>of("name", "", "limit", LIMIT));
      List<Ref> refs = parse(raw);
      if (!refs.isEmpty()) {
        cache.put(tool, new Cached(refs, Instant.now()));
        LOG.info("{} : {} reference(s) chargee(s)", tool, refs.size());
        return refs;
      }
      LOG.warn("{} : aucune reference exploitable. Debut de la reponse : {}", tool, abbreviate(raw));
    } catch (RuntimeException e) {
      LOG.warn("{} : appel MCP impossible : {}", tool, e.toString());
    }
    return current != null ? current.refs() : List.of();
  }

  /** Lit le tableau JSON [{id, code, name}, ...] contenu dans la reponse texte de l'outil MCP. */
  static List<Ref> parse(String text) {
    if (!StringUtils.hasText(text)) {
      return List.of();
    }
    String s = text.replace("\\\"", "\"");
    int start = s.indexOf('[');
    int end = s.lastIndexOf(']');
    if (start < 0 || end <= start) {
      return List.of();
    }
    try {
      JsonNode array = MAPPER.readTree(s.substring(start, end + 1));
      List<Ref> refs = new ArrayList<>();
      for (JsonNode n : array) {
        long id = n.path("id").asLong(0);
        if (id > 0) {
          refs.add(new Ref(id, n.path("code").asText(""), n.path("name").asText("")));
        }
      }
      return refs;
    } catch (IOException e) {
      return List.of();
    }
  }

  private static String abbreviate(String s) {
    if (s == null) return "";
    return s.length() > 300 ? s.substring(0, 300) + "..." : s;
  }
}
