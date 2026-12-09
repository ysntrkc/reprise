package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

/**
 * Empirical answer to a question {@code PlaceService.create}'s own javadoc raises but does not
 * prove: what actually happens when a caller {@code POST}s an id that already belongs to another
 * user. Driven through the real filter chain, the real service and real PostgreSQL — no mock — so
 * the status code and body are what a real client would receive, not what the code is assumed to
 * do.
 */
@AutoConfigureMockMvc
class PlaceCreateCollisionIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private JwtService jwtService;
  @Autowired private JdbcTemplate jdbc;

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Place Collision Probe");
    return id;
  }

  private void insertPlace(UUID id, UUID ownerId, String name) {
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
  }

  @Test
  void should_return409NotLeakingOwnership_when_postingAnIdAnotherUserAlreadyOwns()
      throws Exception {
    // given: a place that already exists, owned by a stranger
    UUID stranger = insertUser(uniqueEmail("place-collision-stranger"));
    UUID caller = insertUser(uniqueEmail("place-collision-caller"));
    UUID collidingId = UuidV7.generate();
    insertPlace(collidingId, stranger, "Their Secret Gym");
    String token = AccessTokens.forStoredUser(jdbc, jwtService, caller, emailOf(caller), Role.USER);

    // when: the caller tries to create a place under an id that is already taken
    MvcResult result =
        mockMvc
            .perform(
                post("/api/v1/places")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"id\":\"" + collidingId + "\",\"name\":\"My Gym\"}"))
            .andReturn();

    // then: the real, observed outcome — quoted in task-7a-report.md rather than assumed
    int status = result.getResponse().getStatus();
    String body = result.getResponse().getContentAsString();
    assertThat(status).isEqualTo(409);
    assertThat(body).contains("DUPLICATE_RESOURCE");
    // and: the actual regression guard — "contains DUPLICATE_RESOURCE" alone would still pass a
    // body that ALSO carried the stranger's row content, so this is the assertion that would
    // actually fail if a later GlobalExceptionHandler change (e.g. a problem.setProperty(...) added
    // for diagnostics) started leaking what the constraint violation touched
    assertThat(body).doesNotContain("Their Secret Gym");
    // and: the stranger's row is untouched — the collision refused the write, it did not adopt it
    String ownerAfter =
        jdbc.queryForObject("SELECT owner_id FROM places WHERE id = ?", String.class, collidingId);
    assertThat(ownerAfter).isEqualTo(stranger.toString());
  }

  private String emailOf(UUID userId) {
    return jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
  }
}
