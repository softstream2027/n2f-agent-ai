package com.softstream.n2f.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Gemini 3.x exige que la « thought_signature » reçue avec un appel d'outil soit renvoyée au tour suivant.
 * Le client OpenAI de Spring AI 1.1 ne la conserve pas : on la mémorise ici et on la réinjecte.
 * Sans effet sur les autres hôtes (Groq, Axelor...). À supprimer quand Spring AI la gérera.
 */
@Configuration
public class GeminiThoughtSignatureConfig {

  private static final Logger log = LoggerFactory.getLogger(GeminiThoughtSignatureConfig.class);
  private static final String HOST = "generativelanguage.googleapis.com";
  /** Valeur prévue par Google pour un appel dont la signature est inconnue. */
  private static final String FALLBACK = "skip_thought_signature_validator";
  private static final int MAX_CACHED = 1000;

  @Bean
  public RestClientCustomizer geminiThoughtSignatureCustomizer() {
    log.info("Intercepteur thought_signature Gemini activé");
    Interceptor interceptor = new Interceptor();
    return builder -> builder.requestInterceptor(interceptor);
  }

  static final class Interceptor implements ClientHttpRequestInterceptor {

    private final ObjectMapper mapper = new ObjectMapper();
    /** Signatures par identifiant d'appel d'outil, les plus anciennes évincées. */
    private final Map<String, String> signatures = Collections.synchronizedMap(
        new LinkedHashMap<String, String>() {
          @Override
          protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_CACHED;
          }
        });

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body,
        ClientHttpRequestExecution execution) throws IOException {
      if (!HOST.equals(request.getURI().getHost()) || !request.getURI().getPath().endsWith("/chat/completions")) {
        return execution.execute(request, body);
      }
      byte[] signed = sign(body);
      request.getHeaders().setContentLength(signed.length);
      ClientHttpResponse response = execution.execute(request, signed);
      if (!response.getStatusCode().is2xxSuccessful()) return response;
      byte[] answer = response.getBody().readAllBytes();
      remember(answer);
      return new Buffered(response, answer);
    }

    byte[] sign(byte[] body) throws IOException {
      JsonNode root = mapper.readTree(body);
      boolean changed = false;
      for (JsonNode message : root.path("messages")) {
        int position = 0;
        for (JsonNode call : message.path("tool_calls")) {
          String signature = signatures.get(call.path("id").asText());
          // En appels parallèles, Gemini ne signe que le premier : pas de valeur de repli pour les suivants.
          if (signature == null && position == 0) {
            signature = FALLBACK;
            log.warn("Signature Gemini absente pour l'appel {}, valeur de repli utilisée",
                call.path("id").asText());
          }
          if (signature != null) {
            ((ObjectNode) call).putObject("extra_content").putObject("google").put("thought_signature", signature);
            changed = true;
          }
          position++;
        }
      }
      return changed ? mapper.writeValueAsBytes(root) : body;
    }

    void remember(byte[] answer) throws IOException {
      for (JsonNode choice : mapper.readTree(answer).path("choices")) {
        for (JsonNode call : choice.path("message").path("tool_calls")) {
          String id = call.path("id").asText();
          String signature = call.path("extra_content").path("google").path("thought_signature").asText();
          if (!id.isEmpty() && !signature.isEmpty()) signatures.put(id, signature);
        }
      }
    }
  }

  /** Réponse dont le corps a déjà été lu. */
  private static final class Buffered implements ClientHttpResponse {
    private final ClientHttpResponse delegate;
    private final byte[] body;

    Buffered(ClientHttpResponse delegate, byte[] body) {
      this.delegate = delegate;
      this.body = body;
    }

    @Override public InputStream getBody() { return new ByteArrayInputStream(body); }
    @Override public HttpHeaders getHeaders() { return delegate.getHeaders(); }
    @Override public HttpStatusCode getStatusCode() throws IOException { return delegate.getStatusCode(); }
    @Override public String getStatusText() throws IOException { return delegate.getStatusText(); }
    @Override public void close() { delegate.close(); }
  }
}