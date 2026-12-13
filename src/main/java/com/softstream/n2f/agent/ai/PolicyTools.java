package com.softstream.n2f.agent.ai;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Component;

/** RAG "agentique" : le modele decide d'interroger la base documentaire (politique de notes de frais). */
@Component
public class PolicyTools {

  private static final Logger LOG = LoggerFactory.getLogger(PolicyTools.class);

  private final VectorStore vectorStore;

  public PolicyTools(VectorStore vectorStore) {
    this.vectorStore = vectorStore;
  }

  @Tool(
      description =
          """
          Recherche dans les documents internes (politique de notes de frais, plafonds de remboursement,
          baremes, procedures, justificatifs requis). A utiliser pour toute question sur une regle ou une procedure.
          Ne contient PAS les donnees d'Axelor (notes de frais existantes) : pour cela, utiliser les autres outils.
          """)
  public String searchExpensePolicy(
      @ToolParam(description = "Question ou mots-cles, par exemple 'plafond repas deplacement'") String query) {
    List<Document> results;
    try {
      results =
          vectorStore.similaritySearch(
              SearchRequest.builder().query(query).topK(5).similarityThreshold(0.5).build());
    } catch (RuntimeException e) {
      LOG.error("Recherche documentaire impossible", e);
      return "Base documentaire indisponible.";
    }
    if (results.isEmpty()) {
      return "Aucun document pertinent trouve.";
    }
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < results.size(); i++) {
      Document d = results.get(i);
      sb.append("[Extrait ").append(i + 1).append(" | source : ")
          .append(d.getMetadata().getOrDefault("source", "inconnue")).append("]\n")
          .append(d.getText()).append("\n\n");
    }
    return sb.toString();
  }
}
