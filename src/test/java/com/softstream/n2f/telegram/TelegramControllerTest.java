package com.softstream.n2f.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.softstream.n2f.auth.AxelorSession;
import com.softstream.n2f.auth.AxelorSessionService;
import com.softstream.n2f.chat.RateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

class TelegramControllerTest {

  private final TelegramBot bot = mock(TelegramBot.class);
  private final AxelorSessionService sessions = mock(AxelorSessionService.class);
  private final TelegramLinkService links = new TelegramLinkService(sessions, 24);
  private final AxelorSession session = new AxelorSession(5, "jdoe", "abc", "tok");
  private final TelegramController controller =
      new TelegramController(bot, links, sessions, new RateLimiter(10), "s3cret-value", "@mon_bot");

  @Test
  void webhookRejectsAMissingOrWrongSecret() throws Exception {
    JsonNode update = new ObjectMapper().readTree("{\"update_id\":1}");

    assertThat(controller.webhook(null, update).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(controller.webhook("autre", update).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    verify(bot, never()).submit(update);
  }

  @Test
  void webhookAcceptsTheRightSecretAndHandsOverTheUpdate() throws Exception {
    JsonNode update = new ObjectMapper().readTree("{\"update_id\":1}");

    assertThat(controller.webhook("s3cret-value", update).getStatusCode()).isEqualTo(HttpStatus.OK);
    verify(bot).submit(update);
  }

  @Test
  void linkCodeReturnsADeepLinkToTheBotForTheLoggedInUser() {
    when(sessions.get("jti-1")).thenReturn(session);
    Jwt jwt = Jwt.withTokenValue("t").header("alg", "HS256").jti("jti-1").subject("jdoe").build();

    var res = controller.linkCode(jwt);

    String code = (String) res.get("code");
    assertThat(res.get("link")).isEqualTo("https://t.me/mon_bot?start=" + code);
    assertThat(res.get("expiresIn")).isEqualTo(600L);
    assertThat(links.redeem(code, 99)).isPresent();
  }

  @Test
  void linkCodeNeedsALiveSession() {
    when(sessions.get("jti-x")).thenReturn(null);
    Jwt jwt = Jwt.withTokenValue("t").header("alg", "HS256").jti("jti-x").subject("jdoe").build();

    assertThatThrownBy(() -> controller.linkCode(jwt))
        .isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
  }

  @Test
  void aBlankWebhookSecretRefusesToStart() {
    assertThatThrownBy(() -> new TelegramController(bot, links, sessions, new RateLimiter(10), " ", "bot"))
        .isInstanceOf(IllegalStateException.class);
  }
}
