package com.softstream.n2f.receipt;

import com.softstream.n2f.auth.AxelorSession;
import com.softstream.n2f.auth.AxelorSessionService;
import com.softstream.n2f.chat.RateLimiter;
import com.softstream.n2f.receipt.ExpenseWriteClient.DraftResult;
import com.softstream.n2f.receipt.ReceiptService.ConfirmRequest;
import com.softstream.n2f.receipt.ReceiptService.ScanResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** API HTTP (widget web et application mobile) ; la logique est dans ReceiptService. */
@RestController
public class ReceiptController {

  private final AxelorSessionService sessions;
  private final RateLimiter limiter;
  private final ReceiptService receipts;

  public ReceiptController(AxelorSessionService sessions, RateLimiter limiter, ReceiptService receipts) {
    this.sessions = sessions;
    this.limiter = limiter;
    this.receipts = receipts;
  }

  @PostMapping(path = "/api/receipts/scan", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ScanResponse scan(@RequestPart("file") MultipartFile file, @AuthenticationPrincipal Jwt jwt) {
    AxelorSession s = requireSession(jwt);
    if (!limiter.tryAcquire(s.userId())) {
      throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Trop de requêtes");
    }
    try {
      return receipts.scan(s, file.getBytes());
    } catch (IOException e) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Fichier illisible");
    }
  }

  @PostMapping("/api/receipts/{scanId}/confirm")
  public DraftResult confirm(@PathVariable String scanId, @Valid @RequestBody ConfirmRequest req,
                             @AuthenticationPrincipal Jwt jwt) {
    return receipts.confirm(requireSession(jwt), scanId, req);
  }

  @DeleteMapping("/api/receipts/{scanId}")
  public Map<String, String> cancel(@PathVariable String scanId, @AuthenticationPrincipal Jwt jwt) {
    receipts.cancel(requireSession(jwt), scanId);
    return Map.of("status", "ok");
  }

  private AxelorSession requireSession(Jwt jwt) {
    AxelorSession s = sessions.get(jwt.getId());
    if (s == null) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session expirée, reconnectez-vous");
    }
    return s;
  }
}
