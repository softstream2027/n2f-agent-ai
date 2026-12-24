package com.softstream.n2f.monitor;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;

/**
 * Suivi des appels aux fournisseurs LLM : cause des échecs (surcharge, limite de débit, quota épuisé, clé, modèle...),
 * tokens consommés, quota restant quand le fournisseur l'indique (en-têtes x-ratelimit-* de Groq).
 * Les compteurs sont en mémoire, par fournisseur/modèle, remis à zéro à minuit (heure du serveur) et au redémarrage.
 * Gemini n'expose pas son quota restant dans ses réponses : le quota officiel est visible dans Google AI Studio.
 */
@Component
public class LlmMonitor {

  private static final Logger log = LoggerFactory.getLogger(LlmMonitor.class);

  public enum Category {
    OVERLOAD, RATE_LIMIT, QUOTA_EXHAUSTED, AUTH, MODEL_NOT_FOUND, BAD_REQUEST, SERVER_ERROR, TIMEOUT, UNPARSABLE, OTHER
  }

  public record Failure(Category category, Integer status, String detail, String retryIn) {}

  private static final Pattern STATUS = Pattern.compile("^\\s*(?:HTTP\\s+)?(\\d{3})\\s*-", Pattern.CASE_INSENSITIVE);
  // Groq : "... on tokens per day (TPD): Limit 100000, Used 99912, Requested 4563. Please try again in 4m30s."
  private static final Pattern GROQ_LIMIT = Pattern.compile(
      "(?i)on (requests|tokens) per (second|minute|hour|day) \\((\\w+)\\):\\s*Limit (\\d+),\\s*Used (\\d+),\\s*Requested (\\d+)");
  private static final Pattern TRY_AGAIN = Pattern.compile("(?i)try again in ((?:\\d+(?:\\.\\d+)?(?:ms|h|m|s))+)");
  // Gemini : détails google.rpc (QuotaFailure.quotaId, RetryInfo.retryDelay)
  private static final Pattern RETRY_DELAY = Pattern.compile("\"retryDelay\"\\s*:\\s*\"([^\"]+)\"");
  private static final Pattern QUOTA_ID = Pattern.compile("\"quotaId\"\\s*:\\s*\"([^\"]+)\"");
  private static final Pattern MESSAGE = Pattern.compile("\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

  static final class Stats {
    private LocalDate day = LocalDate.now();
    private long calls, ok, tokensIn, tokensOut;
    private final EnumMap<Category, Long> failures = new EnumMap<>(Category.class);

    private void roll() {
      LocalDate today = LocalDate.now();
      if (!today.equals(day)) {
        day = today;
        calls = ok = tokensIn = tokensOut = 0;
        failures.clear();
      }
    }

    synchronized void success(long in, long out) {
      roll();
      calls++;
      ok++;
      tokensIn += in;
      tokensOut += out;
    }

    synchronized void failure(Category c) {
      roll();
      calls++;
      failures.merge(c, 1L, Long::sum);
    }

    synchronized long calls() {
      roll();
      return calls;
    }

    synchronized String line() {
      roll();
      return calls + " appel(s), " + ok + " OK, " + (calls - ok) + " échec(s)"
          + (failures.isEmpty() ? "" : " " + failures)
          + ", tokens " + (tokensIn + tokensOut) + " (entrée " + tokensIn + " / sortie " + tokensOut + ")";
    }
  }

  private final boolean logSuccess;
  private final Map<String, Stats> stats = new ConcurrentHashMap<>();
  private final Map<String, String> quota = new ConcurrentHashMap<>();
  private final Map<String, String> retryAfter = new ConcurrentHashMap<>();

  public LlmMonitor(@Value("${llm.monitor.log-success:true}") boolean logSuccess) {
    this.logSuccess = logSuccess;
  }

  // ---------- enregistrement ----------

  public void recordSuccess(String provider, String model, Usage usage) {
    Number in = usage == null ? null : usage.getPromptTokens();
    Number out = usage == null ? null : usage.getCompletionTokens();
    recordSuccess(provider, model, in == null ? 0 : in.longValue(), out == null ? 0 : out.longValue());
  }

  public void recordSuccess(String provider, String model, long tokensIn, long tokensOut) {
    String key = key(provider, model);
    Stats st = stats.computeIfAbsent(key, k -> new Stats());
    st.success(tokensIn, tokensOut);
    if (logSuccess) {
      log.info("LLM {} OK : tokens entrée {}, sortie {}{} | aujourd'hui : {}",
          key, tokensIn, tokensOut, quotaSuffix(provider), st.line());
    }
  }

  public void recordFailure(String provider, String model, Throwable e) {
    Failure f = classify(e);
    String key = key(provider, model);
    Stats st = stats.computeIfAbsent(key, k -> new Stats());
    st.failure(f.category());
    String retry = f.retryIn() != null ? f.retryIn()
        : retryAfter.get(provider) == null ? null : retryAfter.get(provider) + "s";
    log.warn("LLM {} ÉCHEC [{}]{} : {}{}{} | aujourd'hui : {}",
        key, f.category(), f.status() == null ? "" : " HTTP " + f.status(), f.detail(),
        retry == null ? "" : " — réessayer dans " + retry, quotaSuffix(provider), st.line());
  }

  /** Lit les en-têtes de quota renvoyés par le fournisseur (Groq : x-ratelimit-*, retry-after). */
  public void observeHeaders(String provider, int status, HttpHeaders h) {
    String remReq = h.getFirst("x-ratelimit-remaining-requests");
    String limReq = h.getFirst("x-ratelimit-limit-requests");
    String resetReq = h.getFirst("x-ratelimit-reset-requests");
    String remTok = h.getFirst("x-ratelimit-remaining-tokens");
    String limTok = h.getFirst("x-ratelimit-limit-tokens");
    String resetTok = h.getFirst("x-ratelimit-reset-tokens");
    if (remReq != null || remTok != null) {
      StringBuilder sb = new StringBuilder();
      if (remReq != null) {
        sb.append("requêtes restantes ").append(remReq).append(limReq != null ? "/" + limReq : "")
            .append(resetReq != null ? " (reset " + resetReq + ")" : "");
      }
      if (remTok != null) {
        if (sb.length() > 0) sb.append(", ");
        sb.append("tokens restants ").append(remTok).append(limTok != null ? "/" + limTok : "")
            .append(resetTok != null ? " (reset " + resetTok + ")" : "");
      }
      quota.put(provider, sb.toString());
    }
    String ra = h.getFirst("retry-after");
    if (ra != null) retryAfter.put(provider, ra);
    else if (status < 400) retryAfter.remove(provider);
  }

  // ---------- bilan périodique ----------

  public List<String> summary() {
    List<String> out = new ArrayList<>();
    stats.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
      if (e.getValue().calls() > 0) {
        String provider = e.getKey().substring(0, e.getKey().indexOf('/'));
        out.add("Bilan LLM " + e.getKey() + " : " + e.getValue().line() + quotaSuffix(provider));
      }
    });
    return out;
  }

  @Scheduled(fixedRateString = "${llm.monitor.summary-interval:PT30M}",
      initialDelayString = "${llm.monitor.summary-interval:PT30M}")
  public void logSummary() {
    summary().forEach(log::info);
  }

  String quotaLine(String provider) {
    return quota.get(provider);
  }

  private String quotaSuffix(String provider) {
    String q = quota.get(provider);
    return q == null ? "" : " | quota " + provider + " : " + q;
  }

  private static String key(String provider, String model) {
    return provider + "/" + (model == null || model.isBlank() ? "?" : model);
  }

  // ---------- fournisseur d'après l'URL ----------

  public static String providerOfHost(String host) {
    if (host == null) return null;
    String h = host.toLowerCase(Locale.ROOT);
    if (h.endsWith("groq.com")) return "groq";
    if (h.endsWith("googleapis.com")) return "gemini";
    if (h.endsWith("openai.com")) return "openai";
    return null;
  }

  public static String providerOfUrl(String url) {
    try {
      String p = providerOfHost(URI.create(url).getHost());
      return p == null ? "llm" : p;
    } catch (RuntimeException e) {
      return "llm";
    }
  }

  // ---------- classification des erreurs ----------

  static Failure classify(Throwable e) {
    if (isTimeout(e)) {
      return new Failure(Category.TIMEOUT, null, "délai de réponse dépassé", null);
    }
    String msg = e.getMessage() == null ? "" : e.getMessage();
    if (e instanceof IllegalStateException
        && (msg.startsWith("Aucun JSON") || msg.equals("JSON invalide") || msg.equals("Réponse vide"))) {
      return new Failure(Category.UNPARSABLE, null, "réponse du modèle illisible (" + msg + ")", null);
    }

    Integer status = statusOf(e, msg);
    String low = msg.toLowerCase(Locale.ROOT);
    String detail = firstMessage(msg);
    String retry = null;
    boolean daily = false;

    Matcher g = GROQ_LIMIT.matcher(msg);
    if (g.find()) {
      String period = g.group(2).toLowerCase(Locale.ROOT);
      daily = period.equals("day");
      detail = String.format("%s par %s (%s) : limite %s, utilisés %s, demandés %s",
          g.group(1).equalsIgnoreCase("tokens") ? "tokens" : "requêtes", frenchPeriod(period),
          g.group(3), g.group(4), g.group(5), g.group(6));
    }
    Matcher qid = QUOTA_ID.matcher(msg);
    if (qid.find()) {
      String id = qid.group(1);
      daily = daily || id.toLowerCase(Locale.ROOT).contains("perday");
      detail = "quota " + id + " — " + detail;
    }
    Matcher rd = RETRY_DELAY.matcher(msg);
    if (rd.find()) retry = rd.group(1);
    Matcher tr = TRY_AGAIN.matcher(msg);
    if (retry == null && tr.find()) retry = tr.group(1);
    if (!daily && low.contains("exceeded your current quota")
        && !low.contains("perminute") && !low.contains("per minute")) {
      daily = true;
    }

    boolean overload = (status != null && status == 503) || low.contains("high demand")
        || low.contains("overloaded") || low.contains("over capacity") || low.contains("\"unavailable\"");
    Category c;
    if (overload) {
      c = Category.OVERLOAD;
    } else if ((status != null && status == 429) || low.contains("resource_exhausted")
        || low.contains("rate limit reached") || low.contains("rate_limit_exceeded")) {
      c = daily ? Category.QUOTA_EXHAUSTED : Category.RATE_LIMIT;
    } else if (status != null && (status == 401 || status == 403)) {
      c = Category.AUTH;
    } else if (status != null && status == 404) {
      c = Category.MODEL_NOT_FOUND;
    } else if (status != null && (status == 400 || status == 413 || status == 422)) {
      c = Category.BAD_REQUEST;
    } else if (status != null && status >= 500) {
      c = Category.SERVER_ERROR;
    } else {
      c = Category.OTHER;
    }
    return new Failure(c, status, detail, retry);
  }

  private static Integer statusOf(Throwable e, String msg) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof RestClientResponseException r) return r.getStatusCode().value();
    }
    Matcher m = STATUS.matcher(msg);
    return m.find() ? Integer.valueOf(m.group(1)) : null;
  }

  private static boolean isTimeout(Throwable e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof SocketTimeoutException || t instanceof java.net.http.HttpTimeoutException
          || t instanceof TimeoutException) {
        return true;
      }
    }
    return false;
  }

  private static String firstMessage(String msg) {
    Matcher m = MESSAGE.matcher(msg);
    String s = m.find() ? m.group(1).replace("\\n", " ").replace("\\\"", "\"") : msg;
    s = sanitize(s);
    return s.length() > 240 ? s.substring(0, 240) + "…" : s;
  }

  /** Retire les identifiants d'organisation/projet et les retours à la ligne : jamais de clé dans ces messages. */
  static String sanitize(String s) {
    return s.replaceAll("org_[A-Za-z0-9]+", "org_…")
        .replaceAll("projects/\\d+", "projects/…")
        .replaceAll("\\s+", " ")
        .trim();
  }

  private static String frenchPeriod(String p) {
    return switch (p) {
      case "day" -> "jour";
      case "hour" -> "heure";
      case "second" -> "seconde";
      default -> "minute";
    };
  }
}
