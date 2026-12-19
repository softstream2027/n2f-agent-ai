package com.softstream.n2f.agent.telegram;

import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/** Configuration du bot (prefixe "agent.telegram"). Construite uniquement quand Telegram est active. */
@ConfigurationProperties(prefix = "agent.telegram")
public record TelegramProperties(
    String botToken, String webhookSecret, String apiBaseUrl, Integer maxMessagesPerMinute) {

  /** Contrainte de Telegram sur secret_token : 1 a 256 caracteres parmi A-Z a-z 0-9 _ - ; on exige 16 minimum. */
  private static final Pattern SECRET = Pattern.compile("[A-Za-z0-9_-]{16,256}");

  public TelegramProperties {
    if (!StringUtils.hasText(botToken)) {
      throw new IllegalStateException(
          "agent.telegram.bot-token (TELEGRAM_BOT_TOKEN) est obligatoire quand Telegram est active.");
    }
    botToken = botToken.trim();
    if (webhookSecret == null || !SECRET.matcher(webhookSecret.trim()).matches()) {
      throw new IllegalStateException(
          "agent.telegram.webhook-secret (TELEGRAM_WEBHOOK_SECRET) est obligatoire : 16 a 256 caracteres parmi A-Z a-z 0-9 _ -.");
    }
    webhookSecret = webhookSecret.trim();
    apiBaseUrl =
        StringUtils.hasText(apiBaseUrl) ? apiBaseUrl.trim().replaceAll("/+$", "") : "https://api.telegram.org";
    maxMessagesPerMinute = maxMessagesPerMinute == null || maxMessagesPerMinute < 1 ? 10 : maxMessagesPerMinute;
  }
}
