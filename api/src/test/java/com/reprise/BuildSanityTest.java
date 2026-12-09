package com.reprise;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class BuildSanityTest {

  @Test
  void should_runOnJava25_when_toolchainConfigured() {
    // given / when
    int major = Runtime.version().feature();

    // then
    assertThat(major).isEqualTo(25);
  }

  @Test
  void should_notHaveH2OnClasspath_when_buildExcludesIt() {
    // given / when / then
    assertThatThrownBy(() -> Class.forName("org.h2.Driver"))
        .isInstanceOf(ClassNotFoundException.class);
  }
}
