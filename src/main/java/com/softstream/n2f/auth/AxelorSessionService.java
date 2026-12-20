package com.softstream.n2f.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

/** Valide une session Axelor et la conserve côté serveur (Redis recommandé en production). */
@Service
public class AxelorSessionService {

  private static final Logger log = LoggerFactory.getLogger(AxelorSessionService.class);

  private record Entry(AxelorSession session, Instant expiresAt) {}

  private final RestClient axelor;
  private final String infoPath;
  private final Duration ttl;
  private final Map<String, Entry> store = new ConcurrentHashMap<>();

  public AxelorSessionService(
      RestClient.Builder builder,
      @Value("${axelor.base-url}") String baseUrl,
      @Value("${axelor.info-path:/ws/public/app/info}") String infoPath,
      @Value("${agent.token-ttl-minutes:30}") long ttlMinutes) {
    this.axelor = builder.baseUrl(baseUrl).build();
    this.infoPath = infoPath;
    this.ttl = Duration.ofMinutes(ttlMinutes);
  }

  public Duration ttl() {
    return ttl;
  }

  /** Demande à Axelor si la session est valide et qui est l'utilisateur. */
  @SuppressWarnings("unchecked")
  public AxelorSession validate(String jsessionId, String csrf) {
    try {
      Map<String, Object> info = axelor.get()
          .uri(infoPath)
          .header(HttpHeaders.COOKIE, "JSESSIONID=" + jsessionId)
          .header(HttpHeaders.ACCEPT, "application/json")
          .retrieve()
          .body(Map.class);

      Object u = info == null ? null : info.get("user"); // à vérifier selon la version d'Axelor
      if (!(u instanceof Map<?, ?> user) || user.get("id") == null || user.get("login") == null) {
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session Axelor invalide");
      }
      return new AxelorSession(
          ((Number) user.get("id")).longValue(), String.valueOf(user.get("login")), jsessionId, csrf);
    } catch (ResponseStatusException e) {
      throw e;
    } catch (Exception e) {
      // 401/403, redirection vers la page de login (HTML), indisponibilité...
      log.warn("Validation de session Axelor refusée : {}", e.getClass().getSimpleName());
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session Axelor invalide");
    }
  }

  public void save(String jti, AxelorSession s) {
    Instant now = Instant.now();
    store.values().removeIf(e -> e.expiresAt().isBefore(now)); // purge simple
    store.put(jti, new Entry(s, now.plus(ttl)));
  }

  public AxelorSession get(String jti) {
    Entry e = store.get(jti);
    if (e == null) return null;
    if (e.expiresAt().isBefore(Instant.now())) {
      store.remove(jti);
      return null;
    }
    return e.session();
  }

  public void remove(String jti) {
    store.remove(jti);
  }
}
