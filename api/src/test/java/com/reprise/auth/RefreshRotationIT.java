package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.auth.dto.request.RefreshRequest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.fixture.AccessTokens;
import com.reprise.fixture.StagedWindow;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

/**
 * Rotation against a real PostgreSQL, because the claim this task exists to make cannot be made
 * against mocks: that a replayed token really does leave the family dead. A unit test verifying
 * {@code revokeFamily} was called proves the call was made, not that it survived — the same method
 * throws immediately afterwards, and a rolled-back revocation looks identical to a mock.
 *
 * <p>Deliberately not {@code @Transactional}: these tests must observe what was committed, and a
 * test-managed transaction would both hide the rollback under test and stop concurrent threads
 * seeing the rows.
 */
@AutoConfigureMockMvc
class RefreshRotationIT extends AbstractIntegrationTest {

  /**
   * Must stay below the connection pool's maximum: a racer that blocks on the row lock keeps its
   * connection while it waits, so a wider field would starve the winner of the connection it needs
   * to commit and the race would hang rather than fail.
   */
  private static final int RACERS = 6;

  @Autowired private RefreshRotationService rotationService;
  @Autowired private JwtService jwtService;
  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private TransactionTemplate transactions;

  /** Constraint 9: the suite never calls {@code Instant.now()}, tests included. */
  @Autowired private Clock clock;

  @BeforeEach
  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_endEveryGenerationOfTheFamily_when_aSpentTokenIsPresentedAgain() {
    // given: one rotation has happened, so "gen-1" is spent and the client holds its successor
    UUID family = UUID.randomUUID();
    seedToken(insertUser("theft@example.com"), family, "gen-1");
    String successor = rotationService.refresh(new RefreshRequest("gen-1"), "junit").refreshToken();

    // when: the spent generation comes back — whoever sent it, one of the two parties holding
    // this chain is not its owner
    assertThatThrownBy(() -> rotationService.refresh(new RefreshRequest("gen-1"), "thief"))
        .isInstanceOf(UnauthenticatedException.class);

    // then: read from the database, not from an entity this test's transaction loaded. The
    // revocation is the whole point of the refusal, so it has to outlive the refusal — thrown
    // from inside the same transaction it would otherwise roll back with it, silently.
    assertThat(revokedAtOfFamily(family)).hasSize(2).doesNotContainNull();
    // and: the successor the legitimate client is holding is dead too — that is what makes this
    // containment rather than a log line
    assertThatThrownBy(() -> rotationService.refresh(new RefreshRequest(successor), "junit"))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_letTheNewGenerationRotateAgain_when_rotationSucceeds() {
    // given
    UUID family = UUID.randomUUID();
    seedToken(insertUser("chain@example.com"), family, "gen-1");

    // when: two rotations in a row, each presenting what the last one issued
    String second = rotationService.refresh(new RefreshRequest("gen-1"), "junit").refreshToken();
    String third = rotationService.refresh(new RefreshRequest(second), "junit").refreshToken();

    // then: one chain, three generations, and only the newest still usable
    assertThat(third).isNotEqualTo(second);
    assertThat(revokedAtOfFamily(family)).hasSize(3).containsOnlyOnce((Instant) null);
    assertThat(count("SELECT count(*) FROM refresh_tokens WHERE family_id <> ?", family)).isZero();
  }

  @Test
  void should_spendTheGenerationOnce_when_severalClientsPresentTheSameTokenTogether()
      throws Exception {
    // given: one live generation, several callers holding it at the same instant. A client
    // retrying on flaky gym wifi looks exactly like a thief racing its owner, and the server
    // cannot tell them apart — which is the whole reason reuse ends the family.
    UUID family = UUID.randomUUID();
    seedToken(insertUser("race@example.com"), family, "gen-1");

    // when
    long rotated = race("gen-1");

    // then: a refresh token is a one-use credential. Reading its revocation and then writing
    // it in two steps lets every racer pass the check before any of them spends it, and the
    // chain forks into generations that will never collide again — the reuse this endpoint
    // exists to detect becomes undetectable for the rest of the session's life.
    assertThat(rotated).isOne();
    // and: exactly one successor exists and the losers' sweeps reached it. A loser only learns
    // it lost after the winner's commit released the row lock, so its sweep is a later statement
    // on a later snapshot and does see what the winner inserted.
    assertThat(count("SELECT count(*) FROM refresh_tokens WHERE family_id = ?", family))
        .isEqualTo(2);
    assertThat(revokedAtOfFamily(family)).doesNotContainNull();
  }

  @Test
  void should_endTheChain_when_aReplayArrivesWhileTheOwnerIsRotating() throws Exception {
    // given: a live session one rotation deep, so gen-1 is spent and gen-2 is what the client
    // holds — the ordinary state in which a copied older token gets replayed
    UUID family = UUID.randomUUID();
    seedToken(insertUser("interleave@example.com"), family, "gen-1");
    String gen2 = rotationService.refresh(new RefreshRequest("gen-1"), "owner").refreshToken();

    // when: the owner rotates gen-2 and the replay of gen-1 arrives before that rotation has
    // committed. The transaction is held open by the test rather than by luck, so the window
    // this exercises is the real one and not one the scheduler happened to grant — and meet()
    // returns only once the replay really is blocked behind the rotation, so this cannot quietly
    // degrade into a sequential test that passes while proving nothing.
    try (StagedWindow<String> rotation =
        StagedWindow.open(
            transactions,
            jdbc,
            "the rotation",
            () -> rotationService.refresh(new RefreshRequest(gen2), "owner").refreshToken())) {
      Future<Boolean> replay = rotation.meet("the replay", () -> refused("gen-1"));
      String gen3 = rotation.release();

      // then: the replay is refused, and the chain it was replayed against is gone with it.
      // A family sweep is one statement on one snapshot, so a generation committed after that
      // snapshot was taken is invisible to it — and a survivor here is not a stray row: it is a
      // live chain, in the hands of whichever party did not get refused, with the fork that
      // makes reuse detectable now collapsed into a single chain held by the wrong one.
      assertThat(StagedWindow.await(replay)).isTrue();
      assertThat(revokedAtOfFamily(family)).hasSize(3).doesNotContainNull();
      assertThatThrownBy(() -> rotationService.refresh(new RefreshRequest(gen3), "owner"))
          .isInstanceOf(UnauthenticatedException.class);
    }
  }

  @Test
  void should_mintNothing_when_aRefreshIsRefused() {
    // given: the three ways a refresh is turned away — a spent generation, an expired one, and a
    // value that was never issued
    UUID userId = insertUser("refused@example.com");
    seedToken(userId, UUID.randomUUID(), "spent");
    rotationService.refresh(new RefreshRequest("spent"), "owner");
    seedToken(userId, UUID.randomUUID(), "stale", Duration.ofSeconds(-1));
    long before = count("SELECT count(*) FROM refresh_tokens");

    // when
    assertThat(refused("spent")).isTrue();
    assertThat(refused("stale")).isTrue();
    assertThat(refused("never-issued")).isTrue();

    // then: refresh commits on its way out of a refusal, so the family revocation survives it —
    // which turns "nothing else writes before a refusal" from a comment into an invariant. A
    // token minted for a caller who was then refused would be a live credential nobody holds.
    assertThat(count("SELECT count(*) FROM refresh_tokens")).isEqualTo(before);
  }

  @Test
  void should_endTheFamilyForGood_when_theUserLogsOut() throws Exception {
    // given: a real bearer token, because the caller logout acts on comes from the filter chain
    // — a 204 that revoked nothing, or an NPE on a null principal, both live in that wiring
    UUID userId = insertUser("logout@example.com");
    UUID family = UUID.randomUUID();
    seedToken(userId, family, "gen-1");
    String access =
        AccessTokens.forStoredUser(jdbc, jwtService, userId, "logout@example.com", Role.USER);

    // when
    mockMvc
        .perform(
            post("/api/v1/auth/logout")
                .header("Authorization", "Bearer " + access)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"gen-1\"}"))
        .andExpect(status().isNoContent());

    // then: the session is over on that device — the token cannot be rotated back into life
    assertThat(revokedAtOfFamily(family)).hasSize(1).doesNotContainNull();
    assertThatThrownBy(() -> rotationService.refresh(new RefreshRequest("gen-1"), "junit"))
        .isInstanceOf(UnauthenticatedException.class);
  }

