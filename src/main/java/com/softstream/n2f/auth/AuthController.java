package com.softstream.n2f.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class AuthController {

  /** Le mot de passe ne doit jamais apparaître dans un log : toString() le masque. */
  public record LoginRequest(@NotBlank @Size(max = 200) String username, @NotBlank @Size(max = 200) String password) {
    @Override
    public String toString() {
      return "LoginRequest[username=" + username + ", password=***]";
    }
  }

  private final AxelorSessionService sessions;
  private final JwtEncoder encoder;
  private final LoginThrottle throttle;

  public AuthController(AxelorSessionService sessions, JwtEncoder encoder, LoginThrottle throttle) {
    this.sessions = sessions;
    this.encoder = encoder;
    this.throttle = throttle;
  }

  /**
   * Navigateur : échange la session Axelor (cookies JSESSIONID + CSRF-TOKEN) contre un JWT court.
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
    return issue(sessions.validate(jsessionId, csrfCookie));
  }

  /**
   * Application mobile : identifiants Axelor de l'utilisateur -> session Axelor ouverte par l'agent -> JWT court.
   * Même niveau de droits que dans le navigateur (l'agent agit avec la session de l'utilisateur).
   */
  @PostMapping("/auth/login")
  public Map<String, Object> login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
    String ip = http.getRemoteAddr();
    if (!throttle.tryAcquire(ip, req.username())) {
      throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Trop de tentatives, réessayez dans quelques minutes");
    }
    AxelorSession s = sessions.login(req.username(), req.password());
    throttle.success(ip, req.username());
    return issue(s);
  }

  @PostMapping("/auth/logout")
  public Map<String, String> logout(@AuthenticationPrincipal Jwt jwt) {
    sessions.remove(jwt.getId());
    return Map.of("status", "ok");
  }

  private Map<String, Object> issue(AxelorSession s) {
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
}
