package com.reprise.place;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.place.dto.request.CreatePlaceRequest;
import com.reprise.place.dto.response.PlaceResponse;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

/**
 * A web slice does not load {@code SecurityConfig}, so without {@code addFilters = false} these
 * requests would meet Boot's default chain and answer 401 before the controller ran — the same
 * reason {@code RoutineControllerTest} disables it. The principal goes into the holder directly.
 *
 * <p>A {@code @MockitoBean} service returns a stub, so nothing here proves a service-layer rule;
 * this class stays to transport concerns: routing, status codes, header wiring and validation
 * binding.
 *
 * <p>There is no true 401 reachable at this slice: {@link CurrentUser#require} answers {@code
 * ForbiddenOperationException} (403) for a missing <em>or</em> wrong-type principal alike — its own
 * javadoc explains why the two are not told apart — and the real chain that would otherwise answer
 * 401 for an anonymous caller is exactly what {@code addFilters = false} switches off. {@code
 * SecurityChainIT} is where a genuinely anonymous request against a protected, unmapped path is
 * proven to answer 401; this class's own "unauthenticated" case therefore asserts the 403 this
 * layer actually produces, matching {@code RoutineControllerTest}'s identical precedent.
 */
@WebMvcTest(controllers = PlaceController.class)
@AutoConfigureMockMvc(addFilters = false)
class PlaceControllerTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID PLACE = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");
  private static final Instant NOW = Instant.parse("2026-09-07T09:00:00Z");

  private static final String PLACES = "/api/v1/places";
  private static final String ONE_PLACE = "/api/v1/places/{id}";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private PlaceService service;

  @BeforeEach
  void signIn() {
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(USER, "ada@example.com", Role.USER), null, List.of()));
  }

  /** The holder is thread-local and this thread runs every other test in the class. */
  @AfterEach
  void forgetTheCaller() {
    TestSecurityContextHolder.clearContext();
  }

  @Test
  void should_return200WithTheCallersOwnPlaces_when_listing() throws Exception {
    // given
    given(service.list(USER))
        .willReturn(
            List.of(
                new PlaceResponse(PLACE, "Gym", false, PlaceMode.INFERRED, null, 0, NOW, null)));

    // when / then
    mockMvc
        .perform(get(PLACES))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].name").value("Gym"));
  }

  @Test
  void should_return201WithLocation_when_aPlaceIsCreated() throws Exception {
    UUID id = UuidV7.generate();
    given(service.create(eq(USER), any(), isNull(), eq(false), isNull()))
        .willReturn(
            new PlaceResponse(id, "Iron Vault", false, PlaceMode.INFERRED, null, 0, NOW, null));

    mockMvc
        .perform(
            post(PLACES)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"" + id + "\",\"name\":\"Iron Vault\"}"))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", "/api/v1/places/" + id));
  }

  /**
   * Decision: {@code CreatePlaceRequest} now shares {@code mode}/{@code equipment} with {@code
   * UpdatePlaceRequest}, so this REST endpoint accepts them too — creating an already-described
   * place is a coherent request, not just a sync-push-only shape. This pins that the controller's
   * {@code @Valid @RequestBody CreatePlaceRequest} actually binds and forwards both fields, rather
   * than only proving it for the sync path the way {@code PlaceSyncHandlerIT} already does.
   */
  @Test
  void should_acceptModeAndEquipment_when_creatingAnAlreadyDescribedPlace() throws Exception {
    UUID id = UuidV7.generate();
    given(service.create(eq(USER), any(), isNull(), eq(false), isNull()))
        .willReturn(
            new PlaceResponse(id, "Iron Vault", false, PlaceMode.DESCRIBED, null, 0, NOW, null));

    mockMvc
        .perform(
            post(PLACES)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"id\":\""
                        + id
                        + "\",\"name\":\"Iron Vault\",\"mode\":\"DESCRIBED\",\"equipment\":"
                        + "[{\"kind\":\"BARBELL\",\"mode\":\"COUNT\",\"baseKg\":20,"
                        + "\"implementCount\":1}]}"))
        .andExpect(status().isCreated());
    verify(service)
        .create(
            eq(USER),
            org.mockito.ArgumentMatchers.<CreatePlaceRequest>argThat(
                request -> "DESCRIBED".equals(request.mode()) && request.equipment().size() == 1),
            isNull(),
            eq(false),
            isNull());
  }

  /**
   * The create path's own regression for the same {@code @Valid} cascade {@code
   * should_return400_when_aPlateCountExceeds100} pins for {@code PATCH}: {@code
   * CreatePlaceRequest}'s new {@code @Valid List<RackEntryDto> equipment} must cascade into {@code
   * RackEntryDto.plates}'s own {@code @Valid List<Plate>} and {@code Plate.count}'s
   * {@code @Max(100)}, or a place could be created already carrying a rack the client can never
   * fully honour.
   */
  @Test
  void should_return400_when_aPlateCountExceeds100OnCreate() throws Exception {
    mockMvc
        .perform(
            post(PLACES)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"id\":\""
                        + UuidV7.generate()
                        + "\",\"name\":\"Iron Vault\",\"mode\":\"DESCRIBED\",\"equipment\":"
                        + "[{\"kind\":\"BARBELL\",\"mode\":\"COUNT\",\"baseKg\":20,"
                        + "\"implementCount\":1,\"plates\":[{\"sizeKg\":20,\"count\":101}]}]}"))
        .andExpect(status().isBadRequest());
    verify(service, never()).create(any(), any(), isNull(), eq(false), isNull());
  }

  @Test
  void should_return400_when_theNameIsBlank() throws Exception {
    mockMvc
        .perform(
            post(PLACES)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"" + UuidV7.generate() + "\",\"name\":\"   \"}"))
        .andExpect(status().isBadRequest());
    verify(service, never()).create(any(), any(), isNull(), eq(false), isNull());
  }

  @Test
  void should_return200_when_updatingAPlace() throws Exception {
    given(service.update(eq(USER), eq(PLACE), eq(0), any(), isNull(), isNull()))
        .willReturn(
            new PlaceResponse(PLACE, "Iron Vault", false, PlaceMode.INFERRED, null, 1, NOW, NOW));

    mockMvc
        .perform(
            patch(ONE_PLACE, PLACE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Iron Vault\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Iron Vault"));
  }

  /**
   * {@code PlaceSyncHandlerIT} already proves {@code @Max(100)} refuses this shape through the
   * sync-push path, which validates through its own {@code validator.validate(bound)}. This is the
   * REST path's own regression: {@code PlaceController}'s {@code @Valid @RequestBody
   * UpdatePlaceRequest} cascades into {@code RackEntryDto.plates}'s {@code @Valid List<Plate>} and
   * from there into {@code Plate.count}'s own {@code @Max(100)} — three annotations that must all
   * still be in place for this to fail. Without a test on THIS entry point, removing any one of
   * them would stop the REST `PATCH` from refusing an over-count plate while every other test in
   * this suite kept passing.
   */
  @Test
  void should_return400_when_aPlateCountExceeds100() throws Exception {
    mockMvc
        .perform(
            patch(ONE_PLACE, PLACE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"name\":\"Iron Vault\",\"mode\":\"DESCRIBED\",\"equipment\":"
                        + "[{\"kind\":\"BARBELL\",\"mode\":\"COUNT\",\"baseKg\":20,"
                        + "\"implementCount\":1,\"plates\":[{\"sizeKg\":20,\"count\":101}]}]}"))
        .andExpect(status().isBadRequest());
    verify(service, never()).update(any(), any(), any(Integer.class), any(), isNull(), isNull());
  }

  @Test
  void should_return400_when_ifMatchIsMissingOnUpdate() throws Exception {
    mockMvc
        .perform(
            patch(ONE_PLACE, PLACE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Iron Vault\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
    verify(service, never()).update(any(), any(), any(Integer.class), any(), isNull(), isNull());
  }

  @Test
  void should_return409_when_theIfMatchDisagrees() throws Exception {
    // given: the service is what raises the 409 — the controller never compares versions itself
    given(service.update(eq(USER), eq(PLACE), eq(0), any(), isNull(), isNull()))
        .willThrow(new VersionConflictException("Place has changed", 3));

    // when / then
    mockMvc
        .perform(
            patch(ONE_PLACE, PLACE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Iron Vault\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
  }

  /**
   * 404, not 403: matching {@code RoutineDetailReader#require}'s house convention, "belongs to
   * someone else" and "does not exist at all" are one answer, because a distinguishable refusal
   * would tell the caller a stranger's place exists. This test replaces an earlier version of
   * itself that asserted 403 — the brief's original ruling was self-contradictory (403 for "not
   * yours" next to 404 for "no such id" is itself the existence oracle it claimed to prevent) and
   * was corrected.
   */
  @Test
  void should_return404_when_thePlaceBelongsToAnotherUser() throws Exception {
    // given: never a distinguishable refusal — see the class javadoc above
    given(service.update(eq(USER), eq(PLACE), eq(0), any(), isNull(), isNull()))
        .willThrow(new ResourceNotFoundException("Place not found"));

    // when / then
    mockMvc
        .perform(
            patch(ONE_PLACE, PLACE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Iron Vault\"}"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  void should_return403AndDoNothing_when_theCallerIsUnauthenticated() throws Exception {
    // given: no principal at all, the same shape RoutineControllerTest proves for "another
    // principal type" — CurrentUser.require answers 403 for either, by its own design
    TestSecurityContextHolder.clearContext();

    // when / then
    mockMvc.perform(get(PLACES)).andExpect(status().isForbidden());
    mockMvc
        .perform(
            post(PLACES)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"" + UuidV7.generate() + "\",\"name\":\"Gym\"}"))
        .andExpect(status().isForbidden());
    verify(service, never()).list(any());
    verify(service, never()).create(any(), any(), isNull(), eq(false), isNull());
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(strings = {"2", "1.5", "\"1\"", "true"})
  void should_refuseUnsupportedNativeMarker_when_bindingRest(String marker) throws Exception {
    mockMvc
        .perform(
            patch(ONE_PLACE, PLACE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Gym\",\"nativeEquipmentVersion\":" + marker + "}"))
        .andExpect(status().isBadRequest());
    verify(service, never())
        .update(any(), any(), org.mockito.ArgumentMatchers.anyInt(), any(), isNull(), isNull());
  }

  @Test
  void should_matchRequestSchemas_when_generatingTheRemovalContractWithoutADatabase()
      throws Exception {
    var converter = io.swagger.v3.core.converter.ModelConverters.getInstance(true);
    var schemas = new java.util.TreeMap<String, io.swagger.v3.oas.models.media.Schema>();
    schemas.putAll(converter.readAll(CreatePlaceRequest.class));
    schemas.putAll(converter.readAll(com.reprise.place.dto.request.UpdatePlaceRequest.class));
    var mapper = new tools.jackson.databind.ObjectMapper();
    var generated = mapper.readTree(io.swagger.v3.core.util.Json31.pretty(schemas));
    var snapshot =
        mapper
            .readTree(
                java.nio.file.Files.readString(java.nio.file.Path.of("..", "docs", "openapi.json")))
            .path("components")
            .path("schemas");
    for (String name :
        List.of("CreatePlaceRequest", "UpdatePlaceRequest", "NativeEquipmentRemoval")) {
      org.assertj.core.api.Assertions.assertThat(snapshot.path(name))
          .isEqualTo(generated.path(name));
    }
  }

  @Test
  void should_refuseNullEquipmentEntries_beforeBindingRemovalCommands() throws Exception {
    mockMvc
        .perform(
            patch(ONE_PLACE, PLACE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"name\":\"Gym\",\"equipment\":[null],\"nativeEquipmentVersion\":1,"
                        + "\"removeNativeEquipment\":[{\"kind\":\"BARBELL\",\"unit\":\"lb\"}]}"))
        .andExpect(status().isBadRequest());
    verify(service, never())
        .update(any(), any(), org.mockito.ArgumentMatchers.anyInt(), any(), isNull(), isNull());
  }
}
