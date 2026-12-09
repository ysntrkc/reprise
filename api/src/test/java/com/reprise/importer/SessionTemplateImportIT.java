package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.export.ExportFormat;
import com.reprise.importer.dto.request.ImportConfirmRequest;
import com.reprise.importer.dto.request.NameAction;
import com.reprise.importer.dto.request.NameDecision;
import com.reprise.importer.dto.response.ImportPreviewResponse;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;

/**
 * The generated template must survive the same preview-and-confirm journey a user takes, not merely
 * resemble an import header. A real user is persisted because confirm writes rows owned by it.
 */
@Transactional
@AutoConfigureMockMvc
class SessionTemplateImportIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper mapper;
  @Autowired private JdbcTemplate jdbc;

  @ParameterizedTest
  @EnumSource(
      value = ExportFormat.class,
      names = {"CSV", "JSON"})
  void should_importTheGeneratedTemplate_when_theExampleExerciseIsLinked(ExportFormat format)
      throws Exception {
    // Given: a real caller and the catalogue exercise to which the template's example name resolves
    UUID userId = fixture.user().id();
    UUID benchPressId = fixture.exercise("Bench Press");

    // When: the template makes the same download, preview, resolve, and confirm round trip as the
    // UI
    byte[] template =
        mockMvc
            .perform(
                get("/api/v1/export/sessions/template")
                    .param("format", format.name())
                    .with(authentication(token(userId))))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsByteArray();
    ImportPreviewResponse preview =
        mapper.readValue(
            mockMvc
                .perform(
                    multipart("/api/v1/import/sessions")
                        .file(
                            new MockMultipartFile(
                                "file",
                                "reprise-session-template." + format.extension(),
                                format.contentType(),
                                template))
                        .with(authentication(token(userId))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray(),
            ImportPreviewResponse.class);
    ImportConfirmRequest request =
        new ImportConfirmRequest(
            preview.rows(),
            List.of(new NameDecision("Bench Press", NameAction.LINK, benchPressId)));

    mockMvc
        .perform(
            post("/api/v1/import/sessions/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(request))
                .with(authentication(token(userId))))
        .andExpect(status().isOk());

    // Then: one valid RIR-rated set was written; RPE is absent because the scales are alternatives
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE user_id = ? AND deleted_at IS NULL",
                Long.class,
                userId))
        .isEqualTo(1L);
    assertThat(
            jdbc.queryForObject(
                """
                SELECT count(*) FROM exercise_sets sets
                JOIN session_exercises exercises ON exercises.id = sets.session_exercise_id
                JOIN workout_sessions sessions ON sessions.id = exercises.session_id
                WHERE sessions.user_id = ?
                  AND sessions.deleted_at IS NULL
                  AND exercises.deleted_at IS NULL
                  AND sets.deleted_at IS NULL
                """,
                Long.class,
                userId))
        .isEqualTo(1L);
    assertThat(
            jdbc.queryForObject(
                """
                SELECT sets.rir FROM exercise_sets sets
                JOIN session_exercises exercises ON exercises.id = sets.session_exercise_id
                JOIN workout_sessions sessions ON sessions.id = exercises.session_id
                WHERE sessions.user_id = ?
                """,
                BigDecimal.class,
                userId))
        .isEqualByComparingTo("2.0");
    assertThat(
            jdbc.queryForObject(
                """
                SELECT sets.rpe FROM exercise_sets sets
                JOIN session_exercises exercises ON exercises.id = sets.session_exercise_id
                JOIN workout_sessions sessions ON sessions.id = exercises.session_id
                WHERE sessions.user_id = ?
                """,
                BigDecimal.class,
                userId))
        .isNull();
  }

  private static UsernamePasswordAuthenticationToken token(UUID userId) {
    return new UsernamePasswordAuthenticationToken(
        new CurrentUser(userId, "template-importer@example.com", Role.USER), null, List.of());
  }
}
