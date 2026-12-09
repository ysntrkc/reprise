package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class PlaceLinkResolverTest {

  private final PlaceRepository places = mock(PlaceRepository.class);
  private final PlaceLinkResolver resolver = new PlaceLinkResolver(places);

  @Test
  void should_returnNullWithoutQuery_when_noPlaceIsNamed() {
    // Given
    UUID ownerId = UUID.randomUUID();

    // When
    UUID resolved = resolver.resolve(ownerId, null);

    // Then
    assertThat(resolved).isNull();
    verifyNoInteractions(places);
  }

  @Test
  void should_returnTheId_when_thePlaceBelongsToTheCaller() {
    // Given
    UUID ownerId = UUID.randomUUID();
    UUID placeId = UUID.randomUUID();
    when(places.existsByIdAndOwnerId(placeId, ownerId)).thenReturn(true);

    // When
    UUID resolved = resolver.resolve(ownerId, placeId);

    // Then
    assertThat(resolved).isEqualTo(placeId);
    verify(places).existsByIdAndOwnerId(placeId, ownerId);
  }

  @Test
  void should_collapseAbsentAndForeignPlaces_when_theCallerDoesNotOwnTheId() {
    // Given: false covers both absent and foreign IDs; the repository has no archive filter.
    UUID ownerId = UUID.randomUUID();
    UUID placeId = UUID.randomUUID();

    // When/Then
    assertThatThrownBy(() -> resolver.resolve(ownerId, placeId))
        .isInstanceOf(PlaceLinkException.class)
        .hasMessageContaining("placeId");
    verify(places).existsByIdAndOwnerId(placeId, ownerId);
  }
}
