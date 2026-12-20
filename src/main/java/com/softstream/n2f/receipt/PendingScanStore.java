package com.softstream.n2f.receipt;

import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Justificatifs analysés en attente de confirmation. En mémoire, borné (5 par utilisateur, TTL court).
 * Les octets de l'image ne quittent jamais l'agent tant que l'utilisateur n'a pas confirmé.
 */
@Component
public class PendingScanStore {

  static final int MAX_PER_USER = 5;

  public record Pending(long userId, byte[] image, String mime, Instant expiresAt) {}

  private final Duration ttl;
  private final Map<String, Pending> store = new LinkedHashMap<>(); // ordre d'insertion

  public PendingScanStore(@Value("${receipt.ttl-minutes:15}") long ttlMinutes) {
    this.ttl = Duration.ofMinutes(ttlMinutes);
  }

  public Duration ttl() {
    return ttl;
  }

  public synchronized String put(long userId, byte[] image, String mime) {
    purgeExpired();
    // Au-delà de la limite, on évince les plus anciens de CET utilisateur
    while (countFor(userId) >= MAX_PER_USER) {
      for (Iterator<Map.Entry<String, Pending>> it = store.entrySet().iterator(); it.hasNext(); ) {
        if (it.next().getValue().userId() == userId) {
          it.remove();
          break;
        }
      }
    }
    String id = UUID.randomUUID().toString();
    store.put(id, new Pending(userId, image, mime, Instant.now().plus(ttl)));
    return id;
  }

  /** Retire et retourne le scan s'il appartient à l'utilisateur et n'est pas expiré (usage unique). */
  public synchronized Optional<Pending> take(String scanId, long userId) {
    Pending p = store.get(scanId);
    if (p == null || p.userId() != userId || p.expiresAt().isBefore(Instant.now())) {
      return Optional.empty();
    }
    store.remove(scanId);
    return Optional.of(p);
  }

  /** Remet un scan après un échec d'écriture, pour permettre de réessayer sans rescanner. */
  public synchronized void restore(String scanId, Pending p) {
    store.put(scanId, p);
  }

  public synchronized boolean discard(String scanId, long userId) {
    Pending p = store.get(scanId);
    if (p == null || p.userId() != userId) return false;
    store.remove(scanId);
    return true;
  }

  private void purgeExpired() {
    Instant now = Instant.now();
    store.values().removeIf(p -> p.expiresAt().isBefore(now));
  }

  private long countFor(long userId) {
    return store.values().stream().filter(p -> p.userId() == userId).count();
  }
}
