package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineDetailResponse;

/**
 * The port sub-project 2c opens for {@code com.reprise.session}. What matters is not that it
 * returns a routine — {@code RoutineService.get} is already tested for that — but that the
 * ownership rule travels with it, so the session package cannot reach a routine the caller may not
 * see.
 */
class RoutineTemplateIT extends AbstractIntegrationTest {

  @Autowired private RoutineTemplate routineTemplate;
  @Autowired private RoutineService routineService;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void truncateUsersBefore() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  @AfterEach
  void truncateUsersAfter() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  private UUID insertPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Routine Template Probe");
    return id;
  }

  private UUID createRoutine(UUID owner, String name) {
    UUID id = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            id,
            name,
            null,
            insertPlace(owner, "Gym"),
            null,
            List.of(
                new RoutineExerciseFields(
                    UuidV7.generate(),
                    null,
                    "Leg Press",
                    (short) 0,
                    RoutineExerciseKind.STRENGTH,
                    null,
                    null,
                    (short) 3,
                    "8-12",
                    (short) 90,
                    null,
                    null,
                    null,
                    null,
                    null))),
        null);
    return id;
  }

  @Test
  void should_returnTheRoutineWithItsEntries_when_theCallerOwnsIt() {
    // given
    UUID owner = insertUser("template-owner@example.com");
    UUID routineId = createRoutine(owner, "Push Day");

    // when
    RoutineDetailResponse template = routineTemplate.forOwner(owner, routineId);

    // then
    assertThat(template.id()).isEqualTo(routineId);
    assertThat(template.exercises())
        .singleElement()
        .satisfies(
            entry -> {
              assertThat(entry.customName()).isEqualTo("Leg Press");
              assertThat(entry.targetSets()).isEqualTo((short) 3);
              assertThat(entry.targetReps()).isEqualTo("8-12");
              assertThat(entry.targetRestSeconds()).isEqualTo((short) 90);
            });
  }

  @Test
  void should_refuse_when_theRoutineBelongsToAnotherUser() {
    // given
    UUID owner = insertUser("template-stranger-owner@example.com");
    UUID stranger = insertUser("template-stranger@example.com");
    UUID routineId = createRoutine(owner, "Private Day");

    // when, then
    assertThatThrownBy(() -> routineTemplate.forOwner(stranger, routineId))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_refuse_when_theRoutineDoesNotExist() {
    // given
    UUID owner = insertUser("template-absent@example.com");

    // when, then
    assertThatThrownBy(() -> routineTemplate.forOwner(owner, UuidV7.generate()))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_refuse_when_theRoutineIsTombstoned() {
    // given
    UUID owner = insertUser("template-tombstoned@example.com");
    UUID routineId = createRoutine(owner, "Leg Day");
    routineService.delete(owner, routineId, version(routineId));

    // when, then
    assertThatThrownBy(() -> routineTemplate.forOwner(owner, routineId))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  private int version(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT version FROM routines WHERE id = ?", Integer.class, routineId);
  }
}
