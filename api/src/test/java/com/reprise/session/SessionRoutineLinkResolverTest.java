package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.exception.FieldViolationException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.routine.RoutineTemplate;

class SessionRoutineLinkResolverTest {

  private final RoutineTemplate routines = mock(RoutineTemplate.class);
  private final SessionRoutineLinkResolver resolver = new SessionRoutineLinkResolver(routines);

  @Test
  void should_returnNullAndAskNothing_when_noRoutineIsNamed() {
    // given a session logged freehand: naming no routine is not an error
    // when
    UUID resolved = resolver.resolve(UUID.randomUUID(), null);

    // then: and crucially no lookup happens, so the common case costs no query
    assertThat(resolved).isNull();
    verifyNoInteractions(routines);
  }

  @Test
  void should_returnTheId_when_theRoutineIsTheCallersOwn() {
    // given
    UUID userId = UUID.randomUUID();
    UUID routineId = UUID.randomUUID();
    when(routines.forOwner(userId, routineId)).thenReturn(null);

    // when
    UUID resolved = resolver.resolve(userId, routineId);

    // then: the id itself, and proof forOwner was asked with the arguments in this order —
    // without this, a resolver that swapped userId and routineId would pass just as well
    assertThat(resolved).isEqualTo(routineId);
    verify(routines).forOwner(userId, routineId);
  }

  @Test
  void should_refuseAsAFieldViolation_when_theRoutineIsNotTheCallersToSee() {
    // given: forOwner answers 404 for absent, tombstoned and another user's alike
    UUID userId = UUID.randomUUID();
    UUID routineId = UUID.randomUUID();
    when(routines.forOwner(userId, routineId))
        .thenThrow(new ResourceNotFoundException("Routine not found"));

    // when / then: a 400 naming the field, not the 404 the lookup raised. The field is part of a
    // payload the client is being told is malformed; answering 404 would say the *session* was
    // not found, which is a different and untrue statement.
    assertThatThrownBy(() -> resolver.resolve(userId, routineId))
        .isInstanceOf(FieldViolationException.class)
        .hasMessageContaining("routineId");
  }
}