  /**
   * Presents the same token from several threads at once and answers how many were rotated. A
   * refusal is counted only when it is the documented one: anything else — a constraint violation
   * surfacing as a 500, say — escapes through {@code Future.get} rather than being tallied as a
   * correctly refused racer.
   */
  private long race(String raw) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(RACERS);
    CyclicBarrier gate = new CyclicBarrier(RACERS);
    try {
      List<Future<Boolean>> outcomes =
          pool.invokeAll(IntStream.range(0, RACERS).mapToObj(i -> rotate(gate, raw)).toList());
      long rotated = 0;
      for (Future<Boolean> outcome : outcomes) {
        if (Boolean.TRUE.equals(outcome.get())) {
          rotated++;
        }
      }
      return rotated;
    } finally {
      pool.shutdownNow();
    }
  }

  private Callable<Boolean> rotate(CyclicBarrier gate, String raw) {
    return () -> {
      gate.await(10, TimeUnit.SECONDS);
      return !refused(raw);
    };
  }

  /**
   * True when the token was refused as documented; any other failure escapes rather than counts.
   */
  private boolean refused(String raw) {
    try {
      rotationService.refresh(new RefreshRequest(raw), "race");
      return false;
    } catch (UnauthenticatedException expected) {
      return true;
    }
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Rotation Probe");
    return id;
  }

  /** Plants the first generation of a chain directly, so no login is needed to start one. */
  private void seedToken(UUID userId, UUID familyId, String raw) {
    seedToken(userId, familyId, raw, Duration.ofDays(30));
  }

  private void seedToken(UUID userId, UUID familyId, String raw, Duration remaining) {
    jdbc.update(
        "INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, expires_at)"
            + " VALUES (?, ?, ?, ?, ?)",
        UuidV7.generate(),
        userId,
        TokenHasher.sha256Hex(raw),
        familyId,
        Timestamp.from(clock.instant().plus(remaining)));
  }

  private List<Instant> revokedAtOfFamily(UUID familyId) {
    return jdbc.query(
        "SELECT revoked_at FROM refresh_tokens WHERE family_id = ?",
        (rs, row) -> {
          Timestamp revokedAt = rs.getTimestamp("revoked_at");
          return revokedAt == null ? null : revokedAt.toInstant();
        },
        familyId);
  }

  private long count(String sql, Object... args) {
    Long count = jdbc.queryForObject(sql, Long.class, args);
    return count == null ? 0 : count;
  }
}
