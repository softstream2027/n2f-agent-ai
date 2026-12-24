package com.softstream.n2f.monitor;

import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
public class LlmMonitorConfig {

  /**
   * Observe les en-têtes de quota de chaque réponse des fournisseurs LLM (hôtes connus uniquement :
   * les appels vers Axelor ne sont pas concernés). Le corps n'est pas lu.
   */
  @Bean
  RestClientCustomizer llmQuotaObserver(LlmMonitor monitor) {
    return builder -> builder.requestInterceptor((request, body, execution) -> {
      ClientHttpResponse response = execution.execute(request, body);
      String provider = LlmMonitor.providerOfHost(request.getURI().getHost());
      if (provider != null) {
        try {
          monitor.observeHeaders(provider, response.getStatusCode().value(), response.getHeaders());
        } catch (RuntimeException ignored) {
          // l'observation ne doit jamais casser un appel
        }
      }
      return response;
    });
  }
}
