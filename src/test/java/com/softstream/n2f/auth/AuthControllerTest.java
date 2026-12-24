package com.softstream.n2f.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

class AuthControllerTest {

  private static final SecretKeySpec KEY =
      new SecretKeySpec("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8), "HmacSHA256");

  private MockRestServiceServer server;
  private AxelorSessionService sessions;
  private AuthController controller;

  @BeforeEach
  void setUp() {
    RestClient.Builder b = RestClient.builder();
    server = MockRestServiceServer.bindTo(b).build();
    sessions = new AxelorSessionService(b, "http://axelor", "/ws/public/app/info", 30);
    controller = new AuthController(sessions, new NimbusJwtEncoder(new ImmutableSecret<>(KEY)), new LoginThrottle());
  }

  @Test
  void missingCookiesOrCsrfMismatchAreRejected() {
    assertUnauthorized(null, "tok", "tok");
    assertUnauthorized("abc", null, null);
    assertUnauthorized("abc", "tok", null);
    assertUnauthorized("abc", "tok", "autre");
  }

  @Test
  void exchangeIssuesJwtWithoutSessionSecretsAndStoresSession() {
    server.expect(org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo("http://axelor/ws/public/app/info"))
        .andRespond(withSuccess("{\"user\":{\"id\":5,\"login\":\"jdoe\"}}", MediaType.APPLICATION_JSON));

    var res = controller.exchange("abc", "tok", "tok");
    String token = (String) res.get("access_token");

    var jwt = NimbusJwtDecoder.withSecretKey(KEY).build().decode(token);
    assertThat(jwt.getSubject()).isEqualTo("jdoe");
    assertThat(jwt.<Number>getClaim("userId").longValue()).isEqualTo(5);
    assertThat(sessions.get(jwt.getId())).isNotNull();
    // Le JSESSIONID ne doit jamais figurer dans le jeton
    assertThat(token).doesNotContain("abc");
    assertThat(jwt.getClaims().toString()).doesNotContain("abc");
  }

  @Test
  void loginIssuesAJwtThatContainsNeitherThePasswordNorTheSession() {
    server.expect(requestTo("http://axelor/callback"))
        .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON)
            .header("Set-Cookie", "JSESSIONID=abc; Path=/", "CSRF-TOKEN=tok; Path=/"));
    server.expect(requestTo("http://axelor/ws/public/app/info"))
        .andRespond(withSuccess("{\"user\":{\"id\":5,\"login\":\"jdoe\"}}", MediaType.APPLICATION_JSON));

    var res = controller.login(new AuthController.LoginRequest("jdoe", "s3cret"), new MockHttpServletRequest());
    String token = (String) res.get("access_token");

    var jwt = NimbusJwtDecoder.withSecretKey(KEY).build().decode(token);
    assertThat(jwt.getSubject()).isEqualTo("jdoe");
    assertThat(sessions.get(jwt.getId())).isNotNull();
    assertThat(token).doesNotContain("s3cret").doesNotContain("abc");
    assertThat(jwt.getClaims().toString()).doesNotContain("s3cret").doesNotContain("abc");
  }

  @Test
  void repeatedLoginAttemptsAreThrottled() {
    var strict = new AuthController(sessions, new NimbusJwtEncoder(new ImmutableSecret<>(KEY)), new LoginThrottle(1, 10));
    server.expect(requestTo("http://axelor/callback")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
    var request = new MockHttpServletRequest();

    assertThatThrownBy(() -> strict.login(new AuthController.LoginRequest("jdoe", "x"), request))
        .isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
    assertThatThrownBy(() -> strict.login(new AuthController.LoginRequest("jdoe", "x"), request))
        .isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
  }

  @Test
  void loginRequestNeverPrintsThePassword() {
    assertThat(new AuthController.LoginRequest("jdoe", "s3cret").toString()).contains("jdoe").doesNotContain("s3cret");
  }

  private void assertUnauthorized(String sid, String csrfCookie, String csrfHeader) {
    assertThatThrownBy(() -> controller.exchange(sid, csrfCookie, csrfHeader))
        .isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
  }
}
