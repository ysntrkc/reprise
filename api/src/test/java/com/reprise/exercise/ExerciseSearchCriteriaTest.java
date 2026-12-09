package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.reprise.common.dto.CursorRequest;
import com.reprise.exception.InvalidRequestException;

/**
 * The two wildcards are pinned against a real database in {@code ExerciseSearchIT}, where an
 * unescaped one visibly returns the whole catalogue. The escape character itself cannot be pinned
 * that way — no exercise is named with one — and it is the branch that has to run <em>first</em>,
 * so it gets a test of its own here.
 *
 * <p>The binder is tested here rather than through the web layer because it is a pure function of
 * the parameter map: every refusal it makes is one assertion rather than a request.
 */
class ExerciseSearchCriteriaTest {

  @Test
  void should_escapeTheEscapeCharacterItself_when_theQueryContainsIt() {
    // given: the user typed  a!%b  — the escape character, then a wildcard
    String typed = "a!%b";

    // when
    String pattern = ExerciseSearchCriteria.toLikePattern(typed);

    // then: the "!" is doubled and only then is the wildcard escaped, so PostgreSQL reading this
    // under ESCAPE '!' asks for those same four characters back. Measured both ways: this pattern
    // matches a row named  a!%b  and not one named  a%b , while the pattern produced without the
    // doubling — %a!%b% — matches  a%b  and not  a!%b . A user searching for one would silently
    // be shown the other.
    assertThat(pattern).isEqualTo("%a!!!%b%");
  }

  @Test
  void should_leaveABackslashAlone_when_theQueryContainsOne() {
    // The escape character was a backslash until the LIKE clause moved to "!" to route around a
    // parser bug in the IDE's SQL support. A doubling left behind here would ask PostgreSQL for
    // two backslashes, and the row named with one would stop being findable.
    assertThat(ExerciseSearchCriteria.toLikePattern("a\\b")).isEqualTo("%a\\b%");
  }

  @Test
  void should_bindEveryKnownParameter_when_allAreGiven() {
    // given / when: every field is asserted, not a sample. Five of the eight are adjacent Strings
    // in the constructor, so a pair swapped between two of them compiles and filters on the wrong
    // column — the one mistake this binder can make that nothing downstream would report.
    ExerciseSearchCriteria criteria =
        ExerciseSearchCriteria.from(
            Map.of(
                "q", new String[] {"row"},
                "equipment", new String[] {"cable"},
                "muscle", new String[] {"lats"},
                "category", new String[] {"strength"},
                "level", new String[] {"beginner"},
                "ownedOnly", new String[] {"true"},
                "cursor", new String[] {"Zm9vYmFy"},
                "limit", new String[] {"25"}));

    // then
    assertThat(criteria.q()).isEqualTo("row");
    assertThat(criteria.equipment()).isEqualTo("cable");
    assertThat(criteria.muscle()).isEqualTo("lats");
    assertThat(criteria.category()).isEqualTo("strength");
    assertThat(criteria.level()).isEqualTo("beginner");
    assertThat(criteria.ownedOnly()).isTrue();
    assertThat(criteria.cursor()).isEqualTo("Zm9vYmFy");
    assertThat(criteria.limit()).isEqualTo(25);
  }

  @Test
  void should_leaveEveryFilterUnset_when_nothingIsSent() {
    // given / when
    ExerciseSearchCriteria criteria = ExerciseSearchCriteria.from(Map.of());

    // then: an unfiltered first page, and a limit of zero — the value CursorRequest reads as
    // "unspecified" and answers with its own default
    assertThat(criteria.q()).isNull();
    assertThat(criteria.equipment()).isNull();
    assertThat(criteria.muscle()).isNull();
    assertThat(criteria.category()).isNull();
    assertThat(criteria.level()).isNull();
    assertThat(criteria.ownedOnly()).isFalse();
    assertThat(criteria.cursor()).isNull();
    assertThat(criteria.limit()).isZero();
  }

  @Test
  void should_treatABlankValueAsAbsent_when_aParameterIsSentEmpty() {
    // given: a cleared search box submits  ?q=&equipment=  rather than dropping the parameters,
    // and "" as a filter value matches nothing at all — the opposite of what the user asked for
    ExerciseSearchCriteria criteria =
        ExerciseSearchCriteria.from(
            Map.of("q", new String[] {""}, "equipment", new String[] {"  "}));

    // then
    assertThat(criteria.q()).isNull();
    assertThat(criteria.equipment()).isNull();
  }

  @Test
  void should_refuseAnUnknownParameter_when_oneIsSent() {
    // given: silently ignoring it would let a client believe a filter applied when it did not
    Map<String, String[]> parameters = Map.of("muscles", new String[] {"lats"});

    // when / then
    assertThatThrownBy(() -> ExerciseSearchCriteria.from(parameters))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("Unknown")
        .hasMessageContaining("muscles");
  }

  @Test
  void should_refuseARepeatedParameter_when_oneIsSentTwice() {
    // given: each filter takes one value, and taking the first silently would be a guess. The
    // name is a known one, so this cannot be answered by the unknown-parameter branch, and the
    // wording is asserted so that deleting this branch cannot be covered by that one either.
    Map<String, String[]> parameters = Map.of("equipment", new String[] {"cable", "barbell"});

    // when / then
    assertThatThrownBy(() -> ExerciseSearchCriteria.from(parameters))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("repeated")
        .hasMessageContaining("equipment");
  }

  @Test
  void should_refuseANonNumericLimit_when_oneIsSent() {
    // given / when / then
    assertThatThrownBy(() -> ExerciseSearchCriteria.from(Map.of("limit", new String[] {"many"})))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_refuseALimitAboveTheMaximum_when_oneIsSent() {
    // given / when / then: CursorRequest refuses rather than clamping, and this binder asks it
    // rather than restating the bound, so the two can never disagree about what the maximum is
    assertThatThrownBy(
            () ->
                ExerciseSearchCriteria.from(
                    Map.of("limit", new String[] {String.valueOf(CursorRequest.MAX_LIMIT + 1)})))
        .isInstanceOf(InvalidRequestException.class);
    assertThat(
            ExerciseSearchCriteria.from(
                    Map.of("limit", new String[] {String.valueOf(CursorRequest.MAX_LIMIT)}))
                .limit())
        .isEqualTo(CursorRequest.MAX_LIMIT);
  }

  @Test
  void should_refuseANonBooleanOwnedOnly_when_oneIsSent() {
    // given: Boolean.parseBoolean answers false to anything that is not "true", so ownedOnly=yes
    // used to serve the whole catalogue to a client that had asked for its own rows only — the
    // silently-ignored filter of specification §4.4, arriving through a parameter that is spelt
    // correctly. A malformed limit is already refused; a malformed boolean is the same mistake.
    assertThatThrownBy(() -> ExerciseSearchCriteria.from(Map.of("ownedOnly", new String[] {"yes"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("ownedOnly");

    // and: both spellings of the answer are still accepted, in any case
    assertThat(ExerciseSearchCriteria.from(Map.of("ownedOnly", new String[] {"TRUE"})).ownedOnly())
        .isTrue();
    assertThat(ExerciseSearchCriteria.from(Map.of("ownedOnly", new String[] {"false"})).ownedOnly())
        .isFalse();
  }
}
