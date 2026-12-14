package com.softstream.n2f.agent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.softstream.n2f.agent.config.AgentProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

@Service
public class AxelorAttachmentService {

  private static final String EXPENSE_LINE_MODEL = "com.axelor.apps.hr.db.ExpenseLine";

  private final AgentProperties.Axelor config;
  private final ObjectMapper objectMapper;
  private final HttpClient http;

  public AxelorAttachmentService(AgentProperties props, ObjectMapper objectMapper) {
    this.config = props.axelor();
    this.objectMapper = objectMapper;
    this.http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
  }

  public String attachExpenseLine(long lineId, MultipartFile file) {
    if (!StringUtils.hasText(config.baseUrl()) || !StringUtils.hasText(config.username())
        || !StringUtils.hasText(config.password())) {
      throw new IllegalStateException("Configuration Axelor de piece jointe absente.");
    }
    try {
      Session session = login();
      byte[] bytes = file.getBytes();
      String fileId = UUID.randomUUID().toString();

      HttpRequest upload = HttpRequest.newBuilder(uri("/ws/files/upload"))
          .header("Cookie", session.cookie())
          .header("X-File-Id", fileId)
          .header("X-File-Name", StringUtils.hasText(file.getOriginalFilename())
              ? file.getOriginalFilename() : "justificatif.bin")
          .header("X-File-Type", file.getContentType() == null
              ? "application/octet-stream" : file.getContentType().toLowerCase(Locale.ROOT))
          .header("X-File-Size", String.valueOf(bytes.length))
          .header("X-File-Offset", "0")
          .header("Content-Type", "application/octet-stream")
          .header("X-CSRF-Token", session.csrfToken())
          .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
          .build();
      HttpResponse<String> uploaded = http.send(upload, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      if (uploaded.statusCode() >= 300) {
        throw new IllegalStateException("Téléversement Axelor refusé (HTTP " + uploaded.statusCode() + ").");
      }

      Long metaFileId = findMetaFileId(uploaded.body());
      if (metaFileId == null) {
        throw new IllegalStateException("MetaFile Axelor introuvable dans la réponse de téléversement.");
      }

      String body = objectMapper.writeValueAsString(java.util.Map.of("records", List.of(java.util.Map.of("id", metaFileId))));
      HttpRequest attach = HttpRequest.newBuilder(uri("/ws/dms/attachments/" + EXPENSE_LINE_MODEL + "/" + lineId))
          .header("Cookie", session.cookie())
          .header("X-CSRF-Token", session.csrfToken())
          .header("Content-Type", "application/json")
          .header("Accept", "application/json")
          .PUT(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
          .build();
      HttpResponse<String> attached = http.send(attach, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      if (attached.statusCode() >= 300) {
        throw new IllegalStateException("Attachement Axelor refusé (HTTP " + attached.statusCode() + ").");
      }
      return attached.body();
    } catch (IllegalStateException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Échec du téléversement Axelor : " + e.getMessage(), e);
    }
  }

  private Session login() throws Exception {
    String body = objectMapper.writeValueAsString(java.util.Map.of(
        "username", config.username(), "password", config.password()));
    HttpRequest request = HttpRequest.newBuilder(uri("/callback"))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
        .build();
    HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    if (response.statusCode() >= 300) {
      throw new IllegalStateException("Connexion Axelor refusée (HTTP " + response.statusCode() + ").");
    }

    List<String> cookieHeaders = response.headers().allValues("set-cookie");
    List<String> cookies = new ArrayList<>();
    String csrf = null;
    for (String header : cookieHeaders) {
      String pair = header.split(";", 2)[0];
      cookies.add(pair);
      if (pair.startsWith("CSRF-TOKEN=")) {
        csrf = pair.substring("CSRF-TOKEN=".length());
      }
    }
    if (cookies.stream().noneMatch(c -> c.startsWith("JSESSIONID="))) {
      throw new IllegalStateException("Connexion Axelor: JSESSIONID absent.");
    }
    return new Session(String.join("; ", cookies), csrf == null ? "" : csrf);
  }

  private Long findMetaFileId(String responseBody) throws Exception {
    JsonNode root = objectMapper.readTree(responseBody);
    return findId(root);
  }

  private Long findId(JsonNode node) {
    if (node == null) return null;
    if (node.isArray()) {
      for (JsonNode child : node) {
        Long id = findId(child);
        if (id != null) return id;
      }
    }
    if (node.isObject()) {
      JsonNode id = node.get("id");
      if (id != null && id.isIntegralNumber()) return id.longValue();
      var fields = node.fields();
      while (fields.hasNext()) {
        Long found = findId(fields.next().getValue());
        if (found != null) return found;
      }
    }
    return null;
  }

  private URI uri(String path) {
    return URI.create(config.baseUrl().replaceAll("/$", "") + path);
  }

  private record Session(String cookie, String csrfToken) {}
}
