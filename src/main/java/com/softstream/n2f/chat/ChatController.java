package com.softstream.n2f.chat;

import com.softstream.n2f.auth.AxelorSession;
import com.softstream.n2f.auth.AxelorSessionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class ChatController {

  private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ChatController.class);
  private static final java.util.regex.Pattern ID = java.util.regex.Pattern.compile("[A-Za-z0-9-]{1,64}");

  public record ChatRequest(
      @NotBlank @Size(max = 2000) String message,
      @Pattern(regexp = "[A-Za-z0-9-]{1,64}") String conversationId) {}

  private final ChatClient chatClient;
  private final ChatMemory chatMemory;
  private final AxelorSessionService sessions;
  private final RateLimiter limiter;

  public ChatController(ChatClient.Builder builder, ToolCallbackProvider mcpTools,
                        ChatMemory chatMemory, AxelorSessionService sessions, RateLimiter limiter) {
    this.sessions = sessions;
    this.limiter = limiter;
    this.chatMemory = chatMemory;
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

  @PostMapping("/api/chat")
  public Map<String, String> chat(@Valid @RequestBody ChatRequest req, @AuthenticationPrincipal Jwt jwt) {
    AxelorSession s = requireSession(jwt);
    if (!limiter.tryAcquire(s.userId())) {
      throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Trop de requêtes");
    }

    // ToolContext : jamais envoyé au LLM ; transmis au serveur MCP dans le champ _meta de tools/call.
    Map<String, Object> ctx = Map.of(
        "userId", s.userId(),
        "jsessionId", s.jsessionId(),
        "csrf", s.csrf() == null ? "" : s.csrf());

    try {
      String answer = chatClient.prompt()
          .user(req.message())
          .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, memoryKey(s, req.conversationId())))
          .toolContext(ctx)
          .call()
          .content();
      return Map.of("answer", answer == null ? "" : answer);
    } catch (RuntimeException e) {
      // Jamais de détail (clé API, URL, session) vers le client ; classe seulement dans le log.
      log.warn("Échec de l'appel LLM/MCP : {}", e.getClass().getSimpleName());
      throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Assistant indisponible");
    }
  }

  /** Nouvelle conversation : efface la mémoire de cette conversation uniquement. */
  @DeleteMapping("/api/chat/{conversationId}")
  public Map<String, String> reset(@PathVariable String conversationId, @AuthenticationPrincipal Jwt jwt) {
    if (!ID.matcher(conversationId).matches()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "conversationId invalide");
    }
    chatMemory.clear(memoryKey(requireSession(jwt), conversationId));
    return Map.of("status", "ok");
  }

  private AxelorSession requireSession(Jwt jwt) {
    AxelorSession s = sessions.get(jwt.getId());
    if (s == null) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session expirée, reconnectez-vous");
    }
    return s;
  }

  /** La clé inclut l'id utilisateur issu de la session : impossible de lire la conversation d'un autre. */
  private static String memoryKey(AxelorSession s, String conversationId) {
    return s.userId() + ":" + (conversationId == null ? "default" : conversationId);
  }
}
