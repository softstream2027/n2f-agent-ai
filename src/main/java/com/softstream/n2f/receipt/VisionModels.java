package com.softstream.n2f.receipt;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Modèles vision utilisables pour lire un justificatif, dans l'ordre : fournisseur principal puis secours.
 * Groq passe par la config Spring AI (spring.ai.openai.*) ; Gemini par son endpoint compatible OpenAI.
 * Un fournisseur sans clé est ignoré (log), il ne bloque pas le démarrage.
 */
@Component
public class VisionModels {

  private static final Logger log = LoggerFactory.getLogger(VisionModels.class);

  public record Target(String name, ChatClient client, OpenAiChatOptions options) {}

  private final OpenAiChatModel base;
  private final RestClient.Builder restClientBuilder;
  private final String groqModel;
  private final String geminiModel;
  private final String geminiBaseUrl;
  private final String geminiApiKey;
  private final String geminiReasoningEffort;
  private final List<Target> targets = new ArrayList<>();

  public VisionModels(
      OpenAiChatModel base,
      RestClient.Builder restClientBuilder,
      @Value("${receipt.vision.provider:groq}") String primary,
      @Value("${receipt.vision.fallback:}") String fallback,
      @Value("${receipt.vision.groq.model:qwen/qwen3.8-27b}") String groqModel,
      @Value("${receipt.vision.gemini.model:gemini-3.5-flash}") String geminiModel,
      @Value("${receipt.vision.gemini.base-url:https://generativelanguage.googleapis.com/v1beta/openai}") String geminiBaseUrl,
      @Value("${receipt.vision.gemini.api-key:}") String geminiApiKey,
      @Value("${receipt.vision.gemini.reasoning-effort:low}") String geminiReasoningEffort) {
    this.base = base;
    this.restClientBuilder = restClientBuilder;
    this.groqModel = groqModel;
    this.geminiModel = geminiModel;
    this.geminiBaseUrl = geminiBaseUrl;
    this.geminiApiKey = geminiApiKey;
    this.geminiReasoningEffort = geminiReasoningEffort;

    for (String name : new String[] {primary, fallback}) {
      if (name == null || name.isBlank()) continue;
      Target t = build(name.trim().toLowerCase(Locale.ROOT));
      if (t != null && targets.stream().noneMatch(x -> x.name().equals(t.name()))) targets.add(t);
    }
    log.info("Modèles vision configurés : {}", targets.stream().map(Target::name).toList());
  }

  public List<Target> targets() {
    return targets;
  }

  private Target build(String name) {
    switch (name) {
      case "groq":
        return new Target("groq", ChatClient.builder(base).build(),
            OpenAiChatOptions.builder().model(groqModel).temperature(0.0).build());
      case "gemini":
        if (geminiApiKey == null || geminiApiKey.isBlank()) {
          log.warn("Vision Gemini ignorée : GEMINI_API_KEY est vide");
          return null;
        }
        OpenAiApi api = OpenAiApi.builder()
            .baseUrl(geminiBaseUrl)
            .apiKey(geminiApiKey)
            .completionsPath("/chat/completions")
            .restClientBuilder(restClientBuilder.clone()) // timeouts et réglages HTTP de Spring Boot
            .build();
        OpenAiChatModel model = base.mutate().openAiApi(api).build();
        OpenAiChatOptions.Builder opts = OpenAiChatOptions.builder().model(geminiModel).temperature(0.0);
        if (geminiReasoningEffort != null && !geminiReasoningEffort.isBlank()) {
          opts.reasoningEffort(geminiReasoningEffort);
        }
        return new Target("gemini", ChatClient.builder(model).build(), opts.build());
      default:
        log.warn("Fournisseur vision inconnu : '{}' (valeurs : groq, gemini)", name);
        return null;
    }
  }
}
