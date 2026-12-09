package com.reprise.analytics;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

import com.reprise.analytics.dto.response.PersonalRecordResponse;
import com.reprise.analytics.dto.response.PersonalRecordsResponse;
import com.reprise.analytics.dto.response.ProducingSet;
import com.reprise.analytics.dto.response.ProgressionPoint;
import com.reprise.analytics.dto.response.ProgressionResponse;
import com.reprise.analytics.dto.response.Trend;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

/**
 * A web slice does not load {@code SecurityConfig}, so without {@code addFilters = false} these
 * requests would meet Boot's default chain and answer 401 before the controller ran — the same
 * reason {@code RoutineControllerTest} and {@code PlaceControllerTest} disable it. There is no true
 * 401 reachable at this slice for the same reason documented on {@code PlaceControllerTest}: {@link
 * CurrentUser#require} answers a 403 ({@code ForbiddenOperationException}) for a missing principal,
 * and the real chain that would otherwise answer 401 for an anonymous caller is exactly what {@code
 * addFilters = false} switches off. {@code SecurityChainIT} is where a genuinely anonymous request
 * is proven to answer 401; this class's "unauthenticated" case asserts the 403 this layer actually
 * produces, matching {@code RoutineControllerTest} and {@code PlaceControllerTest}'s precedent.
 */
