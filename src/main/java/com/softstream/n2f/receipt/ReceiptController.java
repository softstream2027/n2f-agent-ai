package com.softstream.n2f.receipt;

import com.softstream.n2f.auth.AxelorSession;
import com.softstream.n2f.auth.AxelorSessionService;
import com.softstream.n2f.chat.RateLimiter;
import com.softstream.n2f.receipt.ExpenseWriteClient.DraftRequest;
import com.softstream.n2f.receipt.ExpenseWriteClient.DraftResult;
import com.softstream.n2f.receipt.ExpenseWriteClient.Product;
import com.softstream.n2f.receipt.ReceiptExtractor.Extraction;
import com.softstream.n2f.receipt.ReceiptExtractor.ReceiptForm;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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

/**
 * Flux : scan (analyse, rien n'est écrit) -> l'utilisateur relit et corrige -> confirm (écriture du brouillon).
 * L'écriture n'est jamais décidée par le LLM.
 */
@RestController
public class ReceiptController {

  private static final Logger log = LoggerFactory.getLogger(ReceiptController.class);
  private static final Pattern UUID = Pattern.compile("[0-9a-fA-F-]{36}");

  public record ScanResponse(String scanId, ReceiptForm data, List<Product> products,
                             List<String> warnings, long expiresInSeconds) {}

  public record ConfirmRequest(
      @NotNull LocalDate date,
      @NotNull @DecimalMin("0.01") @DecimalMax("100000") BigDecimal totalInclTax,
      @DecimalMin("0") @DecimalMax("100000") BigDecimal taxAmount,
      @NotNull @Positive Long productId,
      @Size(max = 120) String merchant,
      @Size(max = 300) String description) {}

  private final AxelorSessionService sessions;
  private final RateLimiter limiter;
  private final ReceiptExtractor extractor;
  private final ExpenseWriteClient writer;
  private final PendingScanStore store;
  private final long maxBytes;

  public ReceiptController(AxelorSessionService sessions, RateLimiter limiter, ReceiptExtractor extractor,
                           ExpenseWriteClient writer, PendingScanStore store,
                           @Value("${receipt.max-bytes:4194304}") long maxBytes) {
    this.sessions = sessions;
    this.limiter = limiter;
    this.extractor = extractor;
    this.writer = writer;
    this.store = store;
    this.maxBytes = maxBytes;
  }

  @PostMapping(path = "/api/receipts/scan", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ScanResponse scan(@RequestPart("file") MultipartFile file, @AuthenticationPrincipal Jwt jwt) {
    AxelorSession s = requireSession(jwt);
    if (!limiter.tryAcquire(s.userId())) {
      throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Trop de requêtes");
    }
    if (file.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Fichier vide");
    if (file.getSize() > maxBytes) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Image trop volumineuse");

    byte[] bytes;
    try {
      bytes = file.getBytes();
    } catch (IOException e) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Fichier illisible");
    }
    String mime = ImageValidator.detectMime(bytes);
    if (mime == null) {
      throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Format non pris en charge (JPEG, PNG ou WebP)");
    }

    List<Product> products;
    try {
      products = writer.products(s);
    } catch (RuntimeException e) {
      log.warn("Catégories de frais indisponibles : {}", e.getClass().getSimpleName());
      products = List.of();
    }

    Extraction ex = extractor.extract(bytes, mime, products);
    if (products.isEmpty()) {
      ex.warnings().add("Aucune catégorie de frais disponible : vérifiez les produits « frais » dans Axelor.");
    }
    String scanId = store.put(s.userId(), bytes, mime);
    return new ScanResponse(scanId, ex.form(), products, ex.warnings(), store.ttl().toSeconds());
  }

  @PostMapping("/api/receipts/{scanId}/confirm")
  public DraftResult confirm(@PathVariable String scanId, @Valid @RequestBody ConfirmRequest req,
                             @AuthenticationPrincipal Jwt jwt) {
    AxelorSession s = requireSession(jwt);
    checkScanId(scanId);

    BigDecimal tax = req.taxAmount() == null ? BigDecimal.ZERO : req.taxAmount();
    if (tax.compareTo(req.totalInclTax()) > 0) {
      throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "La TVA ne peut pas dépasser le total TTC");
    }
    LocalDate today = LocalDate.now();
    if (req.date().isAfter(today.plusDays(1)) || req.date().isBefore(today.minusDays(400))) {
      throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Date hors plage autorisée");
    }

    var pending = store.take(scanId, s.userId()).orElseThrow(() ->
        new ResponseStatusException(HttpStatus.NOT_FOUND, "Ce justificatif a expiré, scannez-le à nouveau"));

    String merchant = ReceiptExtractor.clean(req.merchant());
    String description = ReceiptExtractor.clean(req.description());
    String comments = description == null || description.isBlank() ? "Justificatif scanné" : description;

    try {
      return writer.createDraft(s,
          new DraftRequest(req.date(), req.productId(), req.totalInclTax(), tax, merchant, comments),
          pending.image(), pending.mime());
    } catch (RuntimeException e) {
      store.restore(scanId, pending); // permet de réessayer sans rescanner
      throw e;
    }
  }

  @DeleteMapping("/api/receipts/{scanId}")
  public Map<String, String> cancel(@PathVariable String scanId, @AuthenticationPrincipal Jwt jwt) {
    AxelorSession s = requireSession(jwt);
    checkScanId(scanId);
    store.discard(scanId, s.userId());
    return Map.of("status", "ok");
  }

  private static void checkScanId(String scanId) {
    if (!UUID.matcher(scanId).matches()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Identifiant invalide");
    }
  }

  private AxelorSession requireSession(Jwt jwt) {
    AxelorSession s = sessions.get(jwt.getId());
    if (s == null) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session expirée, reconnectez-vous");
    }
    return s;
  }
}
