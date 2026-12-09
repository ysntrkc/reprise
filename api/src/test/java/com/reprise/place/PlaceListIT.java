package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

/**
 * {@code GET /api/v1/places} end to end — real filter chain, real service, real PostgreSQL, real
 * JWT. {@code PlaceService#list} had zero executed instructions across the whole suite before this
 * class: {@code PlaceFinderIT} drives the repository finder directly, and {@code
 * PlaceControllerTest} mocks {@code PlaceService} out entirely, so nothing had ever run the real
 * method reachable from the network.
 *
 * <p>That gap is exactly the shape of the two owner-scoping leaks this sub-project has already
 * shipped (Task 4's backfill, Task 6's {@code findChangedForOwner}) — a correct query with nothing
 * holding it there. So this seeds two users, not one, and asserts the stranger's place is
 * <b>absent</b> from the caller's list, not merely that the caller's own is present, which would
 * pass even with the service's own owner argument wired to the wrong user.
 */
@AutoConfigureMockMvc
class PlaceListIT extends AbstractIntegrationTest {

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
        "Place List Probe");
    return id;
  }

  private void insertPlace(UUID ownerId, String name) {
    jdbc.update(
        "INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)",
        UuidV7.generate(),
        ownerId,
        name);
  }

  @Test
  void should_returnOnlyTheCallersOwnPlaces_when_listingThroughTheRealEndpoint() throws Exception {
    // given: one place each for two different users
    String callerEmail = uniqueEmail("place-list-caller");
    UUID caller = insertUser(callerEmail);
    UUID stranger = insertUser(uniqueEmail("place-list-stranger"));
    insertPlace(caller, "Iron Vault");
    insertPlace(stranger, "Their Secret Gym");
    String token = AccessTokens.forStoredUser(jdbc, jwtService, caller, callerEmail, Role.USER);

    // when
    MvcResult result =
        mockMvc
            .perform(get("/api/v1/places").header("Authorization", "Bearer " + token))
            .andReturn();

    // then: the caller's own row is there, and — the actual guard — the stranger's is not, which
    // "the caller's own place is present" alone would not catch if the owner argument were wrong
    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("Iron Vault");
    assertThat(body).doesNotContain("Their Secret Gym");
  }
}
