package com.softstream.n2f.agent.service;

import com.softstream.n2f.agent.model.IngestResult;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

/** Alimente la base pgvector avec les documents internes (politique de notes de frais, baremes, procedures). */
@Service
public class KnowledgeIngestionService {

  private static final Logger LOG = LoggerFactory.getLogger(KnowledgeIngestionService.class);
  private static final Set<String> EXTENSIONS = Set.of("pdf", "docx", "txt", "md");

  private final VectorStore vectorStore;
 private final TokenTextSplitter splitter = new TokenTextSplitter(600, 350, 10, 5000, true, List.of('.', '?', '!', '\n'));

  public KnowledgeIngestionService(VectorStore vectorStore) {
    this.vectorStore = vectorStore;
  }

  /** Reindexation idempotente : les anciens fragments du meme fichier sont supprimes avant l'ajout. */
  public IngestResult ingest(MultipartFile file) {
    String name = sanitize(file.getOriginalFilename());
    String extension = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
    if (!EXTENSIONS.contains(extension)) {
      throw new IllegalArgumentException("Type de document non pris en charge (" + EXTENSIONS + ").");
    }
    byte[] bytes;
    try {
      bytes = file.getBytes();
    } catch (IOException e) {
      throw new IllegalArgumentException("Fichier illisible.", e);
    }
    List<Document> pages = new TikaDocumentReader(new ByteArrayResource(bytes) {
      @Override
      public String getFilename() {
        return name;
      }
    }).read();
    pages.forEach(
        d -> {
          d.getMetadata().put("source", name);
          d.getMetadata().put("category", "expense-policy");
          d.getMetadata().put("ingestedAt", Instant.now().toString());
        });
    List<Document> chunks = splitter.apply(pages);
    if (chunks.isEmpty()) {
      throw new IllegalArgumentException("Aucun texte exploitable dans ce document.");
    }
    vectorStore.delete(new FilterExpressionBuilder().eq("source", name).build());
    vectorStore.add(chunks);
    LOG.info("Document '{}' indexe : {} fragments", name, chunks.size());
    return new IngestResult(name, chunks.size());
  }

  private static String sanitize(String filename) {
    if (!StringUtils.hasText(filename)) {
      throw new IllegalArgumentException("Nom de fichier manquant.");
    }
    String base = filename.replace('\\', '/');
    return base.substring(base.lastIndexOf('/') + 1).replaceAll("[^\\p{L}\\p{N}._ -]", "_");
  }
}
