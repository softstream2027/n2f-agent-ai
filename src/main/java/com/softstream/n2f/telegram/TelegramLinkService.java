package com.softstream.n2f.telegram;

import com.softstream.n2f.auth.AxelorSession;
import com.softstream.n2f.auth.AxelorSessionService;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Liaison d'un compte Telegram à une session Axelor SANS jamais demander de mot de passe dans Telegram :
 * 1. l'utilisateur, connecté à Axelor, obtient un code à usage unique (10 min) ;
 * 2. il l'envoie au bot (lien t.me/<bot>?start=CODE) ; le bot rattache le chat à SA session Axelor ;
 * 3. l'agent agit ensuite avec les droits de cet utilisateur, comme dans le navigateur.
 * Un maintien d'activité garde la session ouverte ; la liaison est limitée dans le temps (telegram.link-max-hours).
 * En mémoire : un redémarrage de l'agent ou d'Axelor oblige à relier le compte.
 */
@Service
public class TelegramLinkService {

  private static final Logger log = LoggerFactory.getLogger(TelegramLinkService.class);

  public record Link(AxelorSession session, Instant linkedAt) {}

  private record Code(AxelorSession session, Instant expiresAt) {}

  private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // sans 0/O/1/I
  private static final int CODE_LENGTH = 8;
  private static final int MAX_CODES_PER_USER = 3;

  private final SecureRandom random = new SecureRandom();
  private final AxelorSessionService sessions;
  private final Duration codeTtl;
  private final Duration maxLink;
  private final Map<String, Code> codes = new LinkedHashMap<>(); // ordre d'insertion
  private final Map<Long, Link> links = new ConcurrentHashMap<>();

  @Autowired
  public TelegramLinkService(AxelorSessionService sessions,
                             @Value("${telegram.link-max-hours:24}") long maxHours) {
    this(sessions, maxHours, Duration.ofMinutes(10));
  }

  TelegramLinkService(AxelorSessionService sessions, long maxHours, Duration codeTtl) {
    this.sessions = sessions;
    this.maxLink = Duration.ofHours(maxHours);
    this.codeTtl = codeTtl;
  }

  public Duration codeTtl() {
    return codeTtl;
  }

  /** Crée un code à usage unique pour cette session Axelor (3 codes actifs maximum par utilisateur). */
  public synchronized String createCode(AxelorSession s) {
    purgeCodes();
    long mine = codes.values().stream().filter(c -> c.session().userId() == s.userId()).count();
    while (mine >= MAX_CODES_PER_USER) {
      for (Iterator<Map.Entry<String, Code>> it = codes.entrySet().iterator(); it.hasNext(); ) {
        if (it.next().getValue().session().userId() == s.userId()) {
          it.remove();
          break;
        }
      }
      mine--;
    }
    String code;
    do {
      StringBuilder sb = new StringBuilder(CODE_LENGTH);
      for (int i = 0; i < CODE_LENGTH; i++) sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
      code = sb.toString();
    } while (codes.containsKey(code));
    codes.put(code, new Code(s, Instant.now().plus(codeTtl)));
    return code;
  }

  /** Consomme un code (usage unique) et lie ce chat Telegram à la session correspondante. */
  public synchronized Optional<Link> redeem(String rawCode, long chatId) {
    Code c = codes.remove(normalize(rawCode));
    if (c == null || c.expiresAt().isBefore(Instant.now())) {
      return Optional.empty();
    }
    Link link = new Link(c.session(), Instant.now());
    links.put(chatId, link);
    return Optional.of(link);
  }

  public Optional<Link> get(long chatId) {
    Link l = links.get(chatId);
    if (l == null) return Optional.empty();
    if (lifetimeExceeded(l)) {
      links.remove(chatId);
      return Optional.empty();
    }
    return Optional.of(l);
  }

  public void unlink(long chatId) {
    links.remove(chatId);
  }

  public int linkedCount() {
    return links.size();
  }

  /** Garde les sessions liées ouvertes (l'appel prolonge le délai d'inactivité d'Axelor) et retire les mortes/périmées. */
  @Scheduled(fixedDelayString = "${telegram.keepalive-interval:PT15M}",
      initialDelayString = "${telegram.keepalive-interval:PT15M}")
  public void keepAlive() {
    for (Iterator<Map.Entry<Long, Link>> it = links.entrySet().iterator(); it.hasNext(); ) {
      Link l = it.next().getValue();
      if (lifetimeExceeded(l) || !sessions.isAlive(l.session())) {
        it.remove();
        log.info("Liaison Telegram retirée (session expirée ou durée maximale atteinte)");
      }
    }
  }

  private boolean lifetimeExceeded(Link l) {
    return l.linkedAt().plus(maxLink).isBefore(Instant.now());
  }

  private void purgeCodes() {
    Instant now = Instant.now();
    codes.values().removeIf(c -> c.expiresAt().isBefore(now));
  }

  /** Tolère minuscules, espaces et tirets saisis à la main. */
  static String normalize(String raw) {
    return raw == null ? "" : raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
  }
}
