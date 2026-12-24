package com.softstream.n2f.config;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

  @Bean
  SecretKey jwtKey(@Value("${agent.jwt-secret}") String secret) {
    if (secret.getBytes(StandardCharsets.UTF_8).length < 32) {
      throw new IllegalStateException("agent.jwt-secret doit faire au moins 32 caractères");
    }
    return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
  }

  @Bean
  JwtDecoder jwtDecoder(SecretKey key) {
    return NimbusJwtDecoder.withSecretKey(key).build();
  }

  @Bean
  JwtEncoder jwtEncoder(SecretKey key) {
    return new NimbusJwtEncoder(new ImmutableSecret<>(key));
  }

  /** Utile uniquement quand l'agent n'est pas sur la même origine qu'Axelor (dev local). */
  @Bean
  CorsConfigurationSource corsConfigurationSource(@Value("${agent.cors-origins:}") List<String> origins) {
    var c = new CorsConfiguration();
    c.setAllowedOrigins(origins.stream().filter(o -> !o.isBlank()).toList());
    c.setAllowedMethods(List.of("GET", "POST", "DELETE", "OPTIONS"));
    c.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-CSRF-Token"));
    c.setAllowCredentials(true);
    var s = new UrlBasedCorsConfigurationSource();
    s.registerCorsConfiguration("/**", c);
    return s;
  }

  @Bean
  SecurityFilterChain filterChain(HttpSecurity http,
      @Value("${agent.frame-ancestors:'self'}") String frameAncestors) throws Exception {
    return http
        .cors(Customizer.withDefaults())
        .csrf(c -> c.disable()) // API stateless en Bearer ; /auth/exchange fait son propre double-submit
        // Autorise l'affichage du widget en iframe dans Axelor (et seulement là)
        .headers(h -> h
            .frameOptions(f -> f.disable())
            .contentSecurityPolicy(c -> c.policyDirectives("frame-ancestors " + frameAncestors)))
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(a -> a
            .requestMatchers("/auth/exchange", "/auth/login", "/actuator/health", "/chat-widget.js", "/widget.html",
                "/telegram/webhook").permitAll()
            .anyRequest().authenticated())
        .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults()))
        .build();
  }
}
