package com.softstream.n2f.agent.web;

import com.softstream.n2f.agent.model.IngestResult;
import com.softstream.n2f.agent.service.KnowledgeIngestionService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Administration de la base documentaire (cle admin requise, voir ApiKeyFilter). */
@RestController
@RequestMapping("/api/v1/knowledge")
public class KnowledgeController {

  private final KnowledgeIngestionService ingestion;

  public KnowledgeController(KnowledgeIngestionService ingestion) {
    this.ingestion = ingestion;
  }

  @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public IngestResult upload(@RequestPart("file") MultipartFile file) {
    return ingestion.ingest(file);
  }
}
