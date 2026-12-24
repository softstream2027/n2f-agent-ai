package com.softstream.n2f.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Client minimal de l'API Bot Telegram.
 * ATTENTION : le jeton du bot est dans l'URL des requêtes. Les messages d'exception de RestClient contiennent cette URL :
 * on ne journalise donc JAMAIS un message d'exception ici, seulement le nom de la classe.
 */
@Component
@ConditionalOnProperty(name = "telegram.enabled", havingValue = "true")
public class TelegramApi {

  private static final Logger log = LoggerFactory.getLogger(TelegramApi.class);
  private static final Pattern FILE_PATH = Pattern.compile("[A-Za-z0-9_./-]+");

  private final RestClient api;
  private final RestClient files;

  public TelegramApi(RestClient.Builder builder, @Value("${telegram.bot-token:}") String token) {
    if (token == null || token.isBlank()) {
      throw new IllegalStateException("telegram.bot-token est obligatoire quand telegram.enabled=true");
    }
    this.api = builder.clone().baseUrl("https://api.telegram.org/bot" + token).build();
    this.files = builder.clone().baseUrl("https://api.telegram.org/file/bot" + token).build();
  }

  /** Envoi au mieux : un échec est journalisé mais ne casse pas le traitement. */
  public void sendMessage(long chatId, String text, Object replyMarkup) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("chat_id", chatId);
    body.put("text", text);
    body.put("disable_web_page_preview", true);
    if (replyMarkup != null) body.put("reply_markup", replyMarkup);
    post("/sendMessage", body);
  }

  public void answerCallback(String callbackId, String text) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("callback_query_id", callbackId);
    if (text != null) body.put("text", text);
    post("/answerCallbackQuery", body);
  }

  /** Retire les boutons d'un message (évite les doubles clics). */
  public void clearKeyboard(long chatId, long messageId) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("chat_id", chatId);
    body.put("message_id", messageId);
    body.put("reply_markup", Map.of("inline_keyboard", List.of()));
    post("/editMessageReplyMarkup", body);
  }

  /** Télécharge un fichier envoyé au bot (20 Mo maximum côté Telegram) ; lève une exception si trop gros ou introuvable. */
  public byte[] downloadFile(String fileId, long maxBytes) {
    JsonNode res = api.get().uri("/getFile?file_id={id}", fileId).retrieve().body(JsonNode.class);
    JsonNode result = res == null ? null : res.path("result");
    String path = result == null ? null : result.path("file_path").asText(null);
    long size = result == null ? 0 : result.path("file_size").asLong(0);
    if (path == null || !FILE_PATH.matcher(path).matches()) {
      throw new IllegalStateException("Fichier Telegram introuvable");
    }
    if (size > maxBytes) {
      throw new IllegalArgumentException("Fichier trop volumineux");
    }
    byte[] bytes = files.get().uri("/" + path).retrieve().body(byte[].class);
    if (bytes == null || bytes.length == 0 || bytes.length > maxBytes) {
      throw new IllegalStateException("Fichier Telegram invalide");
    }
    return bytes;
  }

  /** Déclare l'URL du webhook ; Telegram renverra le secret dans l'en-tête X-Telegram-Bot-Api-Secret-Token. */
  public void setWebhook(String url, String secret) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("url", url);
    body.put("secret_token", secret);
    body.put("allowed_updates", List.of("message", "callback_query"));
    api.post().uri("/setWebhook").contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity();
  }

  private void post(String method, Map<String, Object> body) {
    try {
      api.post().uri(method).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity();
    } catch (RestClientException e) {
      log.warn("Telegram {} a échoué : {}", method, e.getClass().getSimpleName());
    }
  }
}
