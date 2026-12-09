package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MarkdownTextTest {

  @Test
  void should_returnNoParagraphs_when_theTextIsNullOrBlank() {
    // given / when / then
    assertThat(MarkdownText.paragraphs(null)).isEmpty();
    assertThat(MarkdownText.paragraphs(" \n\n  ")).isEmpty();
  }

  @Test
  void should_splitOnBlankLines_when_theTextHasParagraphs() {
    // given: wger's real shape — paragraphs separated by blank lines, CRLF endings
    String md = "Place a barbell on the floor.\r\n\r\nBend at the waist,\ngrip the bar.\n\n\n";

    // when / then: one element per paragraph, single newlines joined with a space
    assertThat(MarkdownText.paragraphs(md))
        .containsExactly("Place a barbell on the floor.", "Bend at the waist, grip the bar.");
  }

  @Test
  void should_splitEachListItem_when_aNumberedListHasNoBlankLines() {
    // given
    String md =
        "1. Stand facing away from a bench.\n2. Extend one leg backwards.\n3. Lower yourself.";

    // when / then
    assertThat(MarkdownText.paragraphs(md))
        .containsExactly(
            "Stand facing away from a bench.", "Extend one leg backwards.", "Lower yourself.");
  }

  @Test
  void should_joinContinuationLines_when_aListItemWraps() {
    // given
    String md =
        "* **Purpose:** Improves posture.\n"
            + "* **Starting Position:**\n"
            + "  Stand with feet apart. Hinge forward\n"
            + "  at the hips.\n"
            + "* **Y (Arms up):**\n"
            + "  Extend both arms.";

    // when / then
    assertThat(MarkdownText.paragraphs(md))
        .containsExactly(
            "Purpose: Improves posture.",
            "Starting Position: Stand with feet apart. Hinge forward at the hips.",
            "Y (Arms up): Extend both arms.");
  }

  @Test
  void should_keepSingleNewlinesJoined_when_noLineIsAListItem() {
    // given / when / then
    assertThat(MarkdownText.paragraphs("Bend at the waist,\ngrip the bar."))
        .containsExactly("Bend at the waist, grip the bar.");
  }

  @Test
  void should_dropListAndHeadingMarkers_when_aParagraphStartsWithOne() {
    // given / when / then
    assertThat(MarkdownText.paragraphs("- Keep your back straight\n\n1. Breathe out\n\n## Setup"))
        .containsExactly("Keep your back straight", "Breathe out", "Setup");
  }

  @Test
  void should_keepTheLinkText_when_aMarkdownLinkIsPresent() {
    // given / when / then
    assertThat(MarkdownText.paragraphs("See [this video](https://example.com/v) first."))
        .containsExactly("See this video first.");
  }

  @Test
  void should_removeEmphasisAndTags_when_theyWrapWords() {
    // given / when / then
    assertThat(MarkdownText.paragraphs("Do **not** lock _your_ knees <b>ever</b>."))
        .containsExactly("Do not lock your knees ever.");
  }

  @Test
  void should_keepABareUrlAndUnderscoresInsideWords_when_notEmphasis() {
    // given / when / then
    assertThat(MarkdownText.paragraphs("As shown here: https://www.youtube.com/watch?v=vj2w_851"))
        .containsExactly("As shown here: https://www.youtube.com/watch?v=vj2w_851");
  }

  @Test
  void should_decodeHtmlEntities_when_theTextContainsThem() {
    // given / when / then
    assertThat(MarkdownText.paragraphs("Hold&nbsp;30&nbsp;s &amp; breathe &quot;slowly&quot;"))
        .containsExactly("Hold 30 s & breathe \"slowly\"");
  }

  @Test
  void should_decodeAmpersandLast_when_anEntityIsEscaped() {
    // given / when / then
    assertThat(MarkdownText.paragraphs("Type &amp;nbsp; literally"))
        .containsExactly("Type &nbsp; literally");
  }
}
