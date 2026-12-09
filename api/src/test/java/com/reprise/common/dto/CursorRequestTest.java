package com.reprise.common.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.reprise.exception.InvalidRequestException;

class CursorRequestTest {

  @Test
  void should_applyDefaultLimit_when_requestOmitsIt() {
    // given / when
    CursorRequest request = new CursorRequest(null, 0);

    // then
    assertThat(request.limit()).isEqualTo(CursorRequest.DEFAULT_LIMIT);
  }

  @Test
  void should_keepTheRequestedLimitAndCursor_when_limitIsWithinRange() {
    // given / when
    CursorRequest request = new CursorRequest("Zm9vYmFy", 10);

    // then: normalisation only fills in the unspecified limit, it never overrides a stated one
    assertThat(request.limit()).isEqualTo(10);
    assertThat(request.cursor()).isEqualTo("Zm9vYmFy");
  }

  @Test
  void should_acceptRequest_when_limitIsExactlyTheMaximum() {
    // given / when / then: the boundary itself is legal
    assertThat(new CursorRequest(null, CursorRequest.MAX_LIMIT).limit())
        .isEqualTo(CursorRequest.MAX_LIMIT);
  }

  @Test
  void should_rejectRequest_when_limitExceedsMaximum() {
    // given / when / then: never silently clamped
    assertThatThrownBy(() -> new CursorRequest(null, CursorRequest.MAX_LIMIT + 1))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_rejectRequest_when_limitIsNegative() {
    // given / when / then
    assertThatThrownBy(() -> new CursorRequest(null, -1))
        .isInstanceOf(InvalidRequestException.class);
  }
}
