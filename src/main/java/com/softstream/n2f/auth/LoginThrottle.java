package com.softstream.n2f.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Limite les tentatives de connexion : par (adresse IP, identifiant) et par adresse IP, sur 10 minutes. */
@Component
public class LoginThrottle {

  private static final Duration WINDOW = Duration.ofMinutes(10);

  private final int perUser;
  private final int perIp;
  private final Map<String, Deque<Instant>> hits = new ConcurrentHashMap<>();

  public LoginThrottle() {
    this(5, 30);
  }

  LoginThrottle(int perUser, int perIp) {
    this.perUser = perUser;
    this.perIp = perIp;
  }

  public boolean tryAcquire(String ip, String username) {
    return hit("u:" + ip + "|" + username.toLowerCase(Locale.ROOT), perUser) && hit("i:" + ip, perIp);
  }

  /** Une connexion réussie remet à zéro le compteur de cet utilisateur. */
  public void success(String ip, String username) {
    hits.remove("u:" + ip + "|" + username.toLowerCase(Locale.ROOT));
  }

  private boolean hit(String key, int max) {
    Instant now = Instant.now();
    if (hits.size() > 10_000) {
      hits.values().removeIf(q -> {
        synchronized (q) {
          return q.isEmpty() || q.peekLast().isBefore(now.minus(WINDOW));
        }
      });
    }
    Deque<Instant> q = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
    synchronized (q) {
      while (!q.isEmpty() && q.peekFirst().isBefore(now.minus(WINDOW))) q.pollFirst();
      if (q.size() >= max) return false;
      q.addLast(now);
      return true;
    }
  }
}
