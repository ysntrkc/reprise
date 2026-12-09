package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.export.ExportProfile;
import com.reprise.export.writer.CsvEncoder;
import com.reprise.fixture.ExportRowBuilder;
import com.reprise.importer.dto.request.ImportConfirmRequest;
import com.reprise.security.CurrentUser;
import com.reprise.session.dto.response.SessionExportRow;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;

/**
 * BR-03 on the import path, preview and confirm, against real PostgreSQL: the preview warns of a
 * session the file would reopen after its window, and the confirm's 422 names it and writes
 * nothing.
 *
 * <p>Deliberately not {@code @Transactional}: the confirm's refusal must be seen to roll back, so
 * cleanup is an explicit {@code TRUNCATE} before and after, as in {@code
 * SessionReopenWindowSyncIT}.
 */
@AutoConfigureMockMvc
class ImportReopenWindowIT extends AbstractIntegrationTest {

  private static final String PREVIEW = "/api/v1/import/sessions";
  private static final String CONFIRM = "/api/v1/import/sessions/confirm";
  private static final LocalDate DAY = LocalDate.of(2026, 9, 20);

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper mapper;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private Clock clock;

  private UUID user;

  @BeforeEach
  void emptyTheSystemBefore() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    user = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        user,
        "br03-import-" + user + "@example.com",
        "$2a$12$notarealhash",
        "Import Probe");
  }

  @AfterEach
  void emptyTheSystemAfter() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_warnInThePreviewAndNameTheSessionInTheConfirm_when_aFileReopensAnOldSession()
      throws Exception {
    // Given: a session completed three days ago, and a file that sets it to DRAFT
    UUID sessionId = insertSession(clock.instant().minus(Duration.ofDays(3)));
    SessionExportRow reopen = row(sessionId, "DRAFT");
    long sessionsBefore = sessionCount();

    // When / Then: the preview says it will be refused
    preview(reopen)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.notices[0].performedOn").value(DAY.toString()))
        .andExpect(jsonPath("$.notices[0].message").value(ImportNotices.REPLACE_REFUSED));

    // And: the confirm is refused with a detail that names the session
    confirm(reopen)
        .andExpect(status().isUnprocessableEntity())
        .andExpect(
            jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(sessionId.toString())))
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("2026-09-20")));

    // And: nothing changed
    assertThat(statusOf(sessionId)).isEqualTo("COMPLETED");
    assertThat(sessionCount()).isEqualTo(sessionsBefore);
  }

  @Test
  void should_previewNoRefusalNotice_when_theSameFileFallsInsideTheWindow() throws Exception {
    // Given: completed an hour ago, so a reopen is allowed
    UUID sessionId = insertSession(clock.instant().minus(Duration.ofHours(1)));

    // When / Then
    preview(row(sessionId, "DRAFT"))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$.notices[?(@.message == '%s')]".formatted(ImportNotices.REPLACE_REFUSED))
                .isEmpty());
    confirm(row(sessionId, "DRAFT")).andExpect(status().isOk());
    assertThat(statusOf(sessionId)).isEqualTo("DRAFT");
  }

  private SessionExportRow row(UUID sessionId, String status) {
    return ExportRowBuilder.row().sessionId(sessionId).performedOn(DAY).status(status).build();
  }

  private ResultActions preview(SessionExportRow row) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new CsvEncoder().write(List.of(row), ExportProfile.FULL.columns(), out);
    MockMultipartFile file = new MockMultipartFile("file", "s.csv", "text/csv", out.toByteArray());
    return mockMvc.perform(multipart(PREVIEW).file(file).with(authentication(token())));
  }

  private ResultActions confirm(SessionExportRow row) throws Exception {
    return mockMvc.perform(
        post(CONFIRM)
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(new ImportConfirmRequest(List.of(row), List.of())))
            .with(authentication(token())));
  }

  private UUID insertSession(Instant completedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status, version, completed_at,"
            + " updated_at) VALUES (?, ?, ?, 'COMPLETED', 0, ?, ?)",
        id,
        user,
        DAY,
        Timestamp.from(completedAt),
        Timestamp.from(completedAt));
    return id;
  }

  private String statusOf(UUID sessionId) {
    return jdbc.queryForObject(
        "SELECT status FROM workout_sessions WHERE id = ?", String.class, sessionId);
  }

  private long sessionCount() {
    return jdbc.queryForObject("SELECT count(*) FROM workout_sessions", Long.class);
  }

  private UsernamePasswordAuthenticationToken token() {
    return new UsernamePasswordAuthenticationToken(
        new CurrentUser(user, "br03-import-" + user + "@example.com", Role.USER), null, List.of());
  }
}
