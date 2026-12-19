package com.softstream.n2f.agent.telegram;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Sous-ensemble de l'objet Update de Telegram : seul ce dont le bot a besoin. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TelegramUpdate(@JsonProperty("update_id") long updateId, Message message) {

  @JsonIgnoreProperties(ignoreUnknown = true)
  public record Message(@JsonProperty("message_id") long messageId, User from, Chat chat, String text) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  public record User(long id, @JsonProperty("is_bot") boolean isBot) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  public record Chat(long id, String type) {}
}
