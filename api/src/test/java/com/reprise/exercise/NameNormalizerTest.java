package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NameNormalizerTest {

  private final Locale original = Locale.getDefault();

  @AfterEach
  void restoreLocale() {
    Locale.setDefault(original);
  }

  @Test
  void should_foldCase_when_theNameIsMixedCase() {
    // given / when / then
    assertThat(NameNormalizer.normalize("Seated Cable Rows")).isEqualTo("seated cable rows");
  }

  @Test
  void should_foldTheSameWay_when_theDefaultLocaleIsTurkish() {
    // given: the deployment's default zone is Europe/Istanbul, and in a Turkish locale
    // "I".toLowerCase() is "ı" — a dotless i that matches nothing a query folded with ROOT
    Locale.setDefault(Locale.forLanguageTag("tr"));

    // when
    String normalized = NameNormalizer.normalize("INCLINE Bench Press");

    // then
    assertThat(normalized).isEqualTo("incline bench press");
  }

  @Test
  void should_stripDiacritics_when_theNameCarriesThem() {
    // given / when / then: a user typing "bicep" should find an exercise they saved as "Bíceps"
    assertThat(NameNormalizer.normalize("Bíceps Curl")).isEqualTo("biceps curl");
  }

  @Test
  void should_collapseWhitespace_when_theNameIsPaddedOrDoubleSpaced() {
    // given / when / then
    assertThat(NameNormalizer.normalize("  Barbell   Squat \n")).isEqualTo("barbell squat");
  }

  @ParameterizedTest
  @ValueSource(ints = {0x00A0, 0x2007, 0x202F, 0x2003, 0x0085})
  void should_collapseTheSeparator_when_itIsNotAnAsciiSpace(int separator) {
    // given: a name pasted from a web page carries a separator that renders exactly like the space
    // a searcher types. Java's \s is ASCII-only, so an unwidened fold keeps the two apart —
    // silently, which is the failure mode this column exists to prevent. The passing case is
    // idx_exercises_owner_name: it compares for equality, so one owner could hold two live rows
    // whose names no human can tell apart. Code points rather than literals in the source because
    // every one of these is invisible on the page.
    String pasted = "Barbell" + Character.toString(separator) + "Squat";

    // when
    String normalized = NameNormalizer.normalize(pasted);

    // then: equal to the typed spelling rather than to a literal — that both spellings land on one
    // value is the property that matters, and the literal it lands on is pinned above
    assertThat(normalized).isEqualTo(NameNormalizer.normalize("Barbell Squat"));
  }

  @Test
  void should_rejectABlankName_when_normalisingWouldProduceNothing() {
    // given / when / then: the column is NOT NULL, and a name that normalises to nothing is a
    // caller bug rather than client input — validation rejects a blank name first
    assertThatThrownBy(() -> NameNormalizer.normalize("   "))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
