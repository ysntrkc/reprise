package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.common.util.CursorCodec.InstantPosition;

/**
 * The factory indexes what Spring injects, the same shape {@code ProgressionMetricFactory} uses.
 * Two handlers claiming one type is a wiring mistake that must fail at startup, not silently
 * resolve to whichever bean the container happened to order first.
 */
class SyncHandlerFactoryTest {

  @Test
  void should_resolveTheHandler_when_theTypeIsRegistered() {
    // given
    SyncHandlerFactory factory =
        new SyncHandlerFactory(
            List.of(stub(SyncEntityType.ROUTINE), stub(SyncEntityType.EXERCISE)));

    // when
    SyncHandler resolved = factory.forType(SyncEntityType.EXERCISE);

    // then
    assertThat(resolved.type()).isEqualTo(SyncEntityType.EXERCISE);
  }

  @Test
  void should_registerBothSymptomHandlers_when_theyAreInjected() {
    // Given
    SyncHandlerFactory factory =
        new SyncHandlerFactory(
            List.of(stub(SyncEntityType.SYMPTOM_ENTRY), stub(SyncEntityType.SYMPTOM_ISSUE)));

    // When/Then
    assertThat(factory.forType(SyncEntityType.SYMPTOM_ENTRY).type())
        .isEqualTo(SyncEntityType.SYMPTOM_ENTRY);
    assertThat(factory.forType(SyncEntityType.SYMPTOM_ISSUE).type())
        .isEqualTo(SyncEntityType.SYMPTOM_ISSUE);
    assertThat(factory.all()).hasSize(2);
  }

  @Test
  void should_refuse_when_aTypeHasNoHandler() {
    // given: a container missing one of the three
    SyncHandlerFactory factory = new SyncHandlerFactory(List.of(stub(SyncEntityType.ROUTINE)));

    // when / then
    assertThatThrownBy(() -> factory.forType(SyncEntityType.WORKOUT_SESSION))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("WORKOUT_SESSION");
  }

  @Test
  void should_refuse_when_twoHandlersClaimOneType() {
    // given / when / then: a duplicate is a wiring error, loud at construction
    assertThatThrownBy(
            () ->
                new SyncHandlerFactory(
                    List.of(stub(SyncEntityType.ROUTINE), stub(SyncEntityType.ROUTINE))))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("ROUTINE");
  }

  private static SyncHandler stub(SyncEntityType type) {
    return new SyncHandler() {
      @Override
      public SyncEntityType type() {
        return type;
      }

      @Override
      public MutationOutcome apply(UUID userId, Mutation mutation) {
        return MutationOutcome.applied();
      }

      @Override
      public List<SyncRecord> pull(UUID userId, InstantPosition from, int limit) {
        return List.of();
      }

      @Override
      public Optional<Instant> oldestTombstone(UUID userId) {
        return Optional.empty();
      }

      @Override
      public Optional<Instant> latestChange(UUID userId) {
        return Optional.empty();
      }
    };
  }
}
