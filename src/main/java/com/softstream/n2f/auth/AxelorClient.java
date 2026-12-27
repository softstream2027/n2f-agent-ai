package com.softstream.n2f.auth;

import com.softstream.n2f.auth.AxelorSession;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Lecture dans Axelor avec la session de l'utilisateur (API REST de recherche). */
@Component
public class AxelorClient {

  private final RestClient rest;

  public AxelorClient(RestClient.Builder builder, @Value("${axelor.base-url}") String baseUrl) {
    this.rest = builder.clone().baseUrl(baseUrl).build();
  }

  public List<Map<String, Object>> search(AxelorSession s, String model, String domain,
                                          Map<String, ?> context, List<String> fields) {
    String csrf = s.csrf() == null ? "" : s.csrf();
    Map<String, Object> body = Map.of(
        "offset", 0,
        "limit", 1,
        "fields", fields,
        "data", Map.of("_domain", domain, "_domainContext", context));

    Map<String, Object> res = rest.post()
        .uri("/ws/rest/{model}/search", model)
        .header(HttpHeaders.COOKIE, "JSESSIONID=" + s.jsessionId() + "; CSRF-TOKEN=" + csrf)
        .header("X-CSRF-Token", csrf)
        .contentType(MediaType.APPLICATION_JSON)
        .accept(MediaType.APPLICATION_JSON)
        .body(body)
        .retrieve()
        .body(new ParameterizedTypeReference<Map<String, Object>>() {});

    if (res == null || !(res.get("data") instanceof List<?> rows)) return List.of();
    return rows.stream()
        .filter(Map.class::isInstance)
        .map(row -> {
          @SuppressWarnings("unchecked")
          Map<String, Object> m = (Map<String, Object>) row;
          return m;
        })
        .toList();
  }
}
