package com.softstream.n2f.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LoginThrottleTest {

  @Test
  void blocksRepeatedAttemptsOnTheSameAccountFromTheSameIp() {
    var t = new LoginThrottle(2, 50);
    assertThat(t.tryAcquire("1.1.1.1", "Bob")).isTrue();
    assertThat(t.tryAcquire("1.1.1.1", "bob")).isTrue();      // l'identifiant est insensible à la casse
    assertThat(t.tryAcquire("1.1.1.1", "BOB")).isFalse();
    assertThat(t.tryAcquire("1.1.1.1", "alice")).isTrue();    // un autre compte n'est pas touché
    assertThat(t.tryAcquire("2.2.2.2", "bob")).isTrue();      // ni une autre adresse
  }

  @Test
  void successfulLoginResetsTheCounterOfThatAccount() {
    var t = new LoginThrottle(1, 50);
    assertThat(t.tryAcquire("1.1.1.1", "bob")).isTrue();
    assertThat(t.tryAcquire("1.1.1.1", "bob")).isFalse();
    t.success("1.1.1.1", "Bob");
    assertThat(t.tryAcquire("1.1.1.1", "bob")).isTrue();
  }

  @Test
  void blocksAnIpTryingManyDifferentAccounts() {
    var t = new LoginThrottle(100, 3);
    assertThat(t.tryAcquire("1.1.1.1", "a")).isTrue();
    assertThat(t.tryAcquire("1.1.1.1", "b")).isTrue();
    assertThat(t.tryAcquire("1.1.1.1", "c")).isTrue();
    assertThat(t.tryAcquire("1.1.1.1", "d")).isFalse();
  }
}
