package com.softstream.n2f.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

class AxelorSessionServiceTest {

  private static final String INFO = "http://axelor/ws/public/app/info";

  private MockRestServiceServer server;

  private AxelorSessionService service(long ttlMinutes) {
    RestClient.Builder b = RestClient.builder();
    server = MockRestServiceServer.bindTo(b).build();
    return new AxelorSessionService(b, "http://axelor", "/ws/public/app/info", ttlMinutes);
  }

  @Test
  void validSessionReturnsUser() {
    var svc = service(30);
    server.expect(requestTo(INFO)).andExpect(header("Cookie", "JSESSIONID=abc"))
        .andRespond(withSuccess("{\"user\":{\"id\":1,\"login\":\"admin\"}}", MediaType.APPLICATION_JSON));

    AxelorSession s = svc.validate("abc", "tok");
    assertThat(s.userId()).isEqualTo(1);
    assertThat(s.login()).isEqualTo("admin");
    assertThat(s.csrf()).isEqualTo("tok");
  }

  @Test
  void anonymousInfoWithoutUserIsRejected() {
    var svc = service(30);
    server.expect(requestTo(INFO)).andRespond(withSuccess("{\"features\":{}}", MediaType.APPLICATION_JSON));
    assertUnauthorized(svc);
  }

  @Test
  void notFoundOrHtmlIsRejected() {
    var svc = service(30);
    server.expect(requestTo(INFO)).andRespond(withStatus(HttpStatus.NOT_FOUND));
    assertUnauthorized(svc);

    var svc2 = service(30);
    server.expect(requestTo(INFO)).andRespond(withSuccess("<html>login</html>", MediaType.TEXT_HTML));
    assertUnauthorized(svc2);
  }

  @Test
  void storedSessionIsReturnedThenRemoved() {
    var svc = service(30);
    var s = new AxelorSession(1, "admin", "abc", "tok");
    svc.save("jti-1", s);
    assertThat(svc.get("jti-1")).isEqualTo(s);
    svc.remove("jti-1");
    assertThat(svc.get("jti-1")).isNull();
  }

  @Test
  void expiredSessionIsNotReturned() {
    var svc = service(-1); // TTL négatif : déjà expirée
    svc.save("jti-1", new AxelorSession(1, "admin", "abc", "tok"));
    assertThat(svc.get("jti-1")).isNull();
  }

  @Test
  void loginOpensAnAxelorSessionFromTheCallbackCookies() {
    var svc = service(30);
    server.expect(requestTo("http://axelor/callback"))
        .andExpect(jsonPath("$.username").value("jdoe"))
        .andExpect(jsonPath("$.password").value("secret"))
        .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON)
            .header("Set-Cookie", "JSESSIONID=abc; Path=/; HttpOnly", "CSRF-TOKEN=tok; Path=/"));
    server.expect(requestTo(INFO)).andExpect(header("Cookie", "JSESSIONID=abc"))
        .andRespond(withSuccess("{\"user\":{\"id\":5,\"login\":\"jdoe\"}}", MediaType.APPLICATION_JSON));

    AxelorSession s = svc.login("jdoe", "secret");

    assertThat(s.userId()).isEqualTo(5);
    assertThat(s.login()).isEqualTo("jdoe");
    assertThat(s.jsessionId()).isEqualTo("abc");
    assertThat(s.csrf()).isEqualTo("tok");
    server.verify();
  }

  @Test
  void loginFetchesTheCsrfTokenFromAnAuthenticatedRequestWhenTheCallbackDoesNotSendIt() {
    var svc = service(30);
    server.expect(requestTo("http://axelor/callback"))
        .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON).header("Set-Cookie", "JSESSIONID=abc; Path=/"));
    server.expect(requestTo(INFO))
        .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON).header("Set-Cookie", "CSRF-TOKEN=tok2; Path=/"));
    server.expect(requestTo(INFO))
        .andRespond(withSuccess("{\"user\":{\"id\":5,\"login\":\"jdoe\"}}", MediaType.APPLICATION_JSON));

    assertThat(svc.login("jdoe", "secret").csrf()).isEqualTo("tok2");
  }

  @Test
  void loginFailuresAreMappedWithoutLeakingDetails() {
    var svc = service(30);
    server.expect(requestTo("http://axelor/callback")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
    assertThatThrownBy(() -> svc.login("jdoe", "mauvais"))
        .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
          assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
          assertThat(e.getReason()).isEqualTo("Identifiants invalides").doesNotContain("mauvais");
        });

    var svc2 = service(30);
    server.expect(requestTo("http://axelor/callback")).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON)); // sans cookie
    assertThatThrownBy(() -> svc2.login("jdoe", "x"))
        .isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));

    var svc3 = service(30);
    server.expect(requestTo("http://axelor/callback")).andRespond(withServerError());
    assertThatThrownBy(() -> svc3.login("jdoe", "x"))
        .isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));
  }

  @Test
  void isAliveReflectsTheAxelorSession() {
    var svc = service(30);
    var s = new AxelorSession(1, "admin", "abc", "tok");
    server.expect(requestTo(INFO)).andRespond(withSuccess("{\"user\":{\"id\":1,\"login\":\"admin\"}}", MediaType.APPLICATION_JSON));
    assertThat(svc.isAlive(s)).isTrue();

    var svc2 = service(30);
    server.expect(requestTo(INFO)).andRespond(withStatus(HttpStatus.NOT_FOUND));
    assertThat(svc2.isAlive(s)).isFalse();
  }

  private static void assertUnauthorized(AxelorSessionService svc) {
    assertThatThrownBy(() -> svc.validate("abc", "tok"))
        .isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
  }
}
