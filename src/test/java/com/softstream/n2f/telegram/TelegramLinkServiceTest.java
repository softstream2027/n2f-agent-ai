package com.softstream.n2f.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.softstream.n2f.auth.AxelorSession;
import com.softstream.n2f.auth.AxelorSessionService;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class TelegramLinkServiceTest {

  private static final String INFO = "http://axelor/ws/public/app/info";
  private final AxelorSession session = new AxelorSession(5, "jdoe", "abc", "tok");
  private MockRestServiceServer server;

  private TelegramLinkService links(Duration codeTtl, long maxHours) {
    RestClient.Builder b = RestClient.builder();
    server = MockRestServiceServer.bindTo(b).ignoreExpectOrder(true).build();
    var sessions = new AxelorSessionService(b, "http://axelor", "/ws/public/app/info", 30);
    return new TelegramLinkService(sessions, maxHours, codeTtl);
  }

  @Test
  void aCodeLinksTheChatToTheUserSessionAndWorksOnlyOnce() {
    var svc = links(Duration.ofMinutes(10), 24);
    String code = svc.createCode(session);

    assertThat(code).hasSize(8).matches("[A-Z2-9]+");
    assertThat(svc.redeem(code, 42)).isPresent();
    assertThat(svc.get(42)).get().extracting(TelegramLinkService.Link::session).isEqualTo(session);
    assertThat(svc.redeem(code, 43)).isEmpty();        // usage unique
    assertThat(svc.get(43)).isEmpty();
  }

  @Test
  void codesTolerateLowercaseSpacesAndDashes() {
    var svc = links(Duration.ofMinutes(10), 24);
    String code = svc.createCode(session);
    String typed = (code.substring(0, 4) + " - " + code.substring(4)).toLowerCase();
    assertThat(svc.redeem(typed, 7)).isPresent();
  }

  @Test
  void unknownOrExpiredCodesAreRejected() {
    var expired = links(Duration.ofMinutes(-1), 24);
    assertThat(expired.redeem(expired.createCode(session), 1)).isEmpty();

    var svc = links(Duration.ofMinutes(10), 24);
    assertThat(svc.redeem("ZZZZZZZZ", 1)).isEmpty();
    assertThat(svc.redeem(null, 1)).isEmpty();
  }

  @Test
  void aLinkExpiresAfterTheMaximumLifetime() {
    var svc = links(Duration.ofMinutes(10), -1); // durée maximale déjà dépassée
    svc.redeem(svc.createCode(session), 42);
    assertThat(svc.get(42)).isEmpty();
  }

  @Test
  void onlyThreeActiveCodesPerUser() {
    var svc = links(Duration.ofMinutes(10), 24);
    String first = svc.createCode(session);
    svc.createCode(session);
    svc.createCode(session);
    String fourth = svc.createCode(session);

    assertThat(svc.redeem(first, 1)).isEmpty();        // le plus ancien a été retiré
    assertThat(svc.redeem(fourth, 2)).isPresent();
  }

  @Test
  void unlinkRemovesTheChat() {
    var svc = links(Duration.ofMinutes(10), 24);
    svc.redeem(svc.createCode(session), 42);
    svc.unlink(42);
    assertThat(svc.get(42)).isEmpty();
    assertThat(svc.linkedCount()).isZero();
  }

  @Test
  void keepAliveKeepsLiveSessionsAndDropsDeadOnes() {
    var svc = links(Duration.ofMinutes(10), 24);
    var alive = new AxelorSession(1, "alive", "alive-sid", "t");
    var dead = new AxelorSession(2, "dead", "dead-sid", "t");
    svc.redeem(svc.createCode(alive), 100);
    svc.redeem(svc.createCode(dead), 200);
    server.expect(requestTo(INFO)).andExpect(header("Cookie", "JSESSIONID=alive-sid"))
        .andRespond(withSuccess("{\"user\":{\"id\":1,\"login\":\"alive\"}}", MediaType.APPLICATION_JSON));
    server.expect(requestTo(INFO)).andExpect(header("Cookie", "JSESSIONID=dead-sid"))
        .andRespond(withStatus(HttpStatus.NOT_FOUND));

    svc.keepAlive();

    assertThat(svc.get(100)).isPresent();
    assertThat(svc.get(200)).isEmpty();
    server.verify();
  }
}
