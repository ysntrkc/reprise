package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mock.web.MockPart;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.export.ExportProfile;
import com.reprise.export.writer.CsvEncoder;
import com.reprise.fixture.ExportRowBuilder;
import com.reprise.fixture.ExportRowFixture;
import com.reprise.security.CurrentUser;
import com.reprise.session.dto.response.SessionExportRow;
import com.reprise.user.Role;

/** The preview endpoint against real PostgreSQL, because its whole claim is about the database. */
@Transactional
@AutoConfigureMockMvc
class ImportPreviewIT extends AbstractIntegrationTest {

  private static final String ENDPOINT = "/api/v1/import/sessions";
  private static final UUID USER_ID = UUID.fromString("018f4c00-0000-7000-8000-0000000000a1");
  private static final CurrentUser PRINCIPAL =
      new CurrentUser(USER_ID, "importer@example.com", Role.USER);

  /** The id ExportRowFixture's full row points at, so a seeded row can make it resolvable. */
  private static final UUID FIXTURE_EXERCISE_ID =
      UUID.fromString("018f0000-0000-7000-8000-000000000004");

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void seed() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    jdbc.update("DELETE FROM exercises");
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        USER_ID,
        "importer@example.com",
        "$2a$12$notarealhash",
        "Import Probe");
    insertCatalogue(UUID.randomUUID(), "Seated Cable Rows");
  }

  @AfterEach
  void emptyTheSystemAfter() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_writeNothing_when_onlyThePreviewIsRequested() throws Exception {
    // Given: a file that describes a complete session, and the counts before it is sent
    long sessionsBefore = count("workout_sessions");
    long setsBefore = count("exercise_sets");
    long exercisesBefore = count("exercises");

    // When
    mockMvc
        .perform(multipart(ENDPOINT).file(csvUpload("sessions.csv")).with(authentication(token())))
        .andExpect(status().isOk());

    // Then: nothing was written -- this is the whole point of the two-step contract
    assertThat(count("workout_sessions")).isEqualTo(sessionsBefore);
    assertThat(count("exercise_sets")).isEqualTo(setsBefore);
    assertThat(count("exercises")).isEqualTo(exercisesBefore);
  }

  @Test
  void should_reportTheDetectedProfileAndTheRows_when_theFileIsOurOwn() throws Exception {
    mockMvc
        .perform(multipart(ENDPOINT).file(csvUpload("sessions.csv")).with(authentication(token())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.profile").value("FULL"))
        .andExpect(jsonPath("$.foreign").value(false))
        .andExpect(jsonPath("$.rowCount").value(1))
        .andExpect(jsonPath("$.ignoredColumns").isEmpty())
        .andExpect(jsonPath("$.problems").isEmpty());
  }

  @Test
  void should_reportImportDecisions_when_summaryHasInferredCardio() throws Exception {
    // Given: one session with two treadmill sets, carrying duration and distance but no status or
    // kind
    LocalDate day = LocalDate.of(2026, 6, 1);
    SessionExportRow first =
        ExportRowBuilder.row()
            .performedOn(day)
            .exerciseName("Treadmill")
            .setIndex((short) 1)
            .setDurationSeconds(120)
            .build();
    SessionExportRow second =
        ExportRowBuilder.row()
            .performedOn(day)
            .exerciseName("Treadmill")
            .setIndex((short) 2)
            .distanceKm(new BigDecimal("1.5"))
            .build();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new CsvEncoder().write(List.of(first, second), ExportProfile.SUMMARY.columns(), out);

    // When / Then
    mockMvc
        .perform(
            multipart(ENDPOINT)
                .file(new MockMultipartFile("file", "summary.csv", "text/csv", out.toByteArray()))
                .with(authentication(token())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.profile").value("SUMMARY"))
        .andExpect(jsonPath("$.notices.length()").value(2))
        .andExpect(jsonPath("$.notices[0].performedOn").value("2026-06-01"))
        .andExpect(
            jsonPath("$.notices[0].message")
                .value(
                    "Will be imported as completed. No completion time in the file; recorded as 2026-06-01 12:00 UTC. Sessions older than 48 hours cannot be reopened."))
        .andExpect(jsonPath("$.notices[1].performedOn").value("2026-06-01"))
        .andExpect(
            jsonPath("$.notices[1].message")
                .value("\"Treadmill\" will be logged as cardio (inferred from its measures)."));
  }

  @Test
  void should_nameTheMappedAndIgnoredColumns_when_theFileIsForeign() throws Exception {
    // Given: the anonymised sample from another logging app
    MockMultipartFile upload =
        new MockMultipartFile(
            "file",
            "their-export.csv",
            "text/csv",
            getClass().getResourceAsStream("/fixtures/foreign-sessions.csv").readAllBytes());

    // When/Then
    mockMvc
        .perform(multipart(ENDPOINT).file(upload).with(authentication(token())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.foreign").value(true))
        .andExpect(jsonPath("$.rowCount").value(4))
        .andExpect(jsonPath("$.ignoredColumns[0]").value("Workout Name"))
        .andExpect(jsonPath("$.mappedColumns", hasItem("Date")));
  }

  @Test
  void should_offerSuggestions_when_anUploadedNameMatchesNothingTheUserHas() throws Exception {
    // Given: a foreign row naming an exercise the catalogue knows under a longer name
    byte[] csv =
        "Date,Exercise,Reps\r\n2026-06-01,Seated Row,8\r\n".getBytes(StandardCharsets.UTF_8);

    // When/Then
    mockMvc
        .perform(
            multipart(ENDPOINT)
                .file(new MockMultipartFile("file", "theirs.csv", "text/csv", csv))
                .with(authentication(token())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.unresolvedNames[0].name").value("Seated Row"))
        .andExpect(jsonPath("$.unresolvedNames[0].suggestions[0].name").value("Seated Cable Rows"));
  }

  @Test
  void should_leaveANameResolved_when_theRowPointsAtAnExerciseTheUserMaySee() throws Exception {
    // Given: the exercise the fixture row's exercise_id names
    insertCatalogue(FIXTURE_EXERCISE_ID, "Incline Bench Press");

    // When/Then: an id that resolves needs no suggestion
    mockMvc
        .perform(multipart(ENDPOINT).file(csvUpload("sessions.csv")).with(authentication(token())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.unresolvedNames").isEmpty());
  }

  @Test
  void should_readAJsonUpload_when_theNameSaysCsv() throws Exception {
    // Given: a file renamed on the way here. The bytes are what it is.
    byte[] json =
        """
        {"schemaVersion":1,"profile":"SUMMARY","sessions":[
          {"performed_on":"2026-06-02","exercises":[{"exercise_name":"Squat","sets":[{"reps":"5"}]}]}]}
        """
            .getBytes(StandardCharsets.UTF_8);

    // When/Then
    mockMvc
        .perform(
            multipart(ENDPOINT)
                .file(new MockMultipartFile("file", "not-really.csv", "text/csv", json))
                .with(authentication(token())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.profile").value("SUMMARY"))
        .andExpect(jsonPath("$.rowCount").value(1));
  }

  @Test
  void should_refuseAnEmptyUpload() throws Exception {
    mockMvc
        .perform(
            multipart(ENDPOINT)
                .file(new MockMultipartFile("file", "empty.csv", "text/csv", new byte[0]))
                .with(authentication(token())))
        .andExpect(status().isBadRequest());
  }

  @Test
  void should_refuseAnAnonymousCaller() throws Exception {
    mockMvc
        .perform(multipart(ENDPOINT).file(csvUpload("sessions.csv")))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void should_reportDateLineAndFieldPath_when_aCsvSetHasNegativeReps() throws Exception {
    // Given
    long sessionsBefore = count("workout_sessions");
    long setsBefore = count("exercise_sets");
    String csv = "performed_on,exercise_name,set_index,reps\n2026-09-30,Bench,0,-1\n";

    // When / Then
    preview(bytes(csv))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.problems.length()").value(1))
        .andExpect(jsonPath("$.problems[0].line").value(2))
        .andExpect(
            jsonPath("$.problems[0].message")
                .value(
                    allOf(
                        containsString("2026-09-30"),
                        containsString("exercises[0].sets[0].reps"))));
    assertThat(count("workout_sessions")).isEqualTo(sessionsBefore);
    assertThat(count("exercise_sets")).isEqualTo(setsBefore);
  }

  @Test
  void should_reportRowAndFieldPath_when_aJsonSetHasNegativeReps() throws Exception {
    // Given
    String json =
        "{\"schemaVersion\":1,\"profile\":\"FULL\",\"sessions\":[{\"performed_on\":\"2026-09-30\","
            + "\"exercises\":[{\"exercise_name\":\"Bench\",\"sets\":[{\"set_index\":0,\"reps\":-1}]}]}]}";

    // When / Then
    preview(bytes(json))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.problems.length()").value(1))
        .andExpect(jsonPath("$.problems[0].line").value(1))
        .andExpect(
            jsonPath("$.problems[0].message").value(containsString("exercises[0].sets[0].reps")));
  }

  static Stream<Arguments> negatives() {
    return Stream.of(
        arg("durationSeconds", r -> r.sessionDurationSeconds(-1)),
        arg("exercises[0].targetSets", r -> r.targetSets((short) -1)),
        arg("exercises[0].targetReps", r -> r.targetReps((short) -1)),
        arg("exercises[0].targetDurationSeconds", r -> r.targetDurationSeconds(-1)),
        arg("exercises[0].targetRestSeconds", r -> r.targetRestSeconds((short) -1)),
        arg("exercises[0].sets[0].reps", r -> r.reps((short) -1)),
        arg("exercises[0].sets[0].durationSeconds", r -> r.setDurationSeconds(-1)),
        arg("exercises[0].sets[0].distanceKm", r -> r.distanceKm(new BigDecimal("-0.5"))),
        arg("exercises[0].sets[0].rpm", r -> r.rpm((short) -1)),
        arg("exercises[0].sets[0].restSeconds", r -> r.restSeconds((short) -1)));
  }

  private static Arguments arg(String path, UnaryOperator<ExportRowBuilder> mutation) {
    return Arguments.of(path, mutation);
  }

  private static ExportRowBuilder validRow() {
    return ExportRowBuilder.row()
        .performedOn(LocalDate.of(2026, 9, 30))
        .exerciseName("Bench")
        .orderIndex((short) 0)
        .setIndex((short) 0);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("negatives")
  void should_namePathOnLineTwo_when_aBoundedNumberIsNegative(
      String path, UnaryOperator<ExportRowBuilder> mutation) throws Exception {
    // Given
    SessionExportRow row = mutation.apply(validRow()).build();

    // When / Then
    preview(fullCsv(List.of(row)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.problems.length()").value(1))
        .andExpect(jsonPath("$.problems[0].line").value(2))
        .andExpect(
            jsonPath("$.problems[0].message")
                .value(allOf(containsString("2026-09-30"), containsString(path))));
  }

  @Test
  void should_nameWeightAndSourceLine_when_csvIsOverPrecise() throws Exception {
    // Given
    String csv = "performed_on,exercise_name,set_index,weight_kg\n2026-09-30,Bench,0,20.251\n";
    long sessionsBefore = count("workout_sessions");
    long setsBefore = count("exercise_sets");

    // When / Then
    preview(bytes(csv))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.problems[0].line").value(2))
        .andExpect(
            jsonPath("$.problems[0].message")
                .value(
                    allOf(
                        containsString("2026-09-30"),
                        containsString("exercises[0].sets[0].weightKg"))));
    assertThat(count("workout_sessions")).isEqualTo(sessionsBefore);
    assertThat(count("exercise_sets")).isEqualTo(setsBefore);
  }

  @Test
  void should_nameWeightAndRow_when_jsonIsOverPrecise() throws Exception {
    // Given
    String json =
        "{\"schemaVersion\":1,\"profile\":\"FULL\",\"sessions\":[{\"performed_on\":\"2026-09-30\","
            + "\"exercises\":[{\"exercise_name\":\"Bench\",\"sets\":[{\"set_index\":0,\"weight_kg\":20.251}]}]}]}";

    // When / Then
    preview(bytes(json))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.problems[0].line").value(1))
        .andExpect(
            jsonPath("$.problems[0].message")
                .value(
                    allOf(
                        containsString("2026-09-30"),
                        containsString("exercises[0].sets[0].weightKg"))));
    assertThat(count("workout_sessions")).isZero();
    assertThat(count("exercise_sets")).isZero();
  }

  static Stream<Arguments> unstorableDecimals() {
    return Stream.of(
        arg("exercises[0].sets[0].weightKg", r -> r.weightKg(new BigDecimal("20.251"))),
        arg("exercises[0].sets[0].weightKg", r -> r.weightKg(new BigDecimal("-20.251"))),
        arg("exercises[0].sets[0].weightKg", r -> r.weightKg(new BigDecimal("10000"))),
        arg("exercises[0].targetWeightKg", r -> r.targetWeightKg(new BigDecimal("20.251"))),
        arg("exercises[0].targetWeightKg", r -> r.targetWeightKg(new BigDecimal("-10000"))),
        arg("exercises[0].sets[0].distanceKm", r -> r.distanceKm(new BigDecimal("0.0001"))),
        arg("exercises[0].sets[0].distanceKm", r -> r.distanceKm(new BigDecimal("1000"))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unstorableDecimals")
  void should_namePathOnLineTwo_when_aDecimalCannotBeStored(
      String path, UnaryOperator<ExportRowBuilder> mutation) throws Exception {
    // Given
    SessionExportRow row = mutation.apply(validRow()).build();

    // When / Then
    preview(fullCsv(List.of(row)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.problems.length()").value(1))
        .andExpect(jsonPath("$.problems[0].line").value(2))
        .andExpect(
            jsonPath("$.problems[0].message")
                .value(allOf(containsString("2026-09-30"), containsString(path))));
  }

  @Test
  void should_addNoProblem_when_decimalsSitOnTheStorableBoundary() throws Exception {
    // Given
    SessionExportRow row =
        validRow()
            .weightKg(new BigDecimal("9999.99"))
            .targetWeightKg(new BigDecimal("-9999.99"))
            .distanceKm(new BigDecimal("999.999"))
            .build();

    // When / Then
    preview(fullCsv(List.of(row)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.problems.length()").value(0));
  }

  @Test
  void should_addNoProblem_when_everyBoundedNumberIsZero() throws Exception {
    // Given
    SessionExportRow row =
        validRow()
            .sessionDurationSeconds(0)
            .targetSets((short) 0)
            .targetReps((short) 0)
            .targetDurationSeconds(0)
            .targetRestSeconds((short) 0)
            .reps((short) 0)
            .setDurationSeconds(0)
            .distanceKm(BigDecimal.ZERO)
            .rpm((short) 0)
            .restSeconds((short) 0)
            .build();

    // When / Then
    preview(fullCsv(List.of(row)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.problems.length()").value(0));
  }

  @Test
  void should_keepSourceLines_when_aMultiLineRecordAndASkippedRecordPrecede() throws Exception {
    // Given: the record on line 2 spans lines 2-3, line 4 has two cells, line 5 has reps -1
    String csv =
        "performed_on,exercise_name,set_index,reps,session_note\n"
            + "2026-09-30,Bench,0,5,\"first\nsecond\"\n"
            + "2026-09-30,Bench\n"
            + "2026-09-30,Bench,1,-1,\n";

    // When / Then: the parse problem stays on 4 and the violation on 5, for set 1
    preview(bytes(csv))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.problems.length()").value(2))
        .andExpect(jsonPath("$.problems[0].line").value(4))
        .andExpect(jsonPath("$.problems[1].line").value(5))
        .andExpect(
            jsonPath("$.problems[1].message").value(containsString("exercises[0].sets[1].reps")));
  }

  @Test
  void should_useTheRightGroupsDayAndLine_when_sessionsInterleave() throws Exception {
    // Given: day A on lines 2 and 4, day B on line 3; B's set is bad, and so is A's duration
    SessionExportRow a1 = validRow().sessionDurationSeconds(-1).build();
    SessionExportRow b1 = validRow().performedOn(LocalDate.of(2026, 10, 1)).rpm((short) -3).build();
    SessionExportRow a2 = validRow().sessionDurationSeconds(-1).setIndex((short) 1).build();

    // When / Then
    preview(fullCsv(List.of(a1, b1, a2)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.problems.length()").value(2))
        .andExpect(jsonPath("$.problems[0].line").value(2))
        .andExpect(jsonPath("$.problems[0].message").value(containsString("2026-09-30")))
        .andExpect(jsonPath("$.problems[1].line").value(3))
        .andExpect(jsonPath("$.problems[1].message").value(containsString("2026-10-01")));
  }

  @Test
  void should_sayNoDate_when_aRowWithABlankDateIsPreviewed() throws Exception {
    // Given: a blank performed_on (read as absent, not a parse problem, so validation is what
    // reports it) beside a row with an unknown exercise name
    String csv =
        "performed_on,exercise_name,set_index,reps\n"
            + ",Bench,0,-1\n"
            + "2026-09-30,Mystery Lift,0,5\n";

    // When / Then: 200, and the violation for the dateless session says so instead of "null"
    preview(bytes(csv))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath(
                    "$.problems[?(@.message =~ /.*exercises\\[0\\]\\.sets\\[0\\]\\.reps.*/)].message")
                .value(hasItem(containsString("(no date)"))));
  }

  @Test
  void should_readAStrongExport_inTheZoneAndUnitTheUploadNames() throws Exception {
    // When / Then: 45 lb is 20.41 kg, and 19:56:12 in Istanbul (UTC+3) is 16:56:12 UTC
    mockMvc
        .perform(
            multipart(ENDPOINT)
                .file(fixture("strong-export.csv"))
                // plain parts, as a browser's FormData sends them: no filename, no content type
                .part(new MockPart("timeZone", "Europe/Istanbul".getBytes(StandardCharsets.UTF_8)))
                .part(new MockPart("weightUnit", "LB".getBytes(StandardCharsets.UTF_8)))
                .with(authentication(token())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.foreign").value(true))
        .andExpect(jsonPath("$.rowCount").value(6))
        .andExpect(jsonPath("$.problems").isEmpty())
        .andExpect(jsonPath("$.rows[0].weightKg").value(20.41))
        .andExpect(jsonPath("$.rows[0].startedAt").value("2025-06-30T16:56:12Z"))
        .andExpect(jsonPath("$.rows[0].setType").value("WARMUP"))
        .andExpect(
            jsonPath("$.notices[*].message")
                .value(
                    hasItem(
                        "Strong does not record the unit; weights were read as lb. Change Settings → Weights in and upload again if that is wrong.")))
        .andExpect(jsonPath("$.notices[*].message").value(hasItem("1 Rest Timer row was skipped.")))
        .andExpect(
            jsonPath("$.notices[*].message")
                .value(
                    hasItem(
                        "\"Treadmill\" will be logged as cardio (inferred from its measures).")));
  }

  @Test
  void should_readStrongInTheAccountsUnit_whenNoUnitIsSent() throws Exception {
    // Given: an account set to pounds
    jdbc.update("UPDATE users SET unit_system = 'IMPERIAL' WHERE id = ?", USER_ID);

    // When / Then: no parts at all, so the account decides, and the zone falls back to UTC
    mockMvc
        .perform(
            multipart(ENDPOINT).file(fixture("strong-export.csv")).with(authentication(token())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rows[0].weightKg").value(20.41))
        .andExpect(jsonPath("$.rows[0].startedAt").value("2025-06-30T19:56:12Z"))
        .andExpect(
            jsonPath("$.notices[0].message").value(containsString("weights were read as lb.")));
  }

  @Test
  void should_readStrongAsKilograms_whenTheAccountIsMetric() throws Exception {
    // When / Then: the seeded account is metric
    mockMvc
        .perform(
            multipart(ENDPOINT).file(fixture("strong-export.csv")).with(authentication(token())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rows[0].weightKg").value(45))
        .andExpect(
            jsonPath("$.notices[0].message").value(containsString("weights were read as kg.")));
  }

  @Test
  void should_letAHevyPoundHeaderOverrideTheAccountsUnit() throws Exception {
    // When / Then: a metric account, a pound file
    mockMvc
        .perform(
            multipart(ENDPOINT).file(fixture("hevy-export-lbs.csv")).with(authentication(token())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rows[0].weightKg").value(61.23))
        .andExpect(jsonPath("$.rows[1].distanceKm").value(4.023));
  }

  @Test
  void should_refuseAnUnknownTimeZone_namingThePart() throws Exception {
    mockMvc
        .perform(
            multipart(ENDPOINT)
                .file(fixture("strong-export.csv"))
                .file(textPart("timeZone", "Mars/Olympus"))
                .with(authentication(token())))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value(containsString("timeZone")));
  }

  @Test
  void should_refuseAnUnknownWeightUnit_namingThePart() throws Exception {
    mockMvc
        .perform(
            multipart(ENDPOINT)
                .file(fixture("strong-export.csv"))
                .file(textPart("weightUnit", "STONE"))
                .with(authentication(token())))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value(containsString("weightUnit")));
  }

  private static MockMultipartFile textPart(String name, String value) {
    return new MockMultipartFile(name, "", "text/plain", value.getBytes(StandardCharsets.UTF_8));
  }

  private MockMultipartFile fixture(String name) throws Exception {
    return new MockMultipartFile(
        "file",
        name,
        "text/csv",
        getClass().getResourceAsStream("/fixtures/" + name).readAllBytes());
  }

  private org.springframework.test.web.servlet.ResultActions preview(byte[] content)
      throws Exception {
    return mockMvc.perform(
        multipart(ENDPOINT)
            .file(new MockMultipartFile("file", "upload", "text/csv", content))
            .with(authentication(token())));
  }

  private static byte[] bytes(String content) {
    return content.getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] fullCsv(List<SessionExportRow> rows) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new CsvEncoder().write(rows, ExportProfile.FULL.columns(), out);
    return out.toByteArray();
  }

  private UsernamePasswordAuthenticationToken token() {
    return new UsernamePasswordAuthenticationToken(PRINCIPAL, null, List.of());
  }

  private static MockMultipartFile csvUpload(String filename) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new CsvEncoder().write(List.of(exportableFullRow()), ExportProfile.FULL.columns(), out);
    return new MockMultipartFile("file", filename, "text/csv", out.toByteArray());
  }

  /**
   * fullRow carries both rir and rpe, which the app can never export (V15 chk_sets_effort_scale,
   * {@code @SingleEffortScale}); clearing rpe gives a file the app really could have written.
   */
  private static SessionExportRow exportableFullRow() {
    SessionExportRow full = ExportRowFixture.fullRow("a note");
    return new SessionExportRow(
        full.sessionId(),
        full.routineId(),
        full.performedOn(),
        full.place(),
        full.status(),
        full.startedAt(),
        full.completedAt(),
        full.sessionDurationSeconds(),
        full.perceivedEffort(),
        full.sessionNote(),
        full.sessionExerciseId(),
        full.orderIndex(),
        full.exerciseId(),
        full.exerciseName(),
        full.kind(),
        full.bodyweight(),
        full.supersetGroup(),
        full.exerciseNote(),
        full.targetSets(),
        full.targetReps(),
        null,
        full.targetWeightKg(),
        full.targetDurationSeconds(),
        full.targetRestSeconds(),
        full.setId(),
        full.setIndex(),
        full.setType(),
        full.reps(),
        full.repsLabel(),
        full.weightKg(),
        full.perSide(),
        full.setDurationSeconds(),
        full.distanceKm(),
        full.rpm(),
        full.rir(),
        null,
        full.restSeconds(),
        full.completed(),
        full.setNote());
  }

  private long count(String table) {
    return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
  }

  private void insertCatalogue(UUID id, String name) {
    jdbc.update(
        """
        INSERT INTO exercises (id, name, name_normalized, source, version)
        VALUES (?, ?, ?, 'FREE_EXERCISE_DB', 0)
        """,
        id,
        name,
        name.toLowerCase(Locale.ROOT));
  }
}
