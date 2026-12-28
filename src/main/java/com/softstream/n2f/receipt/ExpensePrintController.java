package com.softstream.n2f.receipt;

import com.fasterxml.jackson.databind.JsonNode;
import com.softstream.n2f.auth.AxelorClient;
import com.softstream.n2f.auth.AxelorSession;
import com.softstream.n2f.auth.AxelorSessionService;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

/** PDF (BIRT) d'une note de frais, produit par Axelor avec la session de l'utilisateur. */
@RestController
public class ExpensePrintController {

  private static final String MODEL = "com.axelor.apps.hr.db.Expense";

  private final AxelorSessionService sessions;
  private final AxelorClient axelor;
  private final RestClient rest;
  private final String baseUrl;
  private final String action;

  public ExpensePrintController(AxelorSessionService sessions, AxelorClient axelor, RestClient.Builder builder,
      @Value("${axelor.base-url}") String baseUrl,
      @Value("${AXELOR_EXPENSE_PRINT_ACTION:action-method-print-template}") String action) {
    this.sessions = sessions;
    this.axelor = axelor;
    this.rest = builder.clone().build();
    this.baseUrl = baseUrl;
    this.action = action;
  }

  @GetMapping("/api/expenses/{id}/print")
  public ResponseEntity<byte[]> print(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
    AxelorSession s = jwt == null ? null : sessions.get(jwt.getId());
    if (s == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);

    // Contrôle d'accès : uniquement les notes de l'utilisateur connecté.
    if (axelor.search(s, MODEL, "self.id = :id AND self.employee.user.id = :uid",
        Map.of("id", id, "uid", s.userId()), List.of("id")).isEmpty()) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    String csrf = s.csrf() == null ? "" : s.csrf();
    String cookie = "JSESSIONID=" + s.jsessionId() + "; CSRF-TOKEN=" + csrf;

    JsonNode res = rest.post()
        .uri(URI.create(baseUrl + "/ws/action"))
        .header(HttpHeaders.COOKIE, cookie)
        .header("X-CSRF-Token", csrf)
        .contentType(MediaType.APPLICATION_JSON)
        .accept(MediaType.APPLICATION_JSON)
        .body(Map.of("action", action, "model", MODEL,
            "data", Map.of("context", Map.of("_model", MODEL, "id", id))))
        .retrieve()
        .body(JsonNode.class);

    String link = findFileLink(res);
    if (link == null) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "PDF indisponible");

    URI file = UriComponentsBuilder.fromUriString(baseUrl + "/" + link.replaceFirst("^/", ""))
        .build(link.contains("%"))
        .toUri();
    byte[] pdf = rest.get().uri(file).header(HttpHeaders.COOKIE, cookie).retrieve().body(byte[].class);
    if (pdf == null || pdf.length < 4 || !new String(pdf, 0, 4, StandardCharsets.US_ASCII).equals("%PDF")) {
      throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "PDF indisponible");
    }

    return ResponseEntity.ok()
        .contentType(MediaType.APPLICATION_PDF)
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"note-de-frais-" + id + ".pdf\"")
        .body(pdf);
  }

  /** Le lien du fichier est placé différemment selon la version d'Axelor : on le cherche dans la réponse. */
  private static String findFileLink(JsonNode node) {
    if (node == null) return null;
    if (node.isTextual()) return node.asText().contains("ws/files/") ? node.asText() : null;
    for (JsonNode child : node) {
      String found = findFileLink(child);
      if (found != null) return found;
    }
    return null;
  }
}
