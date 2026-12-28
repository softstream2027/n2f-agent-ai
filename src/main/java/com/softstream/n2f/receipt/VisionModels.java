package com.softstream.n2f.receipt;

import java.util.List;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Modèle vision des justificatifs : celui du fournisseur choisi (llm.provider), sans secours. */
@Component
public class VisionModels {

  public record Target(String name, ChatClient client, OpenAiChatOptions options) {}

  private final List<Target> targets;

  public VisionModels(
      OpenAiChatModel base,
      @Value("${llm.provider}") String provider,
      @Value("${llm.providers.${llm.provider}.vision-model}") String model,
      @Value("${llm.providers.${llm.provider}.vision-temperature}") double temperature,
      @Value("${llm.providers.${llm.provider}.vision-reasoning-effort:}") String reasoningEffort) {
    OpenAiChatOptions.Builder options = OpenAiChatOptions.builder().model(model).temperature(temperature);
    if (!reasoningEffort.isBlank()) {
      options.reasoningEffort(reasoningEffort);
    }
    this.targets = List.of(new Target(provider, ChatClient.builder(base).build(), options.build()));
  }

  public List<Target> targets() {
    return targets;
  }
}