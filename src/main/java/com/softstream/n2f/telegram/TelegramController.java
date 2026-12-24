package com.softstream.n2f.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.softstream.n2f.auth.AxelorSession;
import com.softstream.n2f.auth.AxelorSessionService;
import com.softstream.n2f.chat.RateLimiter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@ConditionalOnProperty(name = "telegram.enabled", havingValue = "true")
public class TelegramController {

  private final TelegramBot bot;
  private final TelegramLinkService links;
  private final AxelorSessionService sessions;
  private final RateLimiter limiter;
  private final byte[] secret;
  private final String botUsername;

  public TelegramController(TelegramBot bot, TelegramLinkService links, AxelorSessionService sessions,
                            RateLimiter limiter,
                            @Value("${telegram.webhook-secret:}") String secret,
                            @Value("${telegram.bot-username:}") String botUsername) {
    if (secret == null || secret.isBlank()) {
      throw new IllegalStateException("telegram.webhook-secret est obligatoire quand telegram.enabled=true");
    }
    this.bot = bot;
    this.links = links;
    this.sessions = sessions;
    this.limiter = limiter;
    this.secret = secret.getBytes(StandardCharsets.UTF_8);
    this.botUsername = botUsername == null ? "" : botUsername.trim().replaceFirst("^@", "");
  }

  /** Appelé par Telegram. Public, mais seul celui qui connaît le secret du webhook est accepté. */
  @PostMapping("/telegram/webhook")
  public ResponseEntity<Void> webhook(
      @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String token,
      @RequestBody JsonNode update) {
    if (token == null || !MessageDigest.isEqual(secret, token.getBytes(StandardCharsets.UTF_8))) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }
    bot.submit(update);
    return ResponseEntity.ok().build();
  }

  /** Utilisateur connecté (web ou mobile) : code à usage unique + lien profond vers le bot. */
  @PostMapping("/api/telegram/link-code")
  public Map<String, Object> linkCode(@AuthenticationPrincipal Jwt jwt) {
    AxelorSession s = sessions.get(jwt.getId());
    if (s == null) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session expirée, reconnectez-vous");
    }
    if (!limiter.tryAcquire(s.userId())) {
      throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Trop de requêtes");
    }
    String code = links.createCode(s);
    Map<String, Object> res = new LinkedHashMap<>();
    res.put("code", code);
    res.put("link", botUsername.isEmpty() ? null : "https://t.me/" + botUsername + "?start=" + code);
    res.put("expiresIn", links.codeTtl().toSeconds());
    return res;
  }
}
