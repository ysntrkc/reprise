package com.reprise.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class SubscriptionLabelTest {

  static Stream<Arguments> userAgents() {
    return Stream.of(
        Arguments.of(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) "
                + "Chrome/131.0.0.0 Mobile Safari/537.36",
            "Chrome · Android"),
        Arguments.of(
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 "
                + "(KHTML, like Gecko) CriOS/131.0.6778.73 Mobile/15E148 Safari/604.1",
            "Chrome · iPhone"),
        Arguments.of(
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 "
                + "(KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1",
            "Safari · iPhone"),
        Arguments.of(
            "Mozilla/5.0 (iPad; CPU OS 18_1 like Mac OS X) AppleWebKit/605.1.15 "
                + "(KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1",
            "Safari · iPad"),
        Arguments.of(
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 "
                + "(KHTML, like Gecko) Version/18.1 Safari/605.1.15",
            "Safari · macOS"),
        Arguments.of(
            "Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0",
            "Firefox · Linux"),
        Arguments.of(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                + "Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0",
            "Edge · Windows"),
        Arguments.of(
            "Mozilla/5.0 (Linux; Android 14; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) "
                + "SamsungBrowser/26.0 Chrome/122.0.0.0 Mobile Safari/537.36",
            "Samsung Internet · Android"),
        Arguments.of(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                + "Chrome/131.0.0.0 Safari/537.36 OPR/116.0.0.0",
            "Opera · Windows"));
  }

  @ParameterizedTest
  @MethodSource("userAgents")
  void should_showBrowserAndPlatform_when_bothAreRecognised(String userAgent, String expected) {
    // Given / When / Then
    assertThat(SubscriptionLabel.fromUserAgent(userAgent)).isEqualTo(expected);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"  ", "UnknownAgent/1.0"})
  void should_showBrowser_when_neitherPartIsRecognised(String userAgent) {
    // Given / When / Then
    assertThat(SubscriptionLabel.fromUserAgent(userAgent)).isEqualTo("Browser");
  }

  static Stream<Arguments> partialUserAgents() {
    return Stream.of(
        Arguments.of("ExampleBrowser/1.0 (Windows NT 10.0)", "Windows"),
        Arguments.of("Firefox/133.0", "Firefox"));
  }

  @ParameterizedTest
  @MethodSource("partialUserAgents")
  void should_showOnlyTheKnownPart_when_theOtherIsUnrecognised(String userAgent, String expected) {
    // Given / When / Then: either known part stands alone, without a separator or placeholder.
    assertThat(SubscriptionLabel.fromUserAgent(userAgent)).isEqualTo(expected);
  }
}
