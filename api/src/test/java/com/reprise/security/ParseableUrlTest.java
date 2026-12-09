package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * The constraint on its own. {@code ProdProfileDefaultsTest} drives it through a real binder, which
 * is where it earns its keep; this pins the two edges that path cannot show — that it defers to
 * {@code @NotBlank} rather than reporting a second failure for the same mistake, and that it says
 * nothing about the scheme, which is why the {@code @Pattern} beside it is not redundant.
 */
class ParseableUrlTest {

  private final ParseableUrl.ByUriComponentsBuilder validator =
      new ParseableUrl.ByUriComponentsBuilder();

  @Test
  void should_accept_when_aLinkCanBeBuiltFromTheValue() {
    // given / when / then
    assertThat(validator.isValid("https://app.reprise.io/reset-password", null)).isTrue();
    assertThat(validator.isValid("https://app.reprise.io/reset?next=%2Fhome&lang=en", null))
        .isTrue();
    assertThat(validator.isValid("https://app.reprise.io/#/reset-password", null)).isTrue();
  }

  @Test
  void should_refuse_when_theValueIsShapedRightAndParsesWrong() {
    // given / when / then: every one of these matches ^https?://\S+$, so the pattern beside this
    // constraint admits them and only a parse can tell
    assertThat(validator.isValid("https://çalışma.example/sifre-sifirla", null)).isFalse();
    assertThat(validator.isValid("https://host/reset%zz", null)).isFalse();
    assertThat(validator.isValid("https://exa|mple.com/x", null)).isFalse();
    assertThat(validator.isValid("https://[::1/x", null)).isFalse();
    assertThat(validator.isValid("https://host:notaport/x", null)).isFalse();
  }

  @Test
  void should_sayNothingAboutTheScheme_when_theValueParsesButIsNotAnAbsoluteHttpUrl() {
    // given / when / then: the reason both constraints exist. The placeholder an unset
    // APP_RESET_URL leaves behind is a perfectly good relative URI, so this constraint passes it
    // — rejecting it is the @Pattern's job, and dropping either one reopens a hole.
    assertThat(validator.isValid("${APP_RESET_URL}", null)).isTrue();
    assertThat(validator.isValid("/reset-password", null)).isTrue();
    assertThat(validator.isValid("ftp://app.reprise.io/reset", null)).isTrue();
  }

  @Test
  void should_deferToTheEmptinessConstraints_when_theValueIsNullOrBlank() {
    // given / when / then: one mistake, one message. @NotNull and @NotBlank already speak for
    // these, and a constraint that also refused them would report the same fault twice.
    assertThat(validator.isValid(null, null)).isTrue();
    assertThat(validator.isValid("", null)).isTrue();
    assertThat(validator.isValid("   ", null)).isTrue();
  }
}
