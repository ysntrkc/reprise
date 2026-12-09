package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.apitoken.ApiScope;

class PendingRequestsTest {

  private static final UUID ALICE = UUID.randomUUID();
  private static final UUID BOB = UUID.randomUUID();

  private final MutableClock clock = new MutableClock();
  private final PendingRequests requests = new PendingRequests(clock);

  private PendingRequest fresh() {
    VerifiedClient client = new VerifiedClient("https://c/x", "C", "c", "https://c/cb", "c", false);
    return new PendingRequest(
        null,
        client,
        "s",
        "ch",
        "https://r/mcp",
        Set.of(ApiScope.SESSIONS_READ),
        List.of(),
        clock.instant().plus(Duration.ofMinutes(10)),
        null);
  }

  @Test
  void should_bindToFirstReader_when_claimed() {
    // Given
    String id = requests.put(fresh());

    // When
    var first = requests.claim(id, ALICE);

    // Then
    assertThat(first).isPresent();
    assertThat(first.get().boundUser()).isEqualTo(ALICE);
    assertThat(requests.claim(id, ALICE)).isPresent();
  }

  @Test
  void should_hideFromAnotherUser_when_alreadyBound() {
    // Given
    String id = requests.put(fresh());
    requests.claim(id, ALICE);

    // When / Then
    assertThat(requests.claim(id, BOB)).isEmpty();
  }

  @Test
  void should_consumeOnce_when_approvedTwice() {
    // Given
    String id = requests.put(fresh());
    requests.claim(id, ALICE);

    // When / Then
    assertThat(requests.consume(id, ALICE)).isPresent();
    assertThat(requests.consume(id, ALICE)).isEmpty();
  }

  @Test
  void should_notConsume_when_otherUser() {
    // Given
    String id = requests.put(fresh());
    requests.claim(id, ALICE);

    // When / Then
    assertThat(requests.consume(id, BOB)).isEmpty();
    assertThat(requests.consume(id, ALICE)).isPresent();
  }

  @Test
  void should_notConsume_when_neverClaimed() {
    // Given
    String id = requests.put(fresh());

    // When / Then
    assertThat(requests.consume(id, ALICE)).isEmpty();
  }

  @Test
  void should_expire_when_tenMinutesPass() {
    // Given
    String id = requests.put(fresh());
    requests.claim(id, ALICE);

    // When
    clock.advance(Duration.ofMinutes(10));

    // Then
    assertThat(requests.claim(id, ALICE)).isEmpty();
    assertThat(requests.consume(id, ALICE)).isEmpty();
  }

  @Test
  void should_notExtendLife_when_claimedLate() {
    // Given
    String id = requests.put(fresh());
    clock.advance(Duration.ofMinutes(9));
    requests.claim(id, ALICE);

    // When
    clock.advance(Duration.ofMinutes(2));

    // Then
    assertThat(requests.claim(id, ALICE)).isEmpty();
  }

  @Test
  void should_issueDistinctUnguessableIds() {
    // Given / When
    Set<String> ids = new HashSet<>();
    for (int i = 0; i < 1000; i++) {
      ids.add(requests.put(fresh()));
    }

    // Then
    assertThat(ids).hasSize(1000).allMatch(id -> id.matches("[A-Za-z0-9_-]{22}"));
  }

  @Test
  void should_dropOnlyBoundRequestsOfThatUser_when_userForgotten() {
    // Given
    String alices = requests.put(fresh());
    String bobs = requests.put(fresh());
    requests.claim(alices, ALICE);
    requests.claim(bobs, BOB);

    // When
    requests.forgetUser(ALICE);

    // Then
    assertThat(requests.claim(alices, ALICE)).isEmpty();
    assertThat(requests.claim(bobs, BOB)).isPresent();
  }
}
