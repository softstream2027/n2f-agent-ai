package com.softstream.n2f.agent.web;

import com.softstream.n2f.agent.model.ScanResponse;
import com.softstream.n2f.agent.service.ReceiptScanService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/expenses")
public class ExpenseScanController {

  private final ReceiptScanService scanService;

  public ExpenseScanController(ReceiptScanService scanService) {
    this.scanService = scanService;
  }

  /** Photo ou PDF de justificatif -> brouillon de ligne de note de frais (aucune ecriture dans Axelor). */
  @PostMapping(value = "/scan", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ScanResponse scan(
      @RequestPart("file") MultipartFile file,
      @RequestParam(required = false) String provider,
      @RequestParam(required = false) String note) {
    if (file.isEmpty()) {
      throw new IllegalArgumentException("Fichier vide.");
    }
    if (note != null && note.length() > 500) {
      throw new IllegalArgumentException("La note ne doit pas depasser 500 caracteres.");
    }
    return scanService.scan(file, provider, note);
  }
}
