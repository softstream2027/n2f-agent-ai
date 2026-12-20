package com.softstream.n2f.chat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Fenêtre glissante par utilisateur : protège le coût LLM et les appels vers Axelor. */
@Component
public class RateLimiter {

  private final int max;
  private final Duration window;
  private final Map<Long, Deque<Instant>> hits = new ConcurrentHashMap<>();

  public RateLimiter(@Value("${agent.rate-limit.max-per-minute:20}") int max) {
    this.max = max;
    this.window = Duration.ofMinutes(1);
  }

  public boolean tryAcquire(long userId) {
    Instant now = Instant.now();
    Deque<Instant> q = hits.computeIfAbsent(userId, k -> new ArrayDeque<>());
    synchronized (q) {
      while (!q.isEmpty() && q.peekFirst().isBefore(now.minus(window))) q.pollFirst();
      if (q.size() >= max) return false;
      q.addLast(now);
      return true;
    }
  }
}
