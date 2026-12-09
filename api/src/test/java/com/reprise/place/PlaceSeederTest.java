package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.reprise.common.util.UuidV7;

class PlaceSeederTest {

  private final PlaceRepository repository = mock(PlaceRepository.class);
  private final Clock clock = Clock.fixed(Instant.parse("2026-09-05T12:00:00Z"), ZoneOffset.UTC);
  private final PlaceMapper mapper = mock(PlaceMapper.class);
  private final PlaceService service = new PlaceService(repository, clock, mapper);

  @Test
  void should_createGymHomeAndOutdoor_when_seedingANewUser() {
    // given
    UUID ownerId = UuidV7.generate();

    // when
    service.seedDefaults(ownerId);

    // then: the names must match the migration's VALUES list exactly, or a user registered
    // before the migration and one registered after end up with differently-named places.
    ArgumentCaptor<List<Place>> captor = ArgumentCaptor.captor();
    verify(repository).saveAll(captor.capture());
    assertThat(captor.getValue())
        .extracting(Place::getName)
        .containsExactly("Gym", "Home", "Outdoor");
    assertThat(captor.getValue()).allMatch(place -> place.getOwnerId().equals(ownerId));
    assertThat(captor.getValue()).noneMatch(Place::isArchived);
  }
}