@WebMvcTest(controllers = AnalyticsController.class)
@AutoConfigureMockMvc(addFilters = false)
class AnalyticsControllerTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID EXERCISE = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  private static final String PROGRESSION = "/api/v1/analytics/progression";
  private static final String PERSONAL_RECORDS = "/api/v1/analytics/personal-records";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private ProgressionService progressionService;
  @MockitoBean private PersonalRecordService personalRecordService;
  @MockitoBean private TrainingSummaryService trainingSummaryService;
  @Autowired private WebApplicationContext context;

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
  void should_returnSummaryShape_when_rangeIsValid() throws Exception {
    // Given
    var from = LocalDate.of(2026, 9, 1);
    var to = LocalDate.of(2026, 9, 7);
    given(trainingSummaryService.summary(USER, from, to))
        .willReturn(
            TrainingSummaryCalculator.compute(
                from, to, List.of(from), List.of(), Map.of(), Map.of()));
    // When / Then
    mockMvc
        .perform(
            get("/api/v1/analytics/summary")
                .param("from", from.toString())
                .param("to", to.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessions.weeks").isArray())
        .andExpect(jsonPath("$.volume.notTrained").isArray())
        .andExpect(jsonPath("$.topExercises").isArray());
    verify(trainingSummaryService).summary(USER, from, to);
  }

  @Test
  void should_return400WithoutReadingSummary_when_toIsMissing() throws Exception {
    // Given / When / Then
    mockMvc
        .perform(get("/api/v1/analytics/summary").param("from", "2026-09-01"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("to is required"));
    verify(trainingSummaryService, never()).summary(any(), any(), any());
  }

  @Test
  void should_return401ForSummary_when_securityFiltersAreEnabledAndCallerIsAnonymous()
      throws Exception {
    // Given: use the slice's default security chain for this request.
    TestSecurityContextHolder.clearContext();
    var secured = webAppContextSetup(context).apply(springSecurity()).build();
    // When / Then
    secured
        .perform(
            get("/api/v1/analytics/summary").param("from", "2026-09-01").param("to", "2026-09-07"))
        .andExpect(status().isUnauthorized());
    verify(trainingSummaryService, never()).summary(any(), any(), any());
  }

  private static ProgressionResponse progressionWith(List<ProgressionPoint> points) {
    Trend trend =
        points.size() < 2 ? null : new Trend("UP", BigDecimal.TEN, BigDecimal.valueOf(45));
    return new ProgressionResponse(
        EXERCISE, "Seated Cable Rows", MetricType.TOP_SET_WEIGHT, "kg", points, trend);
  }

  @Test
  void should_return200WithTheDocumentedShape_when_theRequestIsWellFormed() throws Exception {
    // given
    List<ProgressionPoint> points =
        List.of(
            new ProgressionPoint(
                LocalDate.of(2026, 7, 18), BigDecimal.valueOf(20), UuidV7.generate(), null),
            new ProgressionPoint(
                LocalDate.of(2026, 7, 25),
                BigDecimal.valueOf(29),
                UuidV7.generate(),
                BigDecimal.valueOf(45)));
    given(
            progressionService.progression(
                eq(USER), eq(EXERCISE), eq(MetricType.TOP_SET_WEIGHT), any(), any()))
        .willReturn(progressionWith(points));

    // when / then
    mockMvc
        .perform(
            get(PROGRESSION)
                .param("exerciseId", EXERCISE.toString())
                .param("metric", "TOP_SET_WEIGHT")
                .param("from", "2026-01-01")
                .param("to", "2026-08-10"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.exerciseId").value(EXERCISE.toString()))
        .andExpect(jsonPath("$.exerciseName").value("Seated Cable Rows"))
        .andExpect(jsonPath("$.metric").value("TOP_SET_WEIGHT"))
        .andExpect(jsonPath("$.unit").value("kg"))
        .andExpect(jsonPath("$.points[0].date").value("2026-07-18"))
        .andExpect(jsonPath("$.points[0].value").value(20))
        .andExpect(jsonPath("$.points[1].changePercent").value(45))
        .andExpect(jsonPath("$.trend.direction").value("UP"));

    verify(progressionService)
        .progression(
            USER,
            EXERCISE,
            MetricType.TOP_SET_WEIGHT,
            LocalDate.of(2026, 1, 1),
            LocalDate.of(2026, 8, 10));
  }

  @Test
  void should_serializeDistanceProgression_when_distanceIsRequested() throws Exception {
    // Given
    ProgressionResponse distanceProgression =
        new ProgressionResponse(
            EXERCISE,
            "Treadmill",
            MetricType.DISTANCE,
            "km",
            List.of(
                new ProgressionPoint(LocalDate.of(2026, 8, 1), new BigDecimal("5.5"), null, null)),
            null);
    given(
            progressionService.progression(
                eq(USER), eq(EXERCISE), eq(MetricType.DISTANCE), isNull(), isNull()))
        .willReturn(distanceProgression);

    // When / Then
    mockMvc
        .perform(
            get(PROGRESSION).param("exerciseId", EXERCISE.toString()).param("metric", "DISTANCE"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.metric").value("DISTANCE"))
        .andExpect(jsonPath("$.unit").value("km"))
        .andExpect(jsonPath("$.points[0].value").value(5.5));
  }

  /**
   * An exercise that exists but has no history is a different fact from one the caller cannot see,
   * and the two must read differently: this is 200 with an empty series, never a 404.
   */
  @Test
  void should_return200WithAnEmptySeries_when_theExerciseHasNoHistory() throws Exception {
    // given
    given(
            progressionService.progression(
                eq(USER), eq(EXERCISE), eq(MetricType.TOP_SET_WEIGHT), isNull(), isNull()))
        .willReturn(progressionWith(List.of()));

    // when / then
    mockMvc
        .perform(
            get(PROGRESSION)
                .param("exerciseId", EXERCISE.toString())
                .param("metric", "TOP_SET_WEIGHT"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.points").isArray())
        .andExpect(jsonPath("$.points").isEmpty());
  }

  /**
   * The body must reveal nothing about whether the exercise exists: {@code
   * ResourceNotFoundException}'s message flows into {@code detail} exactly as it does for every
   * other 404 in this codebase ({@code RoutineControllerTest}'s own precedent), which is already
   * indistinguishable from "never existed" — this pins that this route answers 404 and not some
   * other status a caller could use to tell the two apart.
   */
  @Test
  void should_return404_when_theExerciseIsNotVisible() throws Exception {
    // given
    given(
            progressionService.progression(
                eq(USER), eq(EXERCISE), eq(MetricType.TOP_SET_WEIGHT), isNull(), isNull()))
        .willThrow(new ResourceNotFoundException("Exercise not found"));

    // when / then
    mockMvc
        .perform(
            get(PROGRESSION)
                .param("exerciseId", EXERCISE.toString())
                .param("metric", "TOP_SET_WEIGHT"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  void should_return400AndReadNothing_when_anUnknownParameterIsSent() throws Exception {
    // given, when, then
    mockMvc
        .perform(
            get(PROGRESSION)
                .param("exerciseId", EXERCISE.toString())
                .param("metric", "TOP_SET_WEIGHT")
                .param("exersiceId", EXERCISE.toString()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(progressionService, never()).progression(any(), any(), any(), any(), any());
  }

  @Test
  void should_return400AndReadNothing_when_aKnownParameterIsSentTwice() throws Exception {
    // given, when, then
    mockMvc
        .perform(
            get(PROGRESSION)
                .param("exerciseId", EXERCISE.toString())
                .param("metric", "TOP_SET_WEIGHT", "DURATION"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(progressionService, never()).progression(any(), any(), any(), any(), any());
  }

  @Test
  void should_return400AndReadNothing_when_metricIsUnknown() throws Exception {
    // given, when, then
    mockMvc
        .perform(
            get(PROGRESSION)
                .param("exerciseId", EXERCISE.toString())
                .param("metric", "NOT_A_METRIC"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(progressionService, never()).progression(any(), any(), any(), any(), any());
  }

  @Test
  void should_return400AndReadNothing_when_theRangeIsInverted() throws Exception {
    // given, when, then
    mockMvc
        .perform(
            get(PROGRESSION)
                .param("exerciseId", EXERCISE.toString())
                .param("metric", "TOP_SET_WEIGHT")
                .param("from", "2026-08-10")
                .param("to", "2026-01-01"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(progressionService, never()).progression(any(), any(), any(), any(), any());
  }

  @Test
  void should_return403_when_theCallerIsUnauthenticated() throws Exception {
    // given: no principal at all — see the class javadoc for why this is 403, not 401, at this
    // slice
    TestSecurityContextHolder.clearContext();

    // when / then
    mockMvc
        .perform(
            get(PROGRESSION)
                .param("exerciseId", EXERCISE.toString())
                .param("metric", "TOP_SET_WEIGHT"))
        .andExpect(status().isForbidden());
    mockMvc.perform(get(PERSONAL_RECORDS)).andExpect(status().isForbidden());
    verify(progressionService, never()).progression(any(), any(), any(), any(), any());
    verify(personalRecordService, never()).records(any(), any());
  }

  private static PersonalRecordResponse record(UUID sessionId) {
    return new PersonalRecordResponse(
        EXERCISE,
        "Seated Cable Rows",
        RecordType.MAX_WEIGHT,
        BigDecimal.valueOf(39),
        "kg",
        LocalDate.of(2026, 8, 9),
        sessionId,
        new ProducingSet((short) 8, BigDecimal.valueOf(39), false, null, null));
  }

  @Test
  void should_serializeDistanceRecordWithProducingSetDistance_when_theRecordIsMaxDistance()
      throws Exception {
    // Given
    UUID sessionId = UuidV7.generate();
    PersonalRecordResponse distanceRecord =
        new PersonalRecordResponse(
            EXERCISE,
            "Treadmill",
            RecordType.MAX_DISTANCE,
            new BigDecimal("10.0"),
            "km",
            LocalDate.of(2026, 8, 9),
            sessionId,
            new ProducingSet(null, null, false, null, new BigDecimal("10.0")));
    given(personalRecordService.records(USER, null))
        .willReturn(new PersonalRecordsResponse(List.of(distanceRecord)));

    // When / Then
    mockMvc
        .perform(get(PERSONAL_RECORDS))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].recordType").value("MAX_DISTANCE"))
        .andExpect(jsonPath("$.items[0].unit").value("km"))
        .andExpect(jsonPath("$.items[0].producingSet.distanceKm").value(10.0));
  }

  @Test
  void should_return200WithTheCallersRecords_when_noExerciseIsGiven() throws Exception {
    // given
    UUID sessionId = UuidV7.generate();
    given(personalRecordService.records(USER, null))
        .willReturn(new PersonalRecordsResponse(List.of(record(sessionId))));

    // when / then
    mockMvc
        .perform(get(PERSONAL_RECORDS))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].recordType").value("MAX_WEIGHT"))
        .andExpect(jsonPath("$.items[0].value").value(39));
  }

  @Test
  void should_return200NarrowedToOneExercise_when_exerciseIdIsGiven() throws Exception {
    // given
    UUID sessionId = UuidV7.generate();
    given(personalRecordService.records(USER, EXERCISE))
        .willReturn(new PersonalRecordsResponse(List.of(record(sessionId))));

    // when / then
    mockMvc
        .perform(get(PERSONAL_RECORDS).param("exerciseId", EXERCISE.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items", org.hamcrest.Matchers.hasSize(1)));

    verify(personalRecordService).records(USER, EXERCISE);
  }

  /**
   * Mirrors {@link #should_return404_when_theExerciseIsNotVisible}: spec §9 requires
   * personal-records to answer the same visibility contract progression does, so the body must
   * reveal nothing about whether the exercise exists here either.
   */
  @Test
  void should_return404_when_personalRecordsExerciseIsNotVisible() throws Exception {
    // given
    given(personalRecordService.records(USER, EXERCISE))
        .willThrow(new ResourceNotFoundException("Exercise not found"));

    // when / then
    mockMvc
        .perform(get(PERSONAL_RECORDS).param("exerciseId", EXERCISE.toString()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  void should_return400AndReadNothing_when_personalRecordsExerciseIdIsNotAUuid() throws Exception {
    // given, when, then
    mockMvc
        .perform(get(PERSONAL_RECORDS).param("exerciseId", "not-a-uuid"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(personalRecordService, never()).records(any(), any());
  }

  @Test
  void should_return400AndReadNothing_when_personalRecordsHasAnUnknownParameter() throws Exception {
    // given, when, then
    mockMvc
        .perform(get(PERSONAL_RECORDS).param("exersiceId", EXERCISE.toString()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(personalRecordService, never()).records(any(), any());
  }

  @Test
  void should_return400AndReadNothing_when_personalRecordsExerciseIdIsRepeated() throws Exception {
    // given, when, then
    mockMvc
        .perform(
            get(PERSONAL_RECORDS)
                .param("exerciseId", EXERCISE.toString(), UuidV7.generate().toString()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(personalRecordService, never()).records(any(), any());
  }
}
