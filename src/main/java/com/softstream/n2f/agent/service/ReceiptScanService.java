package com.softstream.n2f.agent.service;

import com.softstream.n2f.agent.ai.ChatClients;
import com.softstream.n2f.agent.config.AgentProperties;
import com.softstream.n2f.agent.model.ExpenseDraft;
import com.softstream.n2f.agent.model.ReceiptExtraction;
import com.softstream.n2f.agent.model.ScanResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.retry.NonTransientAiException;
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
  private static final Duration POLICY_TTL = Duration.ofMinutes(10);
  private static final Duration SCAN_CACHE_TTL = Duration.ofHours(1);
  private static final int SCAN_CACHE_MAX = 200;

  private record PolicyCache(String text, Instant at) {}

  private record CachedScan(ExpenseDraft draft, int pages, Instant at) {}

  /** Meme justificatif + memes parametres : le brouillon est reutilise, aucun nouvel appel au modele (en memoire seulement). */
  private final Map<String, CachedScan> scanCache =
      Collections.synchronizedMap(
          new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CachedScan> eldest) {
              return size() > SCAN_CACHE_MAX;
            }
          });

  private volatile PolicyCache policyCache;
  private final int policyMaxChars;
  private final int policyTopK;

  private final ChatClients clients;
  private final VectorStore vectorStore;
  private final ExpenseDraftValidator validator;
  private final ExpenseLineCreationService lineCreation;
  private final ReferenceDataService references;
  private final AgentProperties.Expense config;
  private final String promptTemplate;

  public ReceiptScanService(
      ChatClients clients,
      VectorStore vectorStore,
      ExpenseDraftValidator validator,
      ExpenseLineCreationService lineCreation,
      ReferenceDataService references,
      AgentProperties props,
      @Value("${agent.expense.policy-max-chars:2500}") int policyMaxChars,
      @Value("${agent.expense.policy-top-k:3}") int policyTopK,
      @Value("classpath:prompts/receipt-extraction.txt") Resource prompt)
      throws IOException {
    this.clients = clients;
    this.vectorStore = vectorStore;
    this.validator = validator;
    this.lineCreation = lineCreation;
    this.references = references;
    this.policyMaxChars = policyMaxChars;
    this.policyTopK = policyTopK;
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
    byte[] bytes;
    try {
      bytes = file.getBytes();
    } catch (IOException e) {
      throw new IllegalArgumentException("Document illisible ou protege.", e);
    }

    // Les types de frais proposes au modele sont ceux d'Axelor (configuration par defaut si Axelor est injoignable).
    List<String> categories = references.expenseProductNames();
    if (categories.isEmpty()) {
      categories = config.categories();
    }

    String key = cacheKey(bytes, chosen, categories, note);
    CachedScan cached = scanCache.get(key);
    ExpenseDraft draft;
    int pages;
    if (cached != null && cached.at().plus(SCAN_CACHE_TTL).isAfter(Instant.now())) {
      LOG.info("Scan : brouillon servi depuis le cache (aucun appel au modele)");
      draft = cached.draft();
      pages = cached.pages();
    } else {
      ReceiptMediaLoader.Input input;
      try {
        input = ReceiptMediaLoader.load(bytes, config.maxPages(), config.pdfTextMinChars(), config.maxImageEdge());
      } catch (IOException e) {
        throw new IllegalArgumentException("Document illisible ou protege.", e);
      }
      ChatClient client = clients.extractor(chosen);
      ReceiptExtraction extraction = extractWithRetry(client, input, policyContext(), note, categories);
      draft = references.enrich(validator.validate(extraction, categories));
      pages = input.pages();
      scanCache.put(key, new CachedScan(draft, pages, Instant.now()));
    }
    com.softstream.n2f.agent.model.ExpenseCreation creation = null;
    if (create) {
      creation = lineCreation.create(draft, confirm, employeeId, expenseProductId, companyId, currencyId, expenseId, file);
    }
    return new ScanResponse(draft, clients.resolve(chosen), file.getOriginalFilename(), pages, creation);
  }

  private ReceiptExtraction extractWithRetry(
      ChatClient client, ReceiptMediaLoader.Input input, String policy, String note, List<String> categories) {
    RuntimeException last = null;
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      try {
        // Les valeurs passent en parametres du template : leurs accolades eventuelles ne sont pas interpretees.
        var response =
            client
                .prompt()
                .user(
                    u -> {
                      u.text(promptTemplate)
                          .param("categories", String.join(", ", categories))
                          .param("policy", policy.isBlank() ? "(aucun extrait disponible)" : policy)
                          .param("receipt_text", input.text() == null ? "(aucun texte : voir les images)" : input.text())
                          .param("note", StringUtils.hasText(note) ? note : "(aucune)");
                      input.images().forEach(img -> u.media(img.mimeType(), new ByteArrayResource(img.data())));
                    })
                .call()
                .responseEntity(ReceiptExtraction.class);
        logUsage(response.response());
        ReceiptExtraction result = response.entity();
        if (result != null) {
          return result;
        }
      } catch (NonTransientAiException e) {
        // Erreur definitive (quota, requete refusee...) : reessayer renverrait le meme prompt et la meme image pour rien.
        LOG.warn("Extraction refusee par le fournisseur : {}", e.toString());
        String msg = e.getMessage() != null && e.getMessage().contains("429")
            ? "Limite du service d'IA atteinte. Reessayez dans une minute."
            : "Le fournisseur IA a refuse la requete.";
        throw new IllegalStateException(msg, e);
      } catch (RuntimeException e) {
        last = e;
        LOG.warn("Extraction : tentative {}/{} echouee : {}", attempt, MAX_ATTEMPTS, e.toString());
      }
    }
    throw new IllegalStateException("Extraction du justificatif impossible apres " + MAX_ATTEMPTS + " tentatives.", last);
  }

  /**
   * Extraits de politique pour la verification de conformite. Mis en cache : la politique change rarement, et la
   * recherche (embedding + base vectorielle) n'est plus refaite a chaque scan. policy-max-chars=0 desactive l'envoi.
   */
  private String policyContext() {
    if (policyMaxChars <= 0) {
      return "";
    }
    PolicyCache cached = policyCache;
    if (cached != null && cached.at().plus(POLICY_TTL).isAfter(Instant.now())) {
      return cached.text();
    }
    try {
      List<Document> docs =
          vectorStore.similaritySearch(
              SearchRequest.builder()
                  .query("plafonds de remboursement repas hebergement transport justificatifs regles")
                  .topK(policyTopK)
                  .similarityThreshold(0.3)
                  .build());
      String text = docs.stream().map(Document::getText).collect(Collectors.joining("\n---\n"));
      if (text.length() > policyMaxChars) {
        text = text.substring(0, policyMaxChars);
      }
      policyCache = new PolicyCache(text, Instant.now());
      return text;
    } catch (RuntimeException e) {
      LOG.warn("Politique indisponible pour le scan : {}", e.toString());
      return "";
    }
  }

  /** Mesure reelle de la consommation : prompt (image + texte), reponse (+ raisonnement selon le fournisseur). */
  private void logUsage(ChatResponse response) {
    try {
      Usage usage = response.getMetadata().getUsage();
      LOG.info("Scan : {} tokens (prompt {}, reponse {})", usage.getTotalTokens(), usage.getPromptTokens(), usage.getCompletionTokens());
    } catch (RuntimeException e) {
      // mesure facultative
    }
  }

  private static String cacheKey(byte[] bytes, String provider, List<String> categories, String note) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update(bytes);
      digest.update(
          ("|" + provider + "|" + String.join(",", categories) + "|" + (note == null ? "" : note))
              .getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}