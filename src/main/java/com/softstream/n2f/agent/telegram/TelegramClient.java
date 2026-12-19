package com.softstream.n2f.agent.telegram;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Appels sortants vers l'API Bot de Telegram (sendMessage, sendChatAction, sendDocument). */
@Component
@TelegramEnabled
public class TelegramClient {

  private static final Logger LOG = LoggerFactory.getLogger(TelegramClient.class);
  /** Telegram limite un message a 4096 caracteres ; marge de securite. */
  private static final int CHUNK = 4000;

  private final RestClient http;
  private final String token;

  public TelegramClient(TelegramProperties props) {
    this.token = props.botToken();
    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(Duration.ofSeconds(5));
    factory.setReadTimeout(Duration.ofSeconds(30));
    this.http = RestClient.builder().baseUrl(props.apiBaseUrl() + "/bot" + token).requestFactory(factory).build();
  }

  /** Texte brut (pas de parse_mode : aucun risque de rejet a cause d'un caractere Markdown). */
  public void sendMessage(long chatId, String text) {
    for (String part : split(text)) {
      Map<String, Object> body = new HashMap<>();
      body.put("chat_id", chatId);
      body.put("text", part);
      body.put("disable_web_page_preview", true);
      post("sendMessage", body);
    }
  }

  /** Indicateur "ecrit..." ; un echec n'est jamais bloquant. */
  public void sendChatAction(long chatId, String action) {
    try {
      post("sendChatAction", Map.of("chat_id", chatId, "action", action));
    } catch (RuntimeException e) {
      LOG.debug("sendChatAction ignore : {}", e.getMessage());
    }
  }

  public void sendDocument(long chatId, String filename, byte[] data, String caption) {
    MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
    form.add("chat_id", String.valueOf(chatId));
    if (caption != null && !caption.isBlank()) {
      form.add("caption", caption.length() > 1000 ? caption.substring(0, 1000) : caption);
    }
    form.add(
        "document",
        new ByteArrayResource(data) {
          @Override
          public String getFilename() {
            return filename;
          }
        });
    try {
      http.post().uri("/sendDocument").contentType(MediaType.MULTIPART_FORM_DATA).body(form).retrieve().toBodilessEntity();
    } catch (RestClientException e) {
      throw failure("sendDocument", e);
    }
  }

  private void post(String method, Object body) {
    try {
      http.post().uri("/" + method).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity();
    } catch (RestClientException e) {
      throw failure(method, e);
    }
  }

  /**
   * Le message d'une exception reseau contient l'URL complete, donc le jeton du bot. On le masque et on ne chaine PAS
   * la cause d'origine, sinon la trace complete le ferait reapparaitre dans les logs.
   */
  private IllegalStateException failure(String method, RestClientException e) {
    String detail = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : " : " + e.getMessage());
    return new IllegalStateException("Appel Telegram '" + method + "' echoue : " + detail.replace(token, "***"));
  }

  static List<String> split(String text) {
    String t = text == null || text.isBlank() ? "(reponse vide)" : text.strip();
    List<String> parts = new ArrayList<>();
    while (t.length() > CHUNK) {
      int cut = t.lastIndexOf('\n', CHUNK);
      if (cut < CHUNK / 2) {
        cut = CHUNK;
      }
      parts.add(t.substring(0, cut).strip());
      t = t.substring(cut).strip();
    }
    if (!t.isEmpty()) {
      parts.add(t);
    }
    return parts;
  }
}
