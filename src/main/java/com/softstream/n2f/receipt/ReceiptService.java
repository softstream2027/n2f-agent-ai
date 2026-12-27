package com.softstream.n2f.receipt;

import com.softstream.n2f.auth.AxelorSession;
import com.softstream.n2f.receipt.ExpenseWriteClient.DraftRequest;
import com.softstream.n2f.receipt.ExpenseWriteClient.DraftResult;
import com.softstream.n2f.receipt.ExpenseWriteClient.Product;
import com.softstream.n2f.receipt.ReceiptExtractor.Extraction;
import com.softstream.n2f.receipt.ReceiptExtractor.ReceiptForm;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Flux : scan (analyse, rien n'est écrit) -> l'utilisateur relit et corrige -> confirm (écriture).
 * Partagé par le widget web, l'application mobile et Telegram. L'écriture n'est jamais décidée par le LLM.
 */
@Service
public class ReceiptService {

  private static final Logger log = LoggerFactory.getLogger(ReceiptService.class);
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

  private final ReceiptExtractor extractor;
  private final ExpenseWriteClient writer;
  private final PendingScanStore store;
  private final long maxBytes;

  public ReceiptService(ReceiptExtractor extractor, ExpenseWriteClient writer, PendingScanStore store,
                        @Value("${receipt.max-bytes:10485760}") long maxBytes) {
    this.extractor = extractor;
    this.writer = writer;
    this.store = store;
    this.maxBytes = maxBytes;
  }

  public ScanResponse scan(AxelorSession s, byte[] bytes) {
    if (bytes == null || bytes.length == 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Fichier vide");
    if (bytes.length > maxBytes) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Fichier trop volumineux (10 Mo maximum)");
    String mime = ImageValidator.detectMime(bytes);
    if (mime == null) {
      throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Format non pris en charge (JPEG, PNG, WebP ou PDF)");
    }

    // Image envoyée au modèle ; le fichier original reste celui qui sera joint dans Axelor
    var prepared = ReceiptImagePreparer.prepare(bytes, mime);

    List<Product> products;
    try {
      products = writer.products(s);
    } catch (RuntimeException e) {
      log.warn("Catégories de frais indisponibles : {}", e.getClass().getSimpleName());
      products = List.of();
    }

    Extraction ex = extractor.extract(prepared.bytes(), prepared.mime(), products);
    if (prepared.pages() > 1) {
      ex.warnings().add("PDF de " + prepared.pages() + " pages : seule la première a été analysée.");
    }
    if (products.isEmpty()) {
      ex.warnings().add("Aucune catégorie de frais disponible : vérifiez les produits « frais » dans Axelor.");
    }
    String scanId = store.put(s.userId(), bytes, mime);
    return new ScanResponse(scanId, ex.form(), products, ex.warnings(), store.ttl().toSeconds());
  }

  public DraftResult confirm(AxelorSession s, String scanId, ConfirmRequest req) {
    checkScanId(scanId);
    if (req.date() == null || req.totalInclTax() == null || req.productId() == null) {
      throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Date, montant TTC et catégorie obligatoires");
    }
    BigDecimal tax = req.taxAmount() == null ? BigDecimal.ZERO : req.taxAmount();
    if (req.totalInclTax().signum() <= 0 || tax.compareTo(req.totalInclTax()) > 0) {
      throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Montants invalides (TVA supérieure au total ?)");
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

  public void cancel(AxelorSession s, String scanId) {
    checkScanId(scanId);
    store.discard(scanId, s.userId());
  }

  static void checkScanId(String scanId) {
    if (scanId == null || !UUID.matcher(scanId).matches()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Identifiant invalide");
    }
  }
}