package com.softstream.n2f.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class CorsConfigTest {

  private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/exchange");

  @Test
  void configuredAxelorOriginIsAcceptedAndOthersAreRejected() {
    var source = new SecurityConfig().corsConfigurationSource(List.of("https://axelor.exemple.org"));
    var cfg = source.getCorsConfiguration(request);

    assertThat(cfg).isNotNull();
    assertThat(cfg.checkOrigin("https://axelor.exemple.org")).isEqualTo("https://axelor.exemple.org");
    assertThat(cfg.checkOrigin("https://evil.example")).isNull();
    assertThat(cfg.getAllowCredentials()).isTrue();
    assertThat(cfg.getAllowedHeaders()).contains("Authorization", "X-CSRF-Token", "Content-Type");
  }

  @Test
  void noConfiguredOriginMeansNoCrossOriginAccess() {
    var cfg = new SecurityConfig().corsConfigurationSource(List.of("")).getCorsConfiguration(request);

    assertThat(cfg).isNotNull();
    assertThat(cfg.checkOrigin("https://axelor.exemple.org")).isNull();
  }
}
