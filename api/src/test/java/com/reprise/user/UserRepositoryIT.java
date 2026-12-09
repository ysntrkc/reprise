package com.reprise.user;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

@Transactional
class UserRepositoryIT extends AbstractIntegrationTest {

  @Autowired private UserRepository repository;

  @Autowired private Clock clock;

  private User newUser(String email) {
    User user = new User();
    user.setId(UuidV7.generate());
    user.setEmail(email);
    user.setPasswordHash("$2a$12$notarealhash");
    // Set with the hash, as every production path sets it. The column is NOT NULL and Hibernate
    // names every mapped column on an insert, so its database default cannot cover for a caller
    // that leaves it out — the insert fails rather than inventing a credential age.
    user.setCredentialsChangedAt(clock.instant());
    user.setDisplayName("Case Probe");
    user.setUnitSystem(UnitSystem.METRIC);
    user.setRole(Role.USER);
    return user;
  }

  @Test
  void should_findUserIgnoringCase_when_emailColumnIsCitext() {
    // given
    repository.saveAndFlush(newUser("Mixed.Case@Example.COM"));

    // when / then: citext means the database does this, not a lower() call in a query
    assertThat(repository.findByEmail("mixed.case@example.com")).isPresent();
    assertThat(repository.findByEmail("MIXED.CASE@EXAMPLE.COM")).isPresent();

    // and: case is all it ignores — a lookup that matched anything would pass the two above
    assertThat(repository.findByEmail("other.case@example.com")).isEmpty();
  }

  @Test
  void should_populateAuditColumns_when_userIsSaved() {
    // given / when
    User saved = repository.saveAndFlush(newUser("audited@example.com"));

    // then: proves save() took the persist path and auditing ran on this instance
    assertThat(saved.getCreatedAt()).isNotNull();
    assertThat(saved.getUpdatedAt()).isNotNull();
  }

  @Test
  void should_reportNoUsers_when_tableIsEmpty() {
    // given / when / then: the bootstrap invite gate depends on this
    assertThat(repository.existsBy()).isFalse();
  }
}
