package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;

import com.reprise.common.util.UuidV7;
import com.reprise.sync.dto.request.MutationRequest;
import com.reprise.sync.dto.request.PushRequest;

/** BR-09: a single push carries at most 500 mutations, and over that is a 400. */
class PushRequestValidationTest {

  private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

  @Test
  void should_accept_when_theBatchIsAtTheLimit() {
    // given
    PushRequest request = batchOf(PushRequest.MAX_MUTATIONS);

    // when / then
    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  void should_refuse_when_theBatchExceedsTheLimit() {
    // given: one over BR-09
    PushRequest request = batchOf(PushRequest.MAX_MUTATIONS + 1);

    // when
    Set<?> violations = validator.validate(request);

    // then
    assertThat(violations).hasSize(1);
  }

  @Test
  void should_refuse_when_theBatchIsEmpty() {
    // given: a push with nothing in it is a client bug, not a no-op worth a round trip
    assertThat(validator.validate(new PushRequest(UuidV7.generate(), List.of()))).hasSize(1);
  }

  private static PushRequest batchOf(int size) {
    List<MutationRequest> mutations =
        java.util.stream.IntStream.range(0, size)
            .mapToObj(
                i ->
                    new MutationRequest(
                        SyncEntityType.ROUTINE,
                        SyncOperation.DELETE,
                        UuidV7.generate(),
                        1,
                        java.time.Instant.EPOCH,
                        null,
                        null))
            .toList();
    return new PushRequest(UuidV7.generate(), mutations);
  }
}
