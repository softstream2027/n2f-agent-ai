package com.softstream.n2f.agent.service;

import com.softstream.n2f.agent.ai.AxelorToolCallbacks;
import com.softstream.n2f.agent.ai.ChatClients;
import com.softstream.n2f.agent.model.ChatRequest;
import com.softstream.n2f.agent.model.ChatResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;

/** Agent conversationnel : memoire persistante + outils MCP Axelor + recherche documentaire (RAG). */
@Service
public class AssistantService {

  public static final String UNAVAILABLE =
      "Le service est momentanement indisponible. Veuillez reessayer plus tard.";

  private static final Logger LOG = LoggerFactory.getLogger(AssistantService.class);
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE dd/MM/yyyy", Locale.FRENCH);

  private final ChatClients clients;
  private final AxelorToolCallbacks axelorTools;
  private final ChatMemory chatMemory;
  private final String systemPrompt;

  public AssistantService(
      ChatClients clients,
      AxelorToolCallbacks axelorTools,
      ChatMemory chatMemory,
      @Value("classpath:prompts/assistant-system.txt") Resource prompt)
      throws IOException {
    this.clients = clients;
    this.axelorTools = axelorTools;
    this.chatMemory = chatMemory;
    this.systemPrompt = prompt.getContentAsString(StandardCharsets.UTF_8);
  }

  public ChatResponse chat(ChatRequest request, String userId) {
    String conversationId = StringUtils.hasText(request.conversationId()) ? request.conversationId() : UUID.randomUUID().toString();
    String provider = clients.resolve(request.provider());
    try {
      String answer = prompt(request, provider, scope(userId, conversationId)).call().content();
      return new ChatResponse(answer == null || answer.isBlank() ? UNAVAILABLE : answer.trim(), conversationId, provider);
    } catch (IllegalArgumentException e) {
      throw e;
    } catch (RuntimeException e) {
      LOG.error("Echec de l'appel agent (provider={})", provider, e);
      return new ChatResponse(UNAVAILABLE, conversationId, provider);
    }
  }

  /** Reponse en flux (SSE) : le texte arrive au fil de la generation. */
  public Flux<String> stream(ChatRequest request, String userId) {
    String conversationId = StringUtils.hasText(request.conversationId()) ? request.conversationId() : UUID.randomUUID().toString();
    String provider = clients.resolve(request.provider());
    return prompt(request, provider, scope(userId, conversationId))
        .stream()
        .content()
        .onErrorResume(
            e -> {
              LOG.error("Echec du flux agent (provider={})", provider, e);
              return Flux.just(UNAVAILABLE);
            });
  }

  public void clear(String conversationId, String userId) {
    chatMemory.clear(scope(userId, conversationId));
  }

  private ChatClient.ChatClientRequestSpec prompt(ChatRequest request, String provider, String memoryId) {
    return clients
        .assistant(provider)
        .prompt()
        .system(systemPrompt + "\n\nDate du jour : " + LocalDate.now().format(DATE) + " (JJ/MM/AAAA).")
        // Le message passe en parametre : les accolades saisies par l'utilisateur ne sont pas interpretees comme un template.
        .user(u -> u.text("{question}").param("question", request.message()))
        .toolCallbacks(axelorTools.current())
        .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, memoryId));
  }

  /** Isole les conversations par utilisateur : un identifiant de conversation seul ne suffit pas a lire celle d'autrui. */
  private static String scope(String userId, String conversationId) {
    return StringUtils.hasText(userId) ? userId.trim() + ":" + conversationId : conversationId;
  }
}
