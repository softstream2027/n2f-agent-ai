package com.softstream.n2f.agent.telegram;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Webhook Telegram. Volontairement hors de /api/ : ApiKeyFilter ne s'y applique pas (Telegram ne sait pas envoyer
 * X-API-Key), l'authentification est donc faite ici par le secret defini a l'appel de setWebhook.
 */
@RestController
@TelegramEnabled
public class TelegramWebhookController {

  static final String SECRET_HEADER = "X-Telegram-Bot-Api-Secret-Token";

  private final TelegramBotService bot;
  private final String secret;

  public TelegramWebhookController(TelegramBotService bot, TelegramProperties props) {
    this.bot = bot;
    this.secret = props.webhookSecret();
  }

  @PostMapping("/telegram/webhook")
  public ResponseEntity<Void> webhook(
      @RequestHeader(value = SECRET_HEADER, required = false) String provided, @RequestBody TelegramUpdate update) {
    if (!same(provided, secret)) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }
    return bot.submit(update)
        ? ResponseEntity.ok().build()
        : ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
  }

  private static boolean same(String a, String b) {
    if (!StringUtils.hasText(a) || !StringUtils.hasText(b)) {
      return false;
    }
    return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
  }
}
