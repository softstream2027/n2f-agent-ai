package com.softstream.n2f.receipt;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PendingScanStoreTest {

  private static final byte[] IMG = {1, 2, 3};

  @Test
  void scanCanBeTakenOnlyOnceAndOnlyByItsOwner() {
    var store = new PendingScanStore(15);
    String id = store.put(1, IMG, "image/jpeg");

    assertThat(store.take(id, 2)).isEmpty();          // autre utilisateur
    assertThat(store.take(id, 1)).isPresent();        // propriétaire
    assertThat(store.take(id, 1)).isEmpty();          // usage unique
  }

  @Test
  void restoreAllowsRetryAfterFailure() {
    var store = new PendingScanStore(15);
    String id = store.put(1, IMG, "image/jpeg");
    var p = store.take(id, 1).orElseThrow();
    store.restore(id, p);
    assertThat(store.take(id, 1)).isPresent();
  }

  @Test
  void expiredScansAreNotReturned() {
    var store = new PendingScanStore(-1);
    String id = store.put(1, IMG, "image/jpeg");
    assertThat(store.take(id, 1)).isEmpty();
  }

  @Test
  void oldestScanOfAUserIsEvictedBeyondTheCap() {
    var store = new PendingScanStore(15);
    String first = store.put(1, IMG, "image/jpeg");
    for (int i = 0; i < PendingScanStore.MAX_PER_USER; i++) store.put(1, IMG, "image/jpeg");
    String other = store.put(2, IMG, "image/jpeg");

    assertThat(store.take(first, 1)).isEmpty();       // évincé
    assertThat(store.take(other, 2)).isPresent();     // l'autre utilisateur n'est pas touché
  }

  @Test
  void discardRemovesOnlyOwnScan() {
    var store = new PendingScanStore(15);
    String id = store.put(1, IMG, "image/jpeg");
    assertThat(store.discard(id, 2)).isFalse();
    assertThat(store.discard(id, 1)).isTrue();
  }
}
