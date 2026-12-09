package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The {@code types} parameter is how a client says what it can read, and it is the one parameter on
 * the feed whose wrong answer is silent: a type dropped here is not an error the client can see, it
 * is a table that stays empty. Every branch is pinned for that reason.
 */
class RequestedTypesTest {

  @Test
  void should_readEveryType_when_theParameterIsAbsent() {
    // given / when: a client built before this parameter existed sends nothing
    Set<SyncEntityType> parsed = RequestedTypes.parse(null);

    // then: absent must mean "everything", or shipping this would empty the feed for every client
    // that has not been rebuilt
    assertThat(parsed).containsExactlyInAnyOrder(SyncEntityType.values());
  }

  @Test
  void should_readEveryType_when_theParameterIsBlank() {
    // given / when: `types=` — a client that built the query string from an empty list
    Set<SyncEntityType> parsed = RequestedTypes.parse("  ");

    // then
    assertThat(parsed).containsExactlyInAnyOrder(SyncEntityType.values());
  }

  @Test
  void should_readOnlyTheNamedTypes_when_theParameterListsSome() {
    // given / when
    Set<SyncEntityType> parsed = RequestedTypes.parse("ROUTINE,PLACE");

    // then
    assertThat(parsed).containsExactlyInAnyOrder(SyncEntityType.ROUTINE, SyncEntityType.PLACE);
  }

  @Test
  void should_parseBothSymptomTypes_when_theClientNamesThem() {
    // Given/When
    Set<SyncEntityType> parsed = RequestedTypes.parse("SYMPTOM_ENTRY,SYMPTOM_ISSUE");

    // Then
    assertThat(parsed)
        .containsExactlyInAnyOrder(SyncEntityType.SYMPTOM_ENTRY, SyncEntityType.SYMPTOM_ISSUE);
  }

  @Test
  void should_toleratePaddingAndEmptySegments_when_theListIsUntidy() {
    // given / when: a client joining an array with ", " is not a client to reject
    Set<SyncEntityType> parsed = RequestedTypes.parse(" ROUTINE , , PLACE ");

    // then
    assertThat(parsed).containsExactlyInAnyOrder(SyncEntityType.ROUTINE, SyncEntityType.PLACE);
  }

  @Test
  void should_ignoreTheUnknownName_when_theCallerNamesATypeThisServerDoesNotHave() {
    // given / when: a client deployed ahead of the server. Rejecting this with a 400 would break
    // the only direction of skew this parameter exists to survive.
    Set<SyncEntityType> parsed = RequestedTypes.parse("ROUTINE,BODY_MEASUREMENT");

    // then
    assertThat(parsed).containsExactly(SyncEntityType.ROUTINE);
  }

  @Test
  void should_readNothing_when_everyNameIsUnknown() {
    // given / when: the same skew taken to its end. This must NOT collapse into "everything":
    // sending a client types it has just said it cannot read is the failure being removed.
    Set<SyncEntityType> parsed = RequestedTypes.parse("BODY_MEASUREMENT");

    // then
    assertThat(parsed).isEmpty();
  }

  @Test
  void should_notMatchLowercase_when_theCallerSendsTheWrongCase() {
    // given / when: the enum goes out uppercase on every other route; accepting a second spelling
    // here would make the wire format two formats
    Set<SyncEntityType> parsed = RequestedTypes.parse("routine");

    // then
    assertThat(parsed).isEmpty();
  }
}
