package com.reprise.sync;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.Position;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

/**
 * What a malformed cursor actually does to {@code GET /sync/pull}, through the real filter chain
 * and the real assembler.
 *
 * <p>{@code SyncControllerTest} cannot answer this. That slice mocks {@link PullAssembler}, so the
 * only cursor behaviour it can show is a stub throwing on demand; {@code CursorCodecTest} shows the
 * codec refusing a payload; and {@code GlobalExceptionHandlerTest} shows the advice rendering an
 * {@code InvalidRequestException}. Three passing tests, and none of them says that a cursor a
 * client actually holds reaches the codec at all on this route — the assembler decodes it several
 * layers below the controller, and a route that quietly swallowed it would break none of them.
 *
 * <p>The second test is the one that justifies the {@code full} flag's design. {@code
 * PullAssembler#pull} ignores the cursor on that path rather than validating it, and its javadoc
 * gives the reason: a client whose stored cursor is unreadable — corrupted, or minted by a much
 * older build — is precisely the client that has no way forward except a full reload, so refusing
 * that request with a 400 would leave the one caller who needs the route unable to call it. The
 * same bytes, 400 on one path and 200 on the other, is the whole claim.
 */
@AutoConfigureMockMvc
class SyncPullCursorIT extends AbstractIntegrationTest {

  private static final String PULL = "/api/v1/sync/pull";

  /** Valid base64url, and nothing a cursor payload could ever decode to. */
  private static final String MALFORMED_CURSOR = "bm90LWEtY3Vyc29y";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;

  private UUID user;
  private String email;

  @BeforeEach
  void emptyTheSystemAndAdmitAUser() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    email = uniqueEmail("sync-pull-cursor");
    user = insertUser(email);
  }

  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_answerWithProblemDetails_when_theCursorIsMalformed() throws Exception {
    // given: a client holding a cursor that decodes to nothing this feed understands

    // when / then: RFC 9457, rendered by the one advice, carrying the trace id every error here
    // carries — not a 500, and not an empty page pretending the client is up to date
    mockMvc
        .perform(get(PULL).header("Authorization", bearer()).param("cursor", MALFORMED_CURSOR))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.detail").value("Cursor is malformed"))
        .andExpect(jsonPath("$.traceId").exists());
  }

  @Test
  void should_refuseAVersionOneCursor_when_itArrivesOnTheChangeFeed() throws Exception {
    // given: a date-ordered cursor — format version 1, the shape every other list endpoint in this
    // API issues, and one a long-offline client could genuinely still be holding
    String dateOrdered =
        CursorCodec.encode(new Position(LocalDate.of(2026, 8, 20), UuidV7.generate()));

    // when / then: refused as malformed rather than decoded into a position it does not describe.
    // This is what the version field is for: an old cursor and a tampered one would otherwise be
    // the same undiagnosable 400 — and worse, a silently misread one would move the watermark.
    mockMvc
        .perform(get(PULL).header("Authorization", bearer()).param("cursor", dateOrdered))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("Cursor is malformed"));
  }

  @Test
  void should_reloadEverything_when_theSameMalformedCursorArrivesWithFullTrue() throws Exception {
    // given: one live session the client is entitled to, and the same unreadable cursor
    UUID sessionId = insertSession();

    // when / then: 200, and the reload the client has no alternative to. The cursor is not decoded
    // on this path at all, which is the point — a stored cursor being unreadable is the reason a
    // client reaches for full=true in the first place.
    mockMvc
        .perform(
            get(PULL)
                .header("Authorization", bearer())
                .param("cursor", MALFORMED_CURSOR)
                .param("full", "true"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.changes.length()").value(1))
        .andExpect(jsonPath("$.changes[0].id").value(sessionId.toString()))
        .andExpect(jsonPath("$.deletions").isEmpty())
        .andExpect(jsonPath("$.hasMore").value(false))
        .andExpect(jsonPath("$.nextCursor").exists())
        .andExpect(jsonPath("$.serverTime").exists());
  }

  // ===================================================================================
  // Fixtures
  // ===================================================================================

  private String bearer() {
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, user, email, Role.USER);
  }

  private UUID insertUser(String address) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        address,
        "$2a$12$notarealhash",
        "Sync Pull Cursor Probe");
    return id;
  }

  private UUID insertSession() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status, version, updated_at) "
            + "VALUES (?, ?, ?, 'DRAFT', 0, ?)",
        id,
        user,
        LocalDate.of(2026, 8, 21),
        Timestamp.from(Instant.parse("2026-08-21T06:00:00Z")));
    return id;
  }
}
