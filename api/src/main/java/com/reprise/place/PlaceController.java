package com.reprise.place;

import static com.reprise.common.web.ConditionalRequests.requireIfMatch;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.place.dto.request.CreatePlaceRequest;
import com.reprise.place.dto.request.UpdatePlaceRequest;
import com.reprise.place.dto.response.PlaceResponse;
import com.reprise.security.CurrentUser;

import lombok.RequiredArgsConstructor;

/**
 * The three places routes: list, create and patch. Every one of them takes the caller from the
 * authenticated principal through {@link CurrentUser#require}, exactly as {@code RoutineController}
 * does.
 *
 * <p><b>No {@code DELETE}</b>: removal is archiving, a flag {@code PATCH} sets, so a session logged
 * two years ago can still say where it happened. There is also no {@code GET /{id}}: the plan does
 * not call for one, and the list endpoint is the whole surface a caller with a handful of places
 * needs.
 */
@RestController
@RequestMapping("/api/v1/places")
@RequiredArgsConstructor
class PlaceController {

  private final PlaceService placeService;

  @GetMapping
  List<PlaceResponse> list(@AuthenticationPrincipal CurrentUser currentUser) {
    return placeService.list(CurrentUser.require(currentUser).userId());
  }

  @PostMapping
  ResponseEntity<PlaceResponse> create(
      @AuthenticationPrincipal CurrentUser currentUser,
      @Valid @RequestBody CreatePlaceRequest request) {
    PlaceResponse created =
        placeService.create(CurrentUser.require(currentUser).userId(), request, null, false, null);
    return ResponseEntity.created(URI.create("/api/v1/places/" + created.id())).body(created);
  }

  @PatchMapping("/{id}")
  PlaceResponse update(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) Integer ifMatch,
      @Valid @RequestBody UpdatePlaceRequest request) {
    return placeService.update(
        CurrentUser.require(currentUser).userId(),
        id,
        requireIfMatch(ifMatch),
        request,
        null,
        null);
  }
}
