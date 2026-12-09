package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

class RoutineRepositoryIT extends AbstractIntegrationTest {

  @Autowired private RoutineRepository routineRepository;
  @Autowired private JdbcTemplate jdbc;

  // Copied from CustomExerciseIT:604, with only the probe's display name changed —
  // AbstractIntegrationTest supplies neither jdbc nor this helper, and lifting it into a shared
  // fixture waits on a forcing change, not to be done here. See RoutineMappingIT.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Routine Repository Probe");
    return id;
  }

  private UUID insertRoutine(UUID ownerId, String name, boolean archived, boolean deleted) {
    Routine routine = new Routine();
    routine.setId(UuidV7.generate());
    routine.setOwnerId(ownerId);
    routine.setName(name);
    routine.setArchived(archived);
    if (deleted) {
      routine.setDeletedAt(java.time.Instant.parse("2026-08-01T00:00:00Z"));
    }
    return routineRepository.saveAndFlush(routine).getId();
  }

  @Test
  void should_returnOnlyLiveUnarchivedRoutinesOfTheOwner_when_archivedAreExcluded() {
    // given
    UUID owner = insertUser("routines-list@example.com");
    UUID stranger = insertUser("routines-other@example.com");
    insertRoutine(owner, "Alpha", false, false);
    insertRoutine(owner, "Bravo", true, false);
    insertRoutine(owner, "Charlie", false, true);
    insertRoutine(stranger, "Delta", false, false);

    // when
    List<Routine> page =
        routineRepository.findPage(owner, false, null, null, PageRequest.of(0, 50));

    // then
    assertThat(page).extracting(Routine::getName).containsExactly("Alpha");
  }

  @Test
  void should_includeArchivedInAlphabeticalOrder_when_archivedAreRequested() {
    // given
    UUID owner = insertUser("routines-arch@example.com");
    insertRoutine(owner, "Zulu", false, false);
    insertRoutine(owner, "Alpha", true, false);

    // when
    List<Routine> page = routineRepository.findPage(owner, true, null, null, PageRequest.of(0, 50));

    // then — one alphabetical run, archived not hoisted to the end
    assertThat(page).extracting(Routine::getName).containsExactly("Alpha", "Zulu");
  }

  /**
   * Two routines sharing a name is legal — no unique index constrains it. The cursor must therefore
   * tie-break on id, or a page boundary landing between them repeats or skips one.
   */
  @Test
  void should_notRepeatOrSkipARow_when_twoRoutinesShareANameAcrossAPageBoundary() {
    // given
    UUID owner = insertUser("routines-tie@example.com");
    UUID first = insertRoutine(owner, "Same", false, false);
    UUID second = insertRoutine(owner, "Same", false, false);
    UUID lower = first.compareTo(second) < 0 ? first : second;
    UUID higher = first.compareTo(second) < 0 ? second : first;

    // when
    List<Routine> firstPage =
        routineRepository.findPage(owner, false, null, null, PageRequest.of(0, 1));
    List<Routine> secondPage =
        routineRepository.findPage(owner, false, "Same", lower, PageRequest.of(0, 1));

    // then
    assertThat(firstPage).extracting(Routine::getId).containsExactly(lower);
    assertThat(secondPage).extracting(Routine::getId).containsExactly(higher);
  }
}
