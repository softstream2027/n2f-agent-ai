package com.softstream.n2f.agent.service;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * Rapproche un libellé lu par l'IA (« Restaurant », « Carte bancaire », « CB »...) d'un enregistrement Axelor (type de
 * frais, mode de paiement). Insensible aux accents et à la casse, comparaison par mots entiers.
 *
 * <p>Priorité : égalité exacte (5) > le libellé voulu figure dans le candidat, ou l'inverse (4) > synonyme égal (3) >
 * synonyme contenu (2). Si plusieurs candidats ne sont départagés que par des synonymes, le résultat est ambigu : on
 * renvoie null plutôt que de deviner (l'utilisateur choisit). Aucune dépendance à Axelor.
 */
public final class ReceiptMatcher {

  private ReceiptMatcher() {}

  private static final int SYNONYM_ONLY = 3; // scores <= 3 = synonymes seulement

  private static final List<List<String>> CATEGORY_GROUPS =
      List.of(
          List.of("repas", "restaurant", "resto", "restauration", "meal", "dejeuner", "diner", "cafe", "food", "boisson"),
          List.of("hotel", "hebergement", "nuitee", "logement", "lodging", "airbnb"),
          List.of("transport", "taxi", "train", "sncf", "avion", "vol", "billet", "flight", "uber", "bus", "metro"),
          List.of("carburant", "essence", "gasoil", "gazole", "diesel", "fuel"),
          List.of("parking", "peage", "stationnement", "toll"),
          List.of("telephone", "mobile", "internet", "telecom"),
          List.of("fourniture", "fournitures", "papeterie", "materiel", "office"));
  // Pas de groupe « autre / divers » pour les types de frais : « autres » apparaît dans des noms de produits sans
  // rapport (ex. « Hôtel ( ou autres hébergements) ») et donnerait des faux positifs.

  private static final List<List<String>> PAYMENT_GROUPS =
      List.of(
          List.of("carte", "carte bancaire", "cb", "visa", "mastercard", "amex", "card", "credit card", "debit", "bancaire"),
          List.of("espece", "especes", "cash", "liquide"),
          List.of("cheque", "check"),
          List.of("virement", "transfer", "wire"),
          List.of("prelevement", "sepa", "direct debit"),
          List.of("autre", "autres", "divers", "other"));

  public static <T> T matchCategory(String wanted, List<T> candidates, Function<T, String> label) {
    return best(wanted, candidates, label, CATEGORY_GROUPS);
  }

  public static <T> T matchPayment(String wanted, List<T> candidates, Function<T, String> label) {
    return best(wanted, candidates, label, PAYMENT_GROUPS);
  }

  // ------------------------------------------------------------------

  static <T> T best(String wanted, List<T> candidates, Function<T, String> label, List<List<String>> groups) {
    String w = normalize(wanted);
    if (w.isEmpty() || candidates == null || candidates.isEmpty()) {
      return null;
    }

    Set<String> synonyms = new HashSet<>();
    for (List<String> group : groups) {
      for (String term : group) {
        if (w.equals(term) || containsWord(w, term)) {
          synonyms.addAll(group);
          break;
        }
      }
    }
    synonyms.remove(w);

    T bestItem = null;
    int bestScore = 0;
    int bestLength = Integer.MAX_VALUE;
    int ties = 0;
    for (T candidate : candidates) {
      String l = normalize(label.apply(candidate));
      if (l.isEmpty()) {
        continue;
      }
      int score = score(w, l, synonyms);
      if (score == 0) {
        continue;
      }
      if (score > bestScore) {
        bestItem = candidate;
        bestScore = score;
        bestLength = l.length();
        ties = 1;
      } else if (score == bestScore) {
        ties++;
        if (l.length() < bestLength) { // à score égal : le libellé le plus court (le plus précis)
          bestItem = candidate;
          bestLength = l.length();
        }
      }
    }
    return bestScore <= SYNONYM_ONLY && ties > 1 ? null : bestItem;
  }

  private static int score(String w, String l, Set<String> synonyms) {
    if (l.equals(w)) {
      return 5;
    }
    if (containsWord(l, w) || containsWord(w, l)) {
      return 4;
    }
    int score = 0;
    for (String key : synonyms) {
      if (l.equals(key)) {
        score = Math.max(score, 3);
      } else if (containsWord(l, key)) {
        score = Math.max(score, 2);
      }
    }
    return score;
  }

  public static String normalize(String s) {
    if (s == null) {
      return "";
    }
    return Normalizer.normalize(s, Normalizer.Form.NFD)
        .replaceAll("\\p{M}+", "")
        .toLowerCase(Locale.ROOT)
        .replaceAll("[^a-z0-9]+", " ")
        .trim();
  }

  private static boolean containsWord(String text, String word) {
    return !word.isEmpty() && (" " + text + " ").contains(" " + word + " ");
  }
}
