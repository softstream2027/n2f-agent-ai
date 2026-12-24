package com.softstream.n2f.telegram;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Déclare le webhook auprès de Telegram au démarrage (si TELEGRAM_WEBHOOK_URL est renseigné). */
@Component
@ConditionalOnProperty(name = "telegram.enabled", havingValue = "true")
public class TelegramWebhookRegistrar implements ApplicationRunner {

  private static final Logger log = LoggerFactory.getLogger(TelegramWebhookRegistrar.class);

  private final TelegramApi api;
  private final String url;
  private final String secret;

  public TelegramWebhookRegistrar(TelegramApi api,
                                  @Value("${telegram.webhook-url:}") String url,
                                  @Value("${telegram.webhook-secret:}") String secret) {
    this.api = api;
    this.url = url;
    this.secret = secret;
  }

  @Override
  public void run(ApplicationArguments args) {
    if (url == null || url.isBlank()) {
      log.info("TELEGRAM_WEBHOOK_URL vide : le webhook n'est pas enregistré automatiquement");
      return;
    }
    try {
      api.setWebhook(url, secret);
      log.info("Webhook Telegram enregistré");
    } catch (RuntimeException e) {
      // Classe seulement : le message d'exception contiendrait l'URL de l'API avec le jeton du bot
      log.warn("Enregistrement du webhook Telegram impossible : {}", e.getClass().getSimpleName());
    }
  }
}
