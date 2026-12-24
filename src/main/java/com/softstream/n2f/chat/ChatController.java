package com.softstream.n2f.chat;

import com.softstream.n2f.auth.AxelorSession;
import com.softstream.n2f.auth.AxelorSessionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class ChatController {

  private static final java.util.regex.Pattern ID = java.util.regex.Pattern.compile("[A-Za-z0-9-]{1,64}");

  public record ChatRequest(
      @NotBlank @Size(max = 2000) String message,
      @Pattern(regexp = "[A-Za-z0-9-]{1,64}") String conversationId) {}

  private final AxelorSessionService sessions;
  private final RateLimiter limiter;
  private final ChatService chat;

  public ChatController(AxelorSessionService sessions, RateLimiter limiter, ChatService chat) {
    this.sessions = sessions;
    this.limiter = limiter;
    this.chat = chat;
  }

  @PostMapping("/api/chat")
  public Map<String, String> chat(@Valid @RequestBody ChatRequest req, @AuthenticationPrincipal Jwt jwt) {
    AxelorSession s = requireSession(jwt);
    if (!limiter.tryAcquire(s.userId())) {
      throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Trop de requêtes");
    }
    return Map.of("answer", chat.ask(s, req.conversationId(), req.message()));
  }

  @DeleteMapping("/api/chat/{conversationId}")
  public Map<String, String> reset(@PathVariable String conversationId, @AuthenticationPrincipal Jwt jwt) {
    if (!ID.matcher(conversationId).matches()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "conversationId invalide");
    }
    chat.reset(requireSession(jwt), conversationId);
    return Map.of("status", "ok");
  }

  private AxelorSession requireSession(Jwt jwt) {
    AxelorSession s = sessions.get(jwt.getId());
    if (s == null) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session expirée, reconnectez-vous");
    }
    return s;
  }
}
