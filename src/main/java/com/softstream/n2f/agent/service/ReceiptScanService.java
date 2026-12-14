package com.softstream.n2f.agent.service;

import com.softstream.n2f.agent.ai.ChatClients;
import com.softstream.n2f.agent.config.AgentProperties;
import com.softstream.n2f.agent.model.ExpenseDraft;
import com.softstream.n2f.agent.model.ReceiptExtraction;
import com.softstream.n2f.agent.model.ScanResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

/** Scan multimodal : photo/PDF de justificatif -> brouillon de ligne de note de frais (sortie structuree). */
@Service
public class ReceiptScanService {

  private static final Logger LOG = LoggerFactory.getLogger(ReceiptScanService.class);
  private static final int MAX_ATTEMPTS = 2;
  private static final int MAX_POLICY_CHARS = 6000;

  private final ChatClients clients;
  private final VectorStore vectorStore;
  private final ExpenseDraftValidator validator;
  private final ExpenseLineCreationService lineCreation;
  private final AgentProperties.Expense config;
  private final String promptTemplate;

  public ReceiptScanService(
      ChatClients clients,
      VectorStore vectorStore,
      ExpenseDraftValidator validator,
      ExpenseLineCreationService lineCreation,
      AgentProperties props,
      @Value("classpath:prompts/receipt-extraction.txt") Resource prompt)
      throws IOException {
    this.clients = clients;
    this.vectorStore = vectorStore;
    this.validator = validator;
    this.lineCreation = lineCreation;
    this.config = props.expense();
    this.promptTemplate = prompt.getContentAsString(StandardCharsets.UTF_8);
  }

  public ScanResponse scan(MultipartFile file, String provider, String note) {
    return scan(file, provider, note, false, false, null, null, null, null, null);
  }

  public ScanResponse scan(
      MultipartFile file,
      String provider,
      String note,
      boolean create,
      boolean confirm,
      Long employeeId,
      Long expenseProductId,
      Long companyId,
      Long currencyId,
      Long expenseId) {
    String chosen = StringUtils.hasText(provider) ? provider : config.visionProvider();
    if (!clients.supportsVision(chosen)) {
      throw new IllegalArgumentException("Le fournisseur '" + chosen + "' ne gere pas les images (vision).");
    }
    ReceiptMediaLoader.Input input;
    try {
      input = ReceiptMediaLoader.load(file.getBytes(), config.maxPages(), config.pdfTextMinChars(), config.maxImageEdge());
    } catch (IOException e) {
      throw new IllegalArgumentException("Document illisible ou protege.", e);
    }

    ChatClient client = clients.extractor(chosen);
    String policy = policyContext();
    ReceiptExtraction extraction = extractWithRetry(client, input, policy, note);
    ExpenseDraft draft = validator.validate(extraction);
    com.softstream.n2f.agent.model.ExpenseCreation creation = null;
    if (create) {
      creation = lineCreation.create(draft, confirm, employeeId, expenseProductId, companyId, currencyId, expenseId, file);
    }
    return new ScanResponse(draft, clients.resolve(chosen), file.getOriginalFilename(), input.pages(), creation);
  }

  private ReceiptExtraction extractWithRetry(
      ChatClient client, ReceiptMediaLoader.Input input, String policy, String note) {
    RuntimeException last = null;
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      try {
        // Les valeurs passent en parametres du template : leurs accolades eventuelles ne sont pas interpretees.
        ReceiptExtraction result =
            client
                .prompt()
                .user(
                    u -> {
                      u.text(promptTemplate)
                          .param("categories", String.join(", ", config.categories()))
                          .param("policy", policy.isBlank() ? "(aucun extrait disponible)" : policy)
                          .param("receipt_text", input.text() == null ? "(aucun texte : voir les images)" : input.text())
                          .param("note", StringUtils.hasText(note) ? note : "(aucune)");
                      input.images().forEach(img -> u.media(img.mimeType(), new ByteArrayResource(img.data())));
                    })
                .call()
                .entity(ReceiptExtraction.class);
        if (result != null) {
          return result;
        }
      } catch (RuntimeException e) {
        last = e;
        LOG.warn("Extraction : tentative {}/{} echouee : {}", attempt, MAX_ATTEMPTS, e.toString());
      }
    }
    throw new IllegalStateException("Extraction du justificatif impossible apres " + MAX_ATTEMPTS + " tentatives.", last);
  }

  /** Extraits de politique utiles a la verification de conformite (vide si la base est indisponible). */
  private String policyContext() {
    try {
      List<Document> docs =
          vectorStore.similaritySearch(
              SearchRequest.builder()
                  .query("plafonds de remboursement repas hebergement transport justificatifs regles")
                  .topK(6)
                  .similarityThreshold(0.3)
                  .build());
      String text = docs.stream().map(Document::getText).collect(Collectors.joining("\n---\n"));
      return text.length() > MAX_POLICY_CHARS ? text.substring(0, MAX_POLICY_CHARS) : text;
    } catch (RuntimeException e) {
      LOG.warn("Politique indisponible pour le scan : {}", e.toString());
      return "";
    }
  }
}
