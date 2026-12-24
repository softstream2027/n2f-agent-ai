package com.softstream.n2f.monitor;

import static org.assertj.core.api.Assertions.assertThat;

import com.softstream.n2f.monitor.LlmMonitor.Category;
import java.net.SocketTimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.ResourceAccessException;

class LlmMonitorTest {

  @Test
  void geminiOverloadIsClassifiedAsOverload() {
    var f = LlmMonitor.classify(new RuntimeException(
        "503 - [{\n  \"error\": {\n    \"code\": 503,\n    \"message\": \"This model is currently experiencing high demand."
            + " Spikes in demand are usually temporary. Please try again later.\",\n    \"status\": \"UNAVAILABLE\"\n  }\n}\n]"));

    assertThat(f.category()).isEqualTo(Category.OVERLOAD);
    assertThat(f.status()).isEqualTo(503);
    assertThat(f.detail()).contains("high demand");
  }

  @Test
  void groqDailyTokenQuotaShowsLimitUsedRequestedAndRetryDelay() {
    var f = LlmMonitor.classify(new RuntimeException(
        "HTTP 429 - {\"error\":{\"message\":\"Rate limit reached for model `qwen/qwen3.8-27b` in organization `org_01abcXYZ` "
            + "service tier `on_demand` on tokens per day (TPD): Limit 100000, Used 99912, Requested 4563. "
            + "Please try again in 4m30s. Need more tokens?\",\"type\":\"tokens\",\"code\":\"rate_limit_exceeded\"}}"));

    assertThat(f.category()).isEqualTo(Category.QUOTA_EXHAUSTED);
    assertThat(f.status()).isEqualTo(429);
    assertThat(f.detail()).contains("100000").contains("99912").contains("4563").contains("jour").contains("TPD");
    assertThat(f.detail()).doesNotContain("org_01abcXYZ");
    assertThat(f.retryIn()).isEqualTo("4m30s");
  }

  @Test
  void groqPerMinuteLimitIsATemporaryRateLimit() {
    var f = LlmMonitor.classify(new RuntimeException(
        "HTTP 429 - {\"error\":{\"message\":\"Rate limit reached for model `x` in organization `org_1` service tier `on_demand` "
            + "on tokens per minute (TPM): Limit 6000, Used 5900, Requested 400. Please try again in 3.2s.\","
            + "\"type\":\"tokens\",\"code\":\"rate_limit_exceeded\"}}"));

    assertThat(f.category()).isEqualTo(Category.RATE_LIMIT);
    assertThat(f.retryIn()).isEqualTo("3.2s");
    assertThat(f.detail()).contains("minute").contains("5900");
  }

  @Test
  void geminiDailyQuotaVersusPerMinuteQuota() {
    String tpl = "429 - [{\"error\":{\"code\":429,\"message\":\"You exceeded your current quota, please check your plan and billing details.\","
        + "\"status\":\"RESOURCE_EXHAUSTED\",\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.QuotaFailure\","
        + "\"violations\":[{\"quotaMetric\":\"generativelanguage.googleapis.com/generate_content_free_tier_requests\","
        + "\"quotaId\":\"%s\"}]},{\"@type\":\"type.googleapis.com/google.rpc.RetryInfo\",\"retryDelay\":\"34s\"}]}}]";

    var daily = LlmMonitor.classify(new RuntimeException(String.format(tpl, "GenerateRequestsPerDayPerProjectPerModel-FreeTier")));
    assertThat(daily.category()).isEqualTo(Category.QUOTA_EXHAUSTED);
    assertThat(daily.retryIn()).isEqualTo("34s");
    assertThat(daily.detail()).contains("PerDay");

    var minute = LlmMonitor.classify(new RuntimeException(String.format(tpl, "GenerateRequestsPerMinutePerProjectPerModel-FreeTier")));
    assertThat(minute.category()).isEqualTo(Category.RATE_LIMIT);
  }

  @Test
  void otherFailuresAreClassified() {
    assertThat(LlmMonitor.classify(new RuntimeException(
        "HTTP 404 - {\"error\":{\"message\":\"The model `x` does not exist or you do not have access to it.\","
            + "\"type\":\"invalid_request_error\",\"code\":\"model_not_found\"}}")).category())
        .isEqualTo(Category.MODEL_NOT_FOUND);
    assertThat(LlmMonitor.classify(new RuntimeException(
        "HTTP 401 - {\"error\":{\"message\":\"Invalid API Key\"}}")).category()).isEqualTo(Category.AUTH);
    assertThat(LlmMonitor.classify(new RuntimeException("HTTP 400 - {\"error\":{\"message\":\"bad image\"}}")).category())
        .isEqualTo(Category.BAD_REQUEST);
    assertThat(LlmMonitor.classify(new RuntimeException("HTTP 502 - bad gateway")).category())
        .isEqualTo(Category.SERVER_ERROR);
    assertThat(LlmMonitor.classify(new IllegalStateException("JSON invalide")).category())
        .isEqualTo(Category.UNPARSABLE);
    assertThat(LlmMonitor.classify(new ResourceAccessException("I/O error on POST request",
        new SocketTimeoutException("Read timed out"))).category()).isEqualTo(Category.TIMEOUT);
    assertThat(LlmMonitor.classify(new RuntimeException("quelque chose")).category()).isEqualTo(Category.OTHER);
  }

  @Test
  void providerIsDerivedFromHost() {
    assertThat(LlmMonitor.providerOfHost("api.groq.com")).isEqualTo("groq");
    assertThat(LlmMonitor.providerOfHost("generativelanguage.googleapis.com")).isEqualTo("gemini");
    assertThat(LlmMonitor.providerOfHost("app")).isNull(); // Axelor : jamais observé
    assertThat(LlmMonitor.providerOfUrl("https://api.groq.com/openai")).isEqualTo("groq");
    assertThat(LlmMonitor.providerOfUrl("")).isEqualTo("llm");
  }

  @Test
  void dailyCountersAccumulateTokensAndFailuresByCategory() {
    var monitor = new LlmMonitor(false);
    monitor.recordSuccess("groq", "m", 100, 20);
    monitor.recordFailure("groq", "m", new RuntimeException("503 - high demand"));

    var lines = monitor.summary();
    assertThat(lines).hasSize(1);
    assertThat(lines.get(0)).contains("groq/m").contains("2 appel(s)").contains("1 OK").contains("1 échec(s)")
        .contains("OVERLOAD=1").contains("tokens 120").contains("entrée 100").contains("sortie 20");
  }

  @Test
  void groqQuotaHeadersAreExposedInLogs() {
    var monitor = new LlmMonitor(false);
    var h = new HttpHeaders();
    h.add("x-ratelimit-remaining-requests", "14388");
    h.add("x-ratelimit-limit-requests", "14400");
    h.add("x-ratelimit-reset-requests", "6s");
    h.add("x-ratelimit-remaining-tokens", "5900");
    h.add("x-ratelimit-limit-tokens", "6000");
    monitor.observeHeaders("groq", 200, h);

    assertThat(monitor.quotaLine("groq")).contains("14388/14400").contains("reset 6s").contains("5900/6000");
    assertThat(monitor.quotaLine("gemini")).isNull(); // Gemini n'envoie pas ces en-têtes
  }
}
