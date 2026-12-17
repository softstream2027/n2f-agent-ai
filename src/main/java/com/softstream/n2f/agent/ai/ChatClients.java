package com.softstream.n2f.agent.ai;

import com.softstream.n2f.agent.config.AgentProperties;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Registre multi-modeles. Chaque fournisseur configure dans agent.providers (endpoint compatible OpenAI :
 * OpenAI, Groq, Gemini, Ollama...) obtient deux clients :
 * - assistant : memoire de conversation + outils de politique (les outils Axelor sont ajoutes a chaque requete) ;
 * - extractor : client nu, sans memoire ni outils, pour l'extraction structuree de justificatifs.
 */
@Component
public class ChatClients {

  private static final Logger LOG = LoggerFactory.getLogger(ChatClients.class);

  private final Map<String, ChatClient> assistants = new LinkedHashMap<>();
  private final Map<String, ChatClient> extractors = new LinkedHashMap<>();
  private final Set<String> visionProviders = new HashSet<>();
  private final String defaultProvider;

  public ChatClients(AgentProperties props, ChatMemory chatMemory, PolicyTools policyTools) {
    props.providers().forEach((name, provider) -> register(name, provider, chatMemory, policyTools));
    if (assistants.isEmpty()) {
      throw new IllegalStateException(
          "Aucun fournisseur LLM utilisable : renseignez au moins une cle (GROQ_API_KEY, GEMINI_API_KEY, OPENAI_API_KEY...).");
    }
    String wanted = props.defaultProvider() == null ? "" : props.defaultProvider().toLowerCase(Locale.ROOT);
    this.defaultProvider = assistants.containsKey(wanted) ? wanted : assistants.keySet().iterator().next();
    if (!wanted.isEmpty() && !wanted.equals(defaultProvider)) {
      LOG.warn("Fournisseur par defaut '{}' indisponible, utilisation de '{}'", wanted, defaultProvider);
    }
    LOG.info("Fournisseurs LLM actifs : {} (defaut : {}, vision : {})", assistants.keySet(), defaultProvider, visionProviders);
  }

  private void register(String rawName, AgentProperties.Provider p, ChatMemory memory, PolicyTools policyTools) {
    String name = rawName.toLowerCase(Locale.ROOT);
    if (!p.isUsable()) {
      LOG.warn("Fournisseur '{}' ignore (base-url, api-key ou model manquant)", name);
      return;
    }
    OpenAiApi api =
        OpenAiApi.builder().baseUrl(p.baseUrl()).apiKey(p.apiKey()).completionsPath(p.completionsPath()).build();

    OpenAiChatOptions.Builder options = OpenAiChatOptions.builder().model(p.model());
    if (p.temperature() != null) {
      options.temperature(p.temperature());
    }
    if (p.maxTokens() != null) {
      options.maxTokens(p.maxTokens());
    }
    // Raisonnement reduit (low) : l'extraction et le chat n'en ont pas besoin, et ces tokens sont factures / comptes
    if (StringUtils.hasText(p.reasoningEffort())) {
      options.reasoningEffort(p.reasoningEffort().trim());
    }
    OpenAiChatModel model = OpenAiChatModel.builder().openAiApi(api).defaultOptions(options.build()).build();

    assistants.put(
        name,
        ChatClient.builder(model)
            .defaultAdvisors(MessageChatMemoryAdvisor.builder(memory).build())
            .defaultTools(policyTools)
            .build());
    extractors.put(name, ChatClient.builder(model).build());
    if (p.supportsVision()) {
      visionProviders.add(name);
    }
  }

  public ChatClient assistant(String provider) {
    return pick(assistants, provider);
  }

  public ChatClient extractor(String provider) {
    return pick(extractors, provider);
  }

  public boolean supportsVision(String provider) {
    return visionProviders.contains(resolve(provider));
  }

  public Set<String> providers() {
    return assistants.keySet();
  }

  public String resolve(String provider) {
    return StringUtils.hasText(provider) ? provider.trim().toLowerCase(Locale.ROOT) : defaultProvider;
  }

  private ChatClient pick(Map<String, ChatClient> clients, String provider) {
    ChatClient client = clients.get(resolve(provider));
    if (client == null) {
      throw new IllegalArgumentException(
          "Fournisseur IA inconnu ou non configure : '" + provider + "'. Disponibles : " + assistants.keySet());
    }
    return client;
  }
}