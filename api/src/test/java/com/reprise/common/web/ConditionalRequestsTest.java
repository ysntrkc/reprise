package com.reprise.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.reprise.exception.ErrorCode;
import com.reprise.exception.InvalidRequestException;

class ConditionalRequestsTest {

  @Test
  void should_returnTheVersion_when_ifMatchIsSent() {
    // Given / When / Then
    assertThat(ConditionalRequests.requireIfMatch(3)).isEqualTo(3);
  }

  @Test
  void should_refuseAsValidationFailed_when_ifMatchIsMissing() {
    // Given / When / Then
    assertThatThrownBy(() -> ConditionalRequests.requireIfMatch(null))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("If-Match header is required")
        .extracting("errorCode")
        .isEqualTo(ErrorCode.VALIDATION_FAILED);
  }
}
