package com.softstream.n2f.chat;

import com.softstream.n2f.auth.AxelorSession;
import com.softstream.n2f.monitor.LlmMonitor;
import java.util.Map;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Dialogue avec l'agent, identique quel que soit le canal (widget web, application mobile, Telegram). */
@Service
public class ChatService {

  private final ChatClient chatClient;
  private final ChatMemory chatMemory;
  private final LlmMonitor monitor;
  private final String provider;
  private final String model;

  public ChatService(ChatClient.Builder builder, ToolCallbackProvider mcpTools, ChatMemory chatMemory,
                     LlmMonitor monitor,
                     @Value("${spring.ai.openai.base-url:}") String baseUrl,
                     @Value("${spring.ai.openai.chat.options.model:?}") String model) {
    this.chatMemory = chatMemory;
    this.monitor = monitor;
    this.provider = LlmMonitor.providerOfUrl(baseUrl);
    this.model = model;
    this.chatClient = builder
        .defaultSystem("""
            Tu es l'assistant des notes de frais d'Axelor. Réponds en français, de façon concise.
            Tu as accès à l'historique de la conversation : utilise-le pour ce que l'utilisateur
            t'a dit (prénom, questions précédentes). Réponds directement, sans outil, aux salutations
            et aux rappels de ce qui a été dit.
            Pour toute donnée issue d'Axelor (nombre, montant, statut, liste), appelle TOUJOURS l'outil adapté,
            même si la conversation contient déjà une valeur : les données ont pu changer.
            Ne devine jamais un chiffre. Si une donnée Axelor n'est accessible via aucun outil, dis-le simplement.
            Les montants sont TTC. Si un total est marqué comme tronqué (truncated), précise qu'il est partiel.
            Pour « lister mes notes », appelle listMyRecentExpenses avec limit=20 et indique toujours le nombre total.
            Pour le détail ou les lignes d'une ou plusieurs notes, appelle getMyExpenseDetails.
            Les données sont limitées à la société active de l'utilisateur : si une note demandée n'est pas retournée,
            dis qu'elle n'existe pas ou n'appartient pas à sa société active, sans en dire davantage.
            """)
        .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemory).build())
        .defaultToolCallbacks(mcpTools)
        .build();
  }

  public String ask(AxelorSession s, String conversationId, String message) {
    // ToolContext : jamais envoyé au LLM ; transmis au serveur MCP dans le champ _meta de tools/call.
    Map<String, Object> ctx = Map.of(
        "userId", s.userId(),
        "jsessionId", s.jsessionId(),
        "csrf", s.csrf() == null ? "" : s.csrf());
    try {
      ChatResponse resp = chatClient.prompt()
          .user(message)
          .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, memoryKey(s, conversationId)))
          .toolContext(ctx)
          .call()
          .chatResponse();
      String answer = resp == null || resp.getResult() == null ? "" : resp.getResult().getOutput().getText();
      if (resp != null) monitor.recordSuccess(provider, model, resp.getMetadata().getUsage());
      return answer == null ? "" : answer;
    } catch (RuntimeException e) {
      // Détail (cause, quota) dans le log via le moniteur ; jamais vers le client (ni clé, ni URL, ni session).
      monitor.recordFailure(provider, model, e);
      throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Assistant indisponible");
    }
  }

  /** Nouvelle conversation : efface la mémoire de cette conversation uniquement. */
  public void reset(AxelorSession s, String conversationId) {
    chatMemory.clear(memoryKey(s, conversationId));
  }

  /** La clé inclut l'id utilisateur issu de la session : impossible de lire la conversation d'un autre. */
  static String memoryKey(AxelorSession s, String conversationId) {
    return s.userId() + ":" + (conversationId == null ? "default" : conversationId);
  }
}
