package com.softstream.n2f.receipt;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.softstream.n2f.auth.AxelorSession;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/** Appelle l'API interne du serveur MCP (écritures confirmées par l'utilisateur, hors tools du LLM). */
@Component
public class ExpenseWriteClient {

  public record Product(long id, String name) {}

  public record DraftRequest(LocalDate expenseDate, long productId, BigDecimal totalAmount,
                             BigDecimal totalTax, String merchant, String comments) {}

  public record DraftResult(boolean dryRun, Long expenseId, boolean justificationAttached,
                            Map<String, Object> payload, String message) {}

  private final RestClient rest;
  private final ObjectMapper mapper;

  public ExpenseWriteClient(RestClient.Builder builder, ObjectMapper mapper,
                            @Value("${mcp.base-url}") String baseUrl,
                            @Value("${mcp.internal-key}") String internalKey) {
    this.rest = builder.baseUrl(baseUrl).defaultHeader("X-Internal-Key", internalKey).build();
    this.mapper = mapper;
  }

  public List<Product> products(AxelorSession s) {
    try {
      List<Product> res = rest.get().uri("/internal/expense-products")
          .headers(h -> ctx(h, s))
          .retrieve()
          .body(new ParameterizedTypeReference<List<Product>>() {});
      return res == null ? List.of() : res;
    } catch (RestClientResponseException e) {
      throw upstream(e);
    }
  }

  public DraftResult createDraft(AxelorSession s, DraftRequest req, byte[] image, String mime) {
    MultipartBodyBuilder mb = new MultipartBodyBuilder();
    try {
      mb.part("draft", mapper.writeValueAsString(req), MediaType.APPLICATION_JSON);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Sérialisation impossible");
    }
    String ext = "application/pdf".equals(mime) ? "pdf" : "image/png".equals(mime) ? "png" : "image/webp".equals(mime) ? "webp" : "jpg";
    mb.part("file", new ByteArrayResource(image) {
      @Override
      public String getFilename() {
        return "justificatif." + ext;
      }
    }).contentType(MediaType.parseMediaType(mime));

    try {
      return rest.post().uri("/internal/expenses/draft")
          .headers(h -> ctx(h, s))
          .contentType(MediaType.MULTIPART_FORM_DATA)
          .body(mb.build())
          .retrieve()
          .body(DraftResult.class);
    } catch (RestClientResponseException e) {
      throw upstream(e);
    }
  }

  private static void ctx(HttpHeaders h, AxelorSession s) {
    h.add("X-User-Id", String.valueOf(s.userId()));
    h.add("X-Axelor-Session", s.jsessionId());
    h.add("X-Axelor-Csrf", s.csrf() == null ? "" : s.csrf());
  }

  /** 4xx du MCP = donnée refusée (message sûr, écrit par nous) ; le reste = indisponibilité. */
  private ResponseStatusException upstream(RestClientResponseException e) {
    String msg = null;
    try {
      msg = mapper.readTree(e.getResponseBodyAsString()).path("error").asText(null);
    } catch (Exception ignored) {
      // corps non JSON
    }
    if (e.getStatusCode().is4xxClientError()) {
      return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, msg == null ? "Données refusées" : msg);
    }
    return new ResponseStatusException(HttpStatus.BAD_GATEWAY,
        msg == null ? "Création impossible dans Axelor pour le moment" : msg);
  }
}