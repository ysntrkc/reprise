package com.reprise.importer;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mock.web.MockPart;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.exercise.CustomExerciseCreator;
import com.reprise.exercise.ExerciseSuggester;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.security.CurrentUser;
import com.reprise.session.SessionImportWriter;
import com.reprise.user.Role;
import com.reprise.user.UnitSystem;
import com.reprise.user.UserProfileReader;
import com.reprise.user.dto.response.UserResponse;

@WebMvcTest(controllers = ImportController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({ImportService.class, CsvSessionParser.class, ProfileDetector.class})
class ImportControllerTest {
  private static final String ENDPOINT = "/api/v1/import/sessions";
  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");

  @Autowired private MockMvc mockMvc;
  @MockitoBean private UserProfileReader profiles;
  @MockitoBean private JsonSessionParser jsonParser;
  @MockitoBean private ExerciseSuggester suggester;
  @MockitoBean private ExerciseVisibility visibility;
  @MockitoBean private ImportOwnershipGuard guard;
  @MockitoBean private SessionImportWriter writer;
  @MockitoBean private CustomExerciseCreator creator;
  @MockitoBean private PlaceLinkResolver places;
  @MockitoBean private Clock clock;

  @BeforeEach
  void signIn() {
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(USER, "importer@example.com", Role.USER), null, List.of()));
    given(profiles.profile(USER))
        .willReturn(
            new UserResponse(
                USER,
                "importer@example.com",
                "Importer",
                "en",
                UnitSystem.METRIC,
                "UTC",
                Role.USER,
                Instant.EPOCH,
                null));
  }

  @AfterEach
  void signOut() {
    TestSecurityContextHolder.clearContext();
  }

  @Test
  void should_showAtMostThreeSamplesPerHeader_when_aGenericFileNeedsMapping() throws Exception {
    // Given: only the exercise header is recognised; a malformed record is not a sample.
    MockMultipartFile file =
        upload(
            """
        Day, Exercise, Kilos, Times
        2026-09-28,Bench,60,8
        2026-09-29,Bench,61
        2026-09-30,Row,62,7
        2026-10-01,Squat,63,6
        2026-10-02,Deadlift,64,5
        """);

    // When / Then
    mockMvc
        .perform(multipart(ENDPOINT).file(file))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.needsColumnMap").value(true))
        .andExpect(jsonPath("$.rows").isEmpty())
        .andExpect(jsonPath("$.rowCount").value(0))
        .andExpect(
            jsonPath("$.columns[*].header", contains("Day", " Exercise", " Kilos", " Times")))
        .andExpect(jsonPath("$.columns[0].mappedColumn").value(nullValue()))
        .andExpect(jsonPath("$.columns[1].mappedColumn").value("exercise_name"))
        .andExpect(jsonPath("$.columns[2].samples", contains("60", "62", "63")));
  }

  @Test
  void should_replaceAliases_when_aColumnMapIsPosted() throws Exception {
    // Given: a reordered file with aliases and an unfamiliar header; the override wins.
    MockMultipartFile file =
        upload("Reps,Ağırlık,Date,Exercise,Notes\n8,60,2026-09-28,Bench,test\n");
    String json =
        """
        {"Date":"performed_on","Exercise":"exercise_name","Ağırlık":"weight_kg","Notes":"ignore"}
        """;
    MockPart mapping = new MockPart("columnMap", json.getBytes(StandardCharsets.UTF_8));
    mapping.getHeaders().setContentType(MediaType.APPLICATION_JSON);

    // When / Then: neither omitted Reps nor explicitly ignored Notes falls back to its alias.
    mockMvc
        .perform(multipart(ENDPOINT).file(file).part(mapping))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.needsColumnMap").value(false))
        .andExpect(jsonPath("$.ignoredColumns", contains("Reps", "Notes")))
        .andExpect(jsonPath("$.columns[1].mappedColumn").value("weight_kg"))
        .andExpect(jsonPath("$.rows[0].weightKg").value(60))
        .andExpect(jsonPath("$.rows[0].reps").doesNotExist())
        .andExpect(jsonPath("$.rows[0].sessionNote").doesNotExist());
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
      {"Kilos":"session_id"} | Unknown SUMMARY column "session_id" for file header "Kilos"
      {"Pounds":"weight_kg"} | Unknown file header "Pounds"
      {"Kilos":"reps","Times":"reps"} | File headers "Kilos" and "Times" both map to "reps"
      {"Kilos":123} | Expected a string target for file header "Kilos"
      [] | columnMap must be a JSON object
      {"Kilos":"weight_kg"} {} | columnMap must be a JSON object
      {"Kilos":"weight_kg","Kilos":"reps"} | columnMap must be a JSON object
      """)
  void should_returnProblemDetails_when_theMapIsInvalid(String map, String detail)
      throws Exception {
    // Given
    MockMultipartFile file = upload("Day,Lift,Kilos,Times\n2026-09-28,Bench,60,8\n");

    // When / Then
    mockMvc
        .perform(multipart(ENDPOINT).file(file).file(mapPart(map)))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.detail", containsString(detail)));
  }

  private static MockMultipartFile mapPart(String json) {
    return new MockMultipartFile(
        "columnMap", "", MediaType.APPLICATION_JSON_VALUE, json.getBytes(StandardCharsets.UTF_8));
  }

  private static MockMultipartFile upload(String csv) {
    return new MockMultipartFile(
        "file", "workout.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
  }
}
