package com.softstream.n2f.auth;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class AuthController {

  private final AxelorSessionService sessions;
  private final JwtEncoder encoder;

  public AuthController(AxelorSessionService sessions, JwtEncoder encoder) {
    this.sessions = sessions;
    this.encoder = encoder;
  }

  /**
   * Échange la session Axelor (cookies JSESSIONID + CSRF-TOKEN) contre un JWT court.
   * Double-submit : l'en-tête X-CSRF-Token doit égaler le cookie CSRF-TOKEN, ce que seul
   * du JS de la même origine qu'Axelor peut produire.
   */
  @PostMapping("/auth/exchange")
  public Map<String, Object> exchange(
      @CookieValue(name = "JSESSIONID", required = false) String jsessionId,
      @CookieValue(name = "CSRF-TOKEN", required = false) String csrfCookie,
      @RequestHeader(name = "X-CSRF-Token", required = false) String csrfHeader) {

    if (jsessionId == null || csrfCookie == null || !csrfCookie.equals(csrfHeader)) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session ou jeton CSRF manquant");
    }

    AxelorSession s = sessions.validate(jsessionId, csrfCookie);
    String jti = UUID.randomUUID().toString();
    sessions.save(jti, s);

    Instant now = Instant.now();
    JwtClaimsSet claims = JwtClaimsSet.builder()
        .issuer("axelor-ai-agent")
        .subject(s.login())
        .id(jti)
        .claim("userId", s.userId())
        .issuedAt(now)
        .expiresAt(now.plus(sessions.ttl()))
        .build();

    String token = encoder.encode(
        JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();

    return Map.of("access_token", token, "token_type", "Bearer", "expires_in", sessions.ttl().toSeconds());
  }

  @PostMapping("/auth/logout")
  public Map<String, String> logout(@AuthenticationPrincipal Jwt jwt) {
    sessions.remove(jwt.getId());
    return Map.of("status", "ok");
  }
}
