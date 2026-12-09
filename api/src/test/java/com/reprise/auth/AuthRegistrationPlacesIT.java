package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.auth.dto.request.RegisterRequest;

import tools.jackson.databind.ObjectMapper;

/**
 * Registration seeds three places, driven through the real endpoint rather than {@link PlaceSeeder}
 * directly — {@code PlaceSeederTest} already proves the seeder's own contract, so what is worth
 * proving here is that {@code AuthService} actually calls it, inside the same transaction that
 * creates the account.
 *
 * <p>Follows {@code AuthRegistrationIT}'s convention: not {@code @Transactional}, since the point
 * is a committed row a fresh query can see, so the {@code users} table is truncated around each
 * test instead of rolled back. A dedicated bootstrap invite code (distinct from {@code
 * AuthRegistrationIT}'s) keeps this class's Spring context, and so its own truncation, from being
 * shared with that one.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.auth.bootstrap-invite-code=it-bootstrap-places")
class AuthRegistrationPlacesIT extends AbstractIntegrationTest {

  private static final String BOOTSTRAP = "it-bootstrap-places";
  private static final String PASSWORD = "correct horse battery";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper objectMapper;

  @BeforeEach
  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_giveANewAccountItsThreePlaces_when_registrationSucceeds() throws Exception {
    // given / when: register through the real endpoint
    UUID userId = registerAndReturnUserId("ada@example.com");

    // then
    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM places WHERE owner_id = ?", Integer.class, userId);
    assertThat(count).isEqualTo(3);
  }

  private UUID registerAndReturnUserId(String email) throws Exception {
    mockMvc
        .perform(
            post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        new RegisterRequest(BOOTSTRAP, email, PASSWORD, "Ada")))
                .with(asClient(0)))
        .andExpect(status().isCreated());
    return jdbc.queryForObject(
        "SELECT id FROM users WHERE email = CAST(? AS citext)", UUID.class, email);
  }
}
